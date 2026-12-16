package io.github.community.gtp.hook;

import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure-Java ELF64 AArch64 inspector supporting both extracted {@code .so} files and
 * APK-embedded {@code apkPath!/lib/arm64-v8a/lib*.so} entries ({@code extractNativeLibs="false"}).
 */
public final class ElfLibraryInspector {
  private static final int ELF64_EHDR_SIZE = 64;
  private static final int ELF64_PHDR_SIZE = 56;
  private static final int PT_NOTE = 4;
  private static final int NT_GNU_BUILD_ID = 3;
  private static final int MAX_PHDR_TABLE_BYTES = 16 * 1024;
  private static final int MAX_NOTE_SEGMENT_BYTES = 64 * 1024;

  public static final class Inspection {
    public final String sha256;
    public final String buildId;

    Inspection(String sha256, String buildId) {
      this.sha256 = sha256;
      this.buildId = buildId;
    }
  }

  private ElfLibraryInspector() {}

  /** Returns {@code true} if the path references a member inside an APK/ZIP ({@code apk!/entry}). */
  public static boolean isApkEmbeddedPath(String path) {
    return path != null && path.contains("!/");
  }

  /** Inspects a regular file path or an {@code apkPath!/entryName} path in bounded O(1) memory. */
  public static Inspection inspect(String libraryPath) throws Exception {
    if (libraryPath == null || libraryPath.isEmpty()) {
      throw new IllegalArgumentException("library path must not be empty");
    }
    int bang = libraryPath.indexOf("!/");
    if (bang >= 0) {
      String apkPath = libraryPath.substring(0, bang);
      String entryName = libraryPath.substring(bang + 2);
      if (apkPath.isEmpty() || entryName.isEmpty()) {
        throw new IllegalArgumentException("invalid APK library path: " + libraryPath);
      }
      try (ZipFile zip = new ZipFile(apkPath)) {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
          throw new IllegalArgumentException("library entry missing in APK: " + libraryPath);
        }
        return inspectZipEntry(zip, entry);
      }
    }
    return inspectFile(new File(libraryPath));
  }

  /** Reads only the GNU Build ID from a regular file or {@code apkPath!/entryName} path. */
  public static String readBuildId(String libraryPath) throws Exception {
    if (libraryPath == null || libraryPath.isEmpty()) return null;
    int bang = libraryPath.indexOf("!/");
    if (bang >= 0) {
      return inspect(libraryPath).buildId;
    }
    File file = new File(libraryPath);
    if (!file.isFile()) return null;
    try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
      return readBuildIdRandomAccess(raf);
    }
  }

  static Inspection inspectFile(File file) throws Exception {
    if (!file.isFile()) throw new IllegalArgumentException("missing library: " + file);
    String buildId;
    try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
      buildId = readBuildIdRandomAccess(raf);
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      raf.seek(0);
      byte[] buffer = new byte[64 * 1024];
      int count;
      while ((count = raf.read(buffer)) != -1) digest.update(buffer, 0, count);
      return new Inspection(hex(digest.digest()), buildId);
    }
  }

  static Inspection inspectZipEntry(ZipFile zip, ZipEntry entry) throws Exception {
    List<NoteRange> lateNotes = new ArrayList<>();
    String buildId = null;
    String sha;
    try (InputStream input = zip.getInputStream(entry)) {
      byte[] ehdr = readExact(input, ELF64_EHDR_SIZE);
      verifyAarch64ElfHeader(ehdr);
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(ehdr);

      long phoff = littleLong(ehdr, 32);
      int phentsize = littleShort(ehdr, 54);
      int phnum = littleShort(ehdr, 56);
      long phTableBytes = (long) phentsize * phnum;
      boolean canReadPhTable = phoff >= ELF64_EHDR_SIZE && phentsize == ELF64_PHDR_SIZE
          && phnum > 0 && phTableBytes <= MAX_PHDR_TABLE_BYTES
          && phoff <= entry.getSize() - phTableBytes;

      byte[] phTable = canReadPhTable ? new byte[(int) phTableBytes] : null;
      int phCaptured = 0;
      boolean phParsed = false;
      List<NoteRange> noteRanges = new ArrayList<>();
      List<byte[]> noteBuffers = new ArrayList<>();
      List<Integer> noteCaptured = new ArrayList<>();

      byte[] buf = new byte[64 * 1024];
      long pos = ELF64_EHDR_SIZE;
      int count;
      while ((count = input.read(buf)) >= 0) {
        if (count == 0) continue;
        digest.update(buf, 0, count);
        long chunkStart = pos;
        long chunkEnd = pos + count;

        if (phTable != null && !phParsed) {
          phCaptured += copyOverlap(buf, chunkStart, chunkEnd, phoff, phTable);
          if (phCaptured == phTable.length) {
            phParsed = true;
            for (int i = 0; i < phnum; i++) {
              int off = i * ELF64_PHDR_SIZE;
              if (littleInt(phTable, off) != PT_NOTE) continue;
              long nOff = littleLong(phTable, off + 8);
              long nSize = littleLong(phTable, off + 32);
              if (nOff < 0 || nSize <= 0 || nSize > MAX_NOTE_SEGMENT_BYTES
                  || nOff > entry.getSize() - nSize) continue;
              NoteRange range = new NoteRange(nOff, (int) nSize);
              if (nOff < chunkStart) {
                lateNotes.add(range);
              } else {
                noteRanges.add(range);
                byte[] noteBuf = new byte[range.size];
                int got = copyOverlap(buf, chunkStart, chunkEnd, range.offset, noteBuf);
                noteBuffers.add(noteBuf);
                noteCaptured.add(got);
              }
            }
          }
        } else if (phParsed) {
          for (int i = 0; i < noteRanges.size(); i++) {
            int got = noteCaptured.get(i);
            NoteRange range = noteRanges.get(i);
            if (got < range.size) {
              got += copyOverlap(buf, chunkStart, chunkEnd, range.offset, noteBuffers.get(i));
              noteCaptured.set(i, got);
            }
          }
        }
        pos = chunkEnd;
      }

      for (int i = 0; i < noteRanges.size() && buildId == null; i++) {
        if (noteCaptured.get(i) == noteRanges.get(i).size) {
          buildId = parseBuildIdNote(noteBuffers.get(i));
        }
      }
      sha = hex(digest.digest());
    }

    if (buildId == null && !lateNotes.isEmpty()) {
      for (NoteRange range : lateNotes) {
        byte[] segment = readZipSlice(zip, entry, range.offset, range.size);
        if (segment != null) {
          buildId = parseBuildIdNote(segment);
          if (buildId != null) break;
        }
      }
    }
    return new Inspection(sha, buildId);
  }

  private static byte[] readZipSlice(ZipFile zip, ZipEntry entry, long offset, int size)
      throws Exception {
    try (InputStream input = zip.getInputStream(entry)) {
      long remaining = offset;
      byte[] skipBuf = new byte[8192];
      while (remaining > 0) {
        int step = input.read(skipBuf, 0, (int) Math.min(skipBuf.length, remaining));
        if (step < 0) return null;
        remaining -= step;
      }
      byte[] out = new byte[size];
      int got = 0;
      while (got < size) {
        int step = input.read(out, got, size - got);
        if (step < 0) return null;
        got += step;
      }
      return out;
    }
  }

  private static int copyOverlap(byte[] chunk, long chunkStart, long chunkEnd,
      long targetStart, byte[] target) {
    long targetEnd = targetStart + target.length;
    long from = Math.max(chunkStart, targetStart);
    long to = Math.min(chunkEnd, targetEnd);
    if (to <= from) return 0;
    int len = (int) (to - from);
    System.arraycopy(chunk, (int) (from - chunkStart), target, (int) (from - targetStart), len);
    return len;
  }

  private static String readBuildIdRandomAccess(RandomAccessFile raf) throws Exception {
    long fileSize = raf.length();
    if (fileSize < ELF64_EHDR_SIZE) {
      throw new IllegalArgumentException("truncated ELF header");
    }
    byte[] ehdr = new byte[ELF64_EHDR_SIZE];
    raf.seek(0);
    raf.readFully(ehdr);
    verifyAarch64ElfHeader(ehdr);
    long phoff = littleLong(ehdr, 32);
    int phentsize = littleShort(ehdr, 54);
    int phnum = littleShort(ehdr, 56);
    long phTableBytes = (long) phentsize * phnum;
    if (phoff < ELF64_EHDR_SIZE || phentsize != ELF64_PHDR_SIZE || phnum <= 0
        || phTableBytes > MAX_PHDR_TABLE_BYTES || phoff > fileSize - phTableBytes) {
      return null;
    }
    byte[] phTable = new byte[(int) phTableBytes];
    raf.seek(phoff);
    raf.readFully(phTable);
    for (int i = 0; i < phnum; i++) {
      int off = i * ELF64_PHDR_SIZE;
      if (littleInt(phTable, off) != PT_NOTE) continue;
      long nOff = littleLong(phTable, off + 8);
      long nSize = littleLong(phTable, off + 32);
      if (nOff < 0 || nSize <= 0 || nSize > MAX_NOTE_SEGMENT_BYTES || nOff > fileSize - nSize) {
        continue;
      }
      byte[] segment = new byte[(int) nSize];
      raf.seek(nOff);
      raf.readFully(segment);
      String buildId = parseBuildIdNote(segment);
      if (buildId != null) return buildId;
    }
    return null;
  }

  static String parseBuildIdNote(byte[] segment) {
    int cursor = 0;
    while (cursor + 12 <= segment.length) {
      int namesz = littleInt(segment, cursor);
      int descsz = littleInt(segment, cursor + 4);
      int type = littleInt(segment, cursor + 8);
      cursor += 12;
      if (namesz < 0 || descsz < 0) break;
      long nameAligned = align4(namesz);
      long descAligned = align4(descsz);
      if (cursor + nameAligned + descAligned > segment.length) break;
      int nameStart = cursor;
      cursor += (int) nameAligned;
      int descStart = cursor;
      cursor += (int) descAligned;
      if (type != NT_GNU_BUILD_ID || namesz != 4 || descsz == 0 || descsz > 64
          || segment[nameStart] != 'G' || segment[nameStart + 1] != 'N'
          || segment[nameStart + 2] != 'U' || segment[nameStart + 3] != 0) continue;
      char[] hexChars = "0123456789abcdef".toCharArray();
      char[] encoded = new char[descsz * 2];
      for (int i = 0; i < descsz; i++) {
        int v = segment[descStart + i] & 0xff;
        encoded[i * 2] = hexChars[v >>> 4];
        encoded[i * 2 + 1] = hexChars[v & 0x0f];
      }
      return new String(encoded);
    }
    return null;
  }

  static void verifyAarch64ElfHeader(byte[] header) {
    if (header.length < 20
        || header[0] != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F'
        || header[4] != 2 || header[5] != 1 || header[6] != 1
        || header[16] != 3 || header[17] != 0
        || (header[18] & 255) != 183 || header[19] != 0) {
      throw new IllegalArgumentException("requires little-endian AArch64 ELF shared library");
    }
  }

  private static byte[] readExact(InputStream input, int size) throws Exception {
    byte[] value = new byte[size];
    int offset = 0;
    while (offset < size) {
      int count = input.read(value, offset, size - offset);
      if (count < 0) throw new IllegalArgumentException("truncated artifact header");
      offset += count;
    }
    return value;
  }


  private static long align4(long value) {
    return (value + 3L) & ~3L;
  }

  private static int littleShort(byte[] bytes, int offset) {
    return (bytes[offset] & 255) | ((bytes[offset + 1] & 255) << 8);
  }

  private static int littleInt(byte[] bytes, int offset) {
    return (bytes[offset] & 255)
        | ((bytes[offset + 1] & 255) << 8)
        | ((bytes[offset + 2] & 255) << 16)
        | ((bytes[offset + 3] & 255) << 24);
  }

  private static long littleLong(byte[] bytes, int offset) {
    return (littleInt(bytes, offset) & 0xffffffffL)
        | ((long) littleInt(bytes, offset + 4) << 32);
  }

  private static String hex(byte[] bytes) {
    char[] digits = "0123456789abcdef".toCharArray();
    char[] result = new char[bytes.length * 2];
    for (int i = 0; i < bytes.length; i++) {
      result[i * 2] = digits[(bytes[i] & 255) >>> 4];
      result[i * 2 + 1] = digits[bytes[i] & 15];
    }
    return new String(result);
  }

  private static final class NoteRange {
    final long offset;
    final int size;
    NoteRange(long offset, int size) {
      this.offset = offset;
      this.size = size;
    }
  }
}
