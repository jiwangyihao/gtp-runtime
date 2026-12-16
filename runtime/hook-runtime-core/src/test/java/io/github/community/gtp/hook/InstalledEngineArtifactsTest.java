package io.github.community.gtp.hook;

import static org.junit.Assert.*;
import java.io.File;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InstalledEngineArtifactsTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private byte[] elf() {
    byte[] bytes = new byte[64];
    bytes[0] = 0x7f; bytes[1] = 'E'; bytes[2] = 'L'; bytes[3] = 'F';
    bytes[4] = 2; bytes[5] = 1; bytes[6] = 1; bytes[16] = 3; bytes[18] = (byte) 183;
    return bytes;
  }

  private File archive(String name, String[] names, byte[][] contents) throws Exception {
    File file = temporary.newFile(name);
    try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
      for (int i = 0; i < names.length; i++) {
        zip.putNextEntry(new ZipEntry(names[i])); zip.write(contents[i]); zip.closeEntry();
      }
    }
    return file;
  }

  private File base() throws Exception {
    return archive("base.apk", new String[]{"assets/bin/Data/Managed/Metadata/global-metadata.dat"},
        new byte[][]{{(byte) 0xaf, 0x1b, (byte) 0xb1, (byte) 0xfa, 31, 0, 0, 0}});
  }

  private File split(byte[] unity, byte[] il2cpp) throws Exception {
    return archive("arm64.apk", new String[]{"lib/arm64-v8a/libunity.so", "lib/arm64-v8a/libil2cpp.so"},
        new byte[][]{unity, il2cpp});
  }

  private File extracted(byte[] unity, byte[] il2cpp) throws Exception {
    File folder = temporary.newFolder("lib");
    Files.write(new File(folder, "libunity.so").toPath(), unity);
    Files.write(new File(folder, "libil2cpp.so").toPath(), il2cpp);
    return folder;
  }

  @Test public void acceptsMatchingInstalledSplitArtifacts() throws Exception {
    byte[] unity = elf(), il2cpp = elf(); il2cpp[40] = 7;
    InstalledEngineArtifacts result = InstalledEngineArtifacts.read(base(),
        Collections.singletonList(split(unity, il2cpp)), extracted(unity, il2cpp));
    assertEquals(31, result.metadataVersion);
    assertNotEquals(result.unitySha256, result.il2cppSha256);
  }

  @Test public void rejectsExtractedLibraryChangedAfterInstallation() throws Exception {
    byte[] original = elf(), changed = elf(); changed[40] = 9;
    File base = base(), split = split(original, original), extracted = extracted(original, changed);
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base, Collections.singletonList(split), extracted));
  }

  @Test public void rejectsWrongAbiEvenWhenExtractedBytesMatch() throws Exception {
    byte[] wrong = elf(); wrong[18] = 62;
    File base = base(), split = split(wrong, wrong), extracted = extracted(wrong, wrong);
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base, Collections.singletonList(split), extracted));
  }

  @Test public void rejectsAmbiguousLibrariesInApkSet() throws Exception {
    byte[] bytes = elf(); File base = base(), split = split(bytes, bytes), extracted = extracted(bytes, bytes);
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base, java.util.Arrays.asList(split, split), extracted));
  }

  private byte[] elfWithBuildId(byte[] buildIdBytes) {
    // 64-byte Elf64_Ehdr + 56-byte Elf64_Phdr (PT_NOTE) + note payload.
    int noteSize = 12 + 4 + ((buildIdBytes.length + 3) & ~3);
    byte[] bytes = new byte[64 + 56 + noteSize];
    bytes[0] = 0x7f; bytes[1] = 'E'; bytes[2] = 'L'; bytes[3] = 'F';
    bytes[4] = 2; bytes[5] = 1; bytes[6] = 1;
    bytes[16] = 3; bytes[18] = (byte) 183;
    // e_phoff = 64
    bytes[32] = 64;
    // e_phentsize = 56, e_phnum = 1
    bytes[54] = 56;
    bytes[56] = 1;
    // Phdr[0]: p_type = PT_NOTE (4), p_offset = 120, p_filesz = noteSize
    int p = 64;
    bytes[p] = 4;
    bytes[p + 8] = 120;
    bytes[p + 32] = (byte) (noteSize & 0xff);
    bytes[p + 33] = (byte) ((noteSize >>> 8) & 0xff);
    // Note header: namesz=4 ("GNU\0"), descsz=buildIdBytes.length, type=3 (NT_GNU_BUILD_ID)
    int n = 120;
    bytes[n] = 4;
    bytes[n + 4] = (byte) buildIdBytes.length;
    bytes[n + 8] = 3;
    bytes[n + 12] = 'G'; bytes[n + 13] = 'N'; bytes[n + 14] = 'U'; bytes[n + 15] = 0;
    System.arraycopy(buildIdBytes, 0, bytes, n + 16, buildIdBytes.length);
    return bytes;
  }

  private File storedSplit(byte[] unity, byte[] il2cpp) throws Exception {
    File file = temporary.newFile("arm64-stored.apk");
    String[] names = new String[]{"lib/arm64-v8a/libunity.so", "lib/arm64-v8a/libil2cpp.so"};
    byte[][] contents = new byte[][]{unity, il2cpp};
    try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
      for (int i = 0; i < names.length; i++) {
        ZipEntry entry = new ZipEntry(names[i]);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(contents[i].length);
        entry.setCompressedSize(contents[i].length);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(contents[i]);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(contents[i]);
        zip.closeEntry();
      }
    }
    return file;
  }

  @Test public void supportsUnextractedStoredLibrariesAndParsesBuildId() throws Exception {
    byte[] unity = elfWithBuildId(new byte[]{0x01, 0x23, 0x45, 0x67});
    byte[] il2cpp = elfWithBuildId(new byte[]{(byte) 0xde, (byte) 0xad, (byte) 0xbe, (byte) 0xef});
    File splitApk = storedSplit(unity, il2cpp);
    File emptyLibDir = temporary.newFolder("empty-lib");

    InstalledEngineArtifacts result = InstalledEngineArtifacts.read(
        base(), Collections.singletonList(splitApk), emptyLibDir);
    assertEquals("01234567", result.unityBuildId);
    assertEquals("deadbeef", result.il2cppBuildId);
    assertEquals(splitApk.getAbsolutePath() + "!/lib/arm64-v8a/libunity.so", result.unityPath);
    assertEquals(splitApk.getAbsolutePath() + "!/lib/arm64-v8a/libil2cpp.so", result.il2cppPath);
    assertTrue(ElfLibraryInspector.isApkEmbeddedPath(result.il2cppPath));

    ElfLibraryInspector.Inspection inspected = ElfLibraryInspector.inspect(result.il2cppPath);
    assertEquals(result.il2cppSha256, inspected.sha256);
    assertEquals("deadbeef", inspected.buildId);
    assertEquals("deadbeef", ElfLibraryInspector.readBuildId(result.il2cppPath));
  }

  @Test public void rejectsUnextractedDeflatedLibrary() throws Exception {
    byte[] unity = elf(), il2cpp = elf();
    File deflatedSplit = split(unity, il2cpp);
    File emptyLibDir = temporary.newFolder("empty-lib-deflated");
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base(), Collections.singletonList(deflatedSplit), emptyLibDir));
  }

  @Test public void rejectsSameLibraryBasenameInDifferentSplits() throws Exception {
    byte[] approved = elfWithBuildId(new byte[]{1, 2, 3, 4});
    byte[] other = elfWithBuildId(new byte[]{5, 6, 7, 8});
    File base = base();
    File first = split(approved, approved);
    File second = archive("other-arm64.apk", new String[]{"lib/arm64-v8a/libil2cpp.so"},
        new byte[][]{other});
    File directory = extracted(approved, approved);
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base, Arrays.asList(first, second), directory));
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.readIl2CppBuildId(base, Arrays.asList(first, second), directory));
  }

  @Test public void profileBuildIdUsesTheSameExtractedAndEmbeddedValidation() throws Exception {
    byte[] approved = elfWithBuildId(new byte[]{1, 2, 3, 4});
    File noMetadata = archive("empty-base.apk", new String[0], new byte[0][]);
    File split = storedSplit(approved, approved);
    assertEquals("01020304", InstalledEngineArtifacts.readIl2CppBuildId(
        noMetadata, Collections.singletonList(split), null));
    File directory = temporary.newFolder("profile-lib");
    File library = new File(directory, "libil2cpp.so");
    Files.write(library.toPath(), approved);
    assertEquals("01020304", InstalledEngineArtifacts.readIl2CppBuildId(
        noMetadata, Collections.singletonList(split), directory));
    Files.write(library.toPath(), elfWithBuildId(new byte[]{5, 6, 7, 8}));
    assertThrows(IllegalArgumentException.class, () -> InstalledEngineArtifacts.readIl2CppBuildId(
        noMetadata, Collections.singletonList(split), directory));
  }

  @Test public void doesNotTreatNonFileExtractedPathsAsUnextractedLibraries() throws Exception {
    byte[] bytes = elf();
    File base = base(), split = storedSplit(bytes, bytes);
    File directory = temporary.newFolder("invalid-lib");
    Files.createDirectory(new File(directory, "libunity.so").toPath());
    Files.createDirectory(new File(directory, "libil2cpp.so").toPath());
    assertThrows(IllegalArgumentException.class,
        () -> InstalledEngineArtifacts.read(base, Collections.singletonList(split), directory));
    assertThrows(IllegalArgumentException.class, () -> InstalledEngineArtifacts.readIl2CppBuildId(
        base, Collections.singletonList(split), directory));
  }

  private void assertBuildIdForFileAndMember(String name, byte[] bytes, String expected) throws Exception {
    File file = temporary.newFile(name + ".so");
    Files.write(file.toPath(), bytes);
    File apk = archive(name + ".apk", new String[]{"lib/arm64-v8a/libil2cpp.so"}, new byte[][]{bytes});
    ElfLibraryInspector.Inspection regular = ElfLibraryInspector.inspect(file.getAbsolutePath());
    ElfLibraryInspector.Inspection embedded = ElfLibraryInspector.inspect(
        apk.getAbsolutePath() + "!/lib/arm64-v8a/libil2cpp.so");
    assertEquals(expected, regular.buildId);
    assertEquals(expected, embedded.buildId);
    assertEquals(regular.sha256, embedded.sha256);
    assertEquals(expected, ElfLibraryInspector.readBuildId(file.getAbsolutePath()));
  }

  @Test public void boundsUnsignedElfOffsetsBeforeReadingOrAllocating() throws Exception {
    byte[] tableOverflow = elfWithBuildId(new byte[]{1, 2, 3, 4});
    ByteBuffer.wrap(tableOverflow).order(ByteOrder.LITTLE_ENDIAN).putLong(32, Long.MAX_VALUE);
    assertBuildIdForFileAndMember("table-overflow", tableOverflow, null);
    byte[] noteOverflow = elfWithBuildId(new byte[]{1, 2, 3, 4});
    ByteBuffer.wrap(noteOverflow).order(ByteOrder.LITTLE_ENDIAN).putLong(72, Long.MAX_VALUE);
    assertBuildIdForFileAndMember("note-overflow", noteOverflow, null);
    byte[] truncated = Arrays.copyOf(elfWithBuildId(new byte[]{1, 2, 3, 4}), 139);
    assertBuildIdForFileAndMember("truncated-note", truncated, null);
  }

  @Test public void requiresTheExactGnuBuildIdOwner() throws Exception {
    byte[] bytes = elfWithBuildId(new byte[]{1, 2, 3, 4});
    bytes[135] = 'X';
    assertBuildIdForFileAndMember("gnu-prefix-is-not-gnu", bytes, null);
  }

  private byte[] relocatedNote(int programOffset, int noteOffset) {
    byte[] original = elfWithBuildId(new byte[]{1, 2, 3, 4});
    byte[] relocated = new byte[Math.max(programOffset + 56, noteOffset + original.length - 120)];
    System.arraycopy(original, 0, relocated, 0, 64);
    System.arraycopy(original, 64, relocated, programOffset, 56);
    System.arraycopy(original, 120, relocated, noteOffset, original.length - 120);
    ByteBuffer header = ByteBuffer.wrap(relocated).order(ByteOrder.LITTLE_ENDIAN);
    header.putLong(32, programOffset);
    header.putLong(programOffset + 8, noteOffset);
    return relocated;
  }

  @Test public void readsNotesAcrossChunksAndBeforeTheProgramTable() throws Exception {
    assertBuildIdForFileAndMember("chunk-boundary", relocatedNote(64, 65592), "01020304");
    assertBuildIdForFileAndMember("early-note", relocatedNote(70000, 128), "01020304");
  }

  @Test public void embeddedBuildIdsStayWithTheirOwnArchive() throws Exception {
    byte[] first = elfWithBuildId(new byte[]{1, 2, 3, 4});
    byte[] second = elfWithBuildId(new byte[]{5, 6, 7, 8});
    assertBuildIdForFileAndMember("first-split", first, "01020304");
    assertBuildIdForFileAndMember("second-split", second, "05060708");
  }
}
