package io.github.community.gtp.hook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 选中翻译包声明的目标身份、可选约束和受支持的引擎 ABI。 */
public final class GameAdapterProfile {
  private final String packageName;
  private final List<String> signatureSha256;
  private final SupportedEngineCatalog.EngineBuild engine;
  private final Integer versionCode;
  private final String versionName;
  private final String buildId;

  GameAdapterProfile(SupportedEngineCatalog.EngineBuild engine, String packageName,
      List<String> signatures, Integer versionCode, String versionName, String buildId) {
    this.engine = engine;
    this.packageName = requireText(packageName);
    if (signatures == null || signatures.isEmpty()) {
      throw new IllegalArgumentException("signatureSha256 must not be empty");
    }
    ArrayList<String> copy = new ArrayList<>(signatures.size());
    for (String signature : signatures) copy.add(requireText(signature));
    this.signatureSha256 = Collections.unmodifiableList(copy);
    if (versionCode != null && versionCode <= 0) {
      throw new IllegalArgumentException("versionCode must be positive");
    }
    this.versionCode = versionCode;
    this.versionName = versionName == null ? null : requireText(versionName);
    this.buildId = buildId == null ? null : requireText(buildId);
  }

  public String packageName() { return packageName; }
  public List<String> signatureSha256() { return signatureSha256; }
  public String gameProfileRef() { return engine.engineId(); }
  public int metadataVersion() { return engine.metadataVersion(); }
  public String unityBuildId() { return engine.unityBuildId(); }
  public String unitySha256() { return engine.unitySha256(); }

  public boolean matchesInstall(String packageName, int versionCode, String versionName,
      List<String> signatures) {
    return matchesVersion(versionCode, versionName) && matchesGame(packageName, signatures);
  }

  public boolean matchesGame(String packageName, List<String> signatures) {
    return this.packageName.equals(packageName) && matchingSignature(signatures) != null;
  }

  /** Android 层复核制品来源和字节后，绑定实际安装身份，而不是包声明的首个签名。 */
  public EngineAdapterSpec bind(EngineTargetIdentity target, int actualMetadataVersion,
      String actualUnityBuildId, String actualUnitySha256,
      String actualIl2CppBuildId, String actualIl2CppSha256) {
    String signature = target == null ? null : matchingSignature(target.signatureSha256());
    if (signature == null || !packageName.equals(target.packageName())
        || !matchesVersion(target.versionCode(), target.versionName())
        || !gameProfileRef().equals(target.gameProfileRef())) {
      throw new IllegalArgumentException("game identity does not match adapter profile");
    }
    if (metadataVersion() != actualMetadataVersion
        || !unityBuildId().equalsIgnoreCase(actualUnityBuildId)
        || !unitySha256().equalsIgnoreCase(actualUnitySha256)) {
      throw new IllegalArgumentException("unsupported engine ABI");
    }
    if (!target.metadataSha256().matches("[0-9a-fA-F]{64}")
        || actualIl2CppSha256 == null || !actualIl2CppSha256.matches("[0-9a-fA-F]{64}")
        || actualIl2CppBuildId == null || !actualIl2CppBuildId.matches("[0-9a-fA-F]{8,128}")) {
      throw new IllegalArgumentException("invalid observed artifact identity");
    }
    if (buildId != null && !buildId.equalsIgnoreCase(actualIl2CppBuildId)) {
      throw new IllegalArgumentException("IL2CPP build does not match adapter profile");
    }
    return new EngineAdapterSpec(target.packageName(), target.versionCode(), target.versionName(),
        gameProfileRef(), signature, target.metadataSha256(), actualUnityBuildId,
        actualUnitySha256, actualIl2CppBuildId, actualIl2CppSha256);
  }

  private boolean matchesVersion(int versionCode, String versionName) {
    return versionCode > 0 && versionName != null && !versionName.trim().isEmpty()
        && (this.versionCode == null || this.versionCode == versionCode)
        && (this.versionName == null || this.versionName.equals(versionName));
  }

  private String matchingSignature(List<String> signatures) {
    if (signatures != null) {
      for (String actual : signatures) {
        for (String expected : signatureSha256) {
          if (expected.equalsIgnoreCase(actual)) return actual;
        }
      }
    }
    return null;
  }

  private static String requireText(String value) {
    if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("profile field is blank");
    return value;
  }
}
