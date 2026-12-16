package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;

/** Immutable identity/artifact snapshot for one installed-game run, not a release whitelist. */
public final class EngineAdapterSpec {
  private final String packageName;
  private final int versionCode;
  private final String versionName;
  private final String gameProfileRef;
  private final String signatureSha256;
  private final String metadataSha256;
  private final String unityBuildId;
  private final String unitySha256;
  private final String il2cppBuildId;
  private final String il2cppSha256;

  public EngineAdapterSpec(
      String packageName,
      int versionCode,
      String versionName,
      String gameProfileRef,
      String signatureSha256,
      String metadataSha256,
      String unityBuildId,
      String unitySha256,
      String il2cppBuildId,
      String il2cppSha256) {
    this.packageName = requireText(packageName, "packageName");
    if (versionCode <= 0) throw new IllegalArgumentException("versionCode must be positive");
    this.versionCode = versionCode;
    this.versionName = requireText(versionName, "versionName");
    this.gameProfileRef = requireText(gameProfileRef, "gameProfileRef");
    this.signatureSha256 = requireText(signatureSha256, "signatureSha256");
    this.metadataSha256 = requireText(metadataSha256, "metadataSha256");
    this.unityBuildId = requireText(unityBuildId, "unityBuildId");
    this.unitySha256 = requireText(unitySha256, "unitySha256");
    this.il2cppBuildId = requireText(il2cppBuildId, "il2cppBuildId");
    this.il2cppSha256 = requireText(il2cppSha256, "il2cppSha256");
  }

  public String packageName() { return packageName; }
  public int versionCode() { return versionCode; }
  public String versionName() { return versionName; }
  public String gameProfileRef() { return gameProfileRef; }
  public String signatureSha256() { return signatureSha256; }
  public String metadataSha256() { return metadataSha256; }
  public String buildId(LibraryKind kind) {
    return kind == LibraryKind.UNITY ? unityBuildId : il2cppBuildId;
  }
  public String sha256(LibraryKind kind) {
    return kind == LibraryKind.UNITY ? unitySha256 : il2cppSha256;
  }

  public boolean matchesSession(GuestSessionRef session) {
    return session != null && packageName.equals(session.packageName());
  }

  public boolean matchesTarget(EngineTargetIdentity target) {
    if (target == null
        || !packageName.equals(target.packageName())
        || versionCode != target.versionCode()
        || !versionName.equals(target.versionName())
        || !gameProfileRef.equals(target.gameProfileRef())
        || !metadataSha256.equalsIgnoreCase(target.metadataSha256())) {
      return false;
    }
    for (String signature : target.signatureSha256()) {
      if (signatureSha256.equalsIgnoreCase(signature)) return true;
    }
    return false;
  }

  public boolean matchesLibrary(LibraryReady event) {
    return event != null
        && buildId(event.kind()).equalsIgnoreCase(event.buildId())
        && sha256(event.kind()).equalsIgnoreCase(event.sha256());
  }

  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value;
  }
}
