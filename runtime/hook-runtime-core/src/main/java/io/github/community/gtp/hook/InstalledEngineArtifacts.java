package io.github.community.gtp.hook;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the installed APK set and resolves ARM64 engine libraries, supporting both extracted
 * {@code nativeLibraryDir/lib*.so} files and APK-embedded {@code apkPath!/lib/arm64-v8a/lib*.so}
 * entries ({@code extractNativeLibs="false"}).
 */
public final class InstalledEngineArtifacts {
  public final int metadataVersion;
  public final String metadataSha256;
  public final String unitySha256;
  public final String il2cppSha256;
  public final String unityBuildId;
  public final String il2cppBuildId;
  public final String unityPath;
  public final String il2cppPath;

  private InstalledEngineArtifacts(
      int metadataVersion,
      String metadataSha256,
      ResolvedLibrary unity,
      ResolvedLibrary il2cpp) {
    this.metadataVersion = metadataVersion;
    this.metadataSha256 = metadataSha256;
    this.unitySha256 = unity.sha256;
    this.il2cppSha256 = il2cpp.sha256;
    this.unityBuildId = unity.buildId;
    this.il2cppBuildId = il2cpp.buildId;
    this.unityPath = unity.runtimePath;
    this.il2cppPath = il2cpp.runtimePath;
  }

  public static InstalledEngineArtifacts read(File baseApk, List<File> splits, File nativeDirectory)
      throws Exception {
    List<File> archives = new ArrayList<>();
    archives.add(baseApk);
    if (splits != null) archives.addAll(splits);
    String metadataDigest;
    int version;
    try (ZipFile zip = new ZipFile(baseApk)) {
      ZipEntry entry = zip.getEntry("assets/bin/Data/Managed/Metadata/global-metadata.dat");
      if (entry == null) throw new IllegalArgumentException("missing IL2CPP metadata");
      try (InputStream input = zip.getInputStream(entry)) {
        byte[] header = header(input, 8);
        if (littleInt(header, 0) != 0xfab11baf) {
          throw new IllegalArgumentException("invalid IL2CPP metadata magic");
        }
        version = littleInt(header, 4);
        metadataDigest = digest(input, header);
      }
    }
    return new InstalledEngineArtifacts(
        version,
        metadataDigest,
        verifyLibrary(archives, nativeDirectory, "libunity.so"),
        verifyLibrary(archives, nativeDirectory, "libil2cpp.so"));
  }

  public static String readIl2CppBuildId(File baseApk, List<File> splits, File nativeDirectory)
      throws Exception {
    List<File> archives = new ArrayList<>();
    archives.add(baseApk);
    if (splits != null) archives.addAll(splits);
    return verifyLibrary(archives, nativeDirectory, "libil2cpp.so").buildId;
  }

  private static ResolvedLibrary verifyLibrary(
      List<File> archives, File directory, String name) throws Exception {
    ElfLibraryInspector.Inspection apkInspection = null;
    File sourceArchive = null;
    int sourceMethod = -1;
    String member = "lib/arm64-v8a/" + name;
    for (File archive : archives) {
      try (ZipFile zip = new ZipFile(archive)) {
        ZipEntry entry = zip.getEntry(member);
        if (entry == null) continue;
        if (apkInspection != null) {
          throw new IllegalArgumentException("ambiguous installed library: " + name);
        }
        apkInspection = ElfLibraryInspector.inspectZipEntry(zip, entry);
        sourceArchive = archive;
        sourceMethod = entry.getMethod();
      }
    }
    if (apkInspection == null || sourceArchive == null) {
      throw new IllegalArgumentException("library absent from installed APK set: " + name);
    }
    File extracted = (directory == null) ? null : new File(directory, name);
    boolean extractedPresent = false;
    if (extracted != null) {
      try {
        BasicFileAttributes attributes = Files.readAttributes(extracted.toPath(), BasicFileAttributes.class);
        if (!attributes.isRegularFile()) throw new IllegalArgumentException("not a library file: " + extracted);
        extractedPresent = true;
      } catch (NoSuchFileException missing) {
        // Only absence permits the APK-member path. Access/SELinux errors propagate.
      }
    }
    if (extractedPresent) {
      ElfLibraryInspector.Inspection diskInspection = ElfLibraryInspector.inspectFile(extracted);
      if (!apkInspection.sha256.equals(diskInspection.sha256)) {
        throw new IllegalArgumentException("extracted library differs from installed APK: " + name);
      }
      return new ResolvedLibrary(
          extracted.getAbsolutePath(), apkInspection.sha256, apkInspection.buildId);
    }
    if (sourceMethod != ZipEntry.STORED) {
      throw new IllegalArgumentException(
          "unextracted library must be STORED uncompressed in APK: " + name);
    }
    String embeddedPath = sourceArchive.getAbsolutePath() + "!/" + member;
    return new ResolvedLibrary(embeddedPath, apkInspection.sha256, apkInspection.buildId);
  }

  private static byte[] header(InputStream input, int size) throws Exception {
    byte[] value = new byte[size];
    int offset = 0;
    while (offset < size) {
      int count = input.read(value, offset, size - offset);
      if (count < 0) throw new IllegalArgumentException("truncated artifact header");
      offset += count;
    }
    return value;
  }

  private static int littleInt(byte[] value, int offset) {
    return (value[offset] & 255)
        | ((value[offset + 1] & 255) << 8)
        | ((value[offset + 2] & 255) << 16)
        | ((value[offset + 3] & 255) << 24);
  }

  private static String digest(InputStream input, byte[] prefix) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    digest.update(prefix);
    byte[] buffer = new byte[64 * 1024];
    int count;
    while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
    char[] hex = "0123456789abcdef".toCharArray();
    byte[] bytes = digest.digest();
    char[] result = new char[bytes.length * 2];
    for (int i = 0; i < bytes.length; i++) {
      result[i * 2] = hex[(bytes[i] & 255) >>> 4];
      result[i * 2 + 1] = hex[bytes[i] & 15];
    }
    return new String(result);
  }

  private static final class ResolvedLibrary {
    final String runtimePath;
    final String sha256;
    final String buildId;

    ResolvedLibrary(String runtimePath, String sha256, String buildId) {
      this.runtimePath = runtimePath;
      this.sha256 = sha256;
      this.buildId = buildId;
    }
  }
}
