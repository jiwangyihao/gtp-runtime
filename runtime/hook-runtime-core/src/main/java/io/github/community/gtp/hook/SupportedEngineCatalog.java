package io.github.community.gtp.hook;

import java.util.List;

/** 只维护引擎 ABI；游戏身份由选中的翻译包提供。 */
public final class SupportedEngineCatalog {
  private static final EngineBuild UNITY_IL2CPP_TMP = new EngineBuild(
      "unity-il2cpp-tmp",
      31,
      "dd6b7d33905ec6a3b18415d88bb7968442541132",
      "7bd6fe429f8b87c744367bef05c224681d59eee128abefbd2077ac50f2509ddf");

  private SupportedEngineCatalog() {}

  public static EngineBuild find(String engineId) {
    return UNITY_IL2CPP_TMP.engineId().equals(engineId) ? UNITY_IL2CPP_TMP : null;
  }

  public static GameAdapterProfile profile(String engineId, String packageName,
      List<String> signatures, Integer versionCode, String versionName, String buildId) {
    EngineBuild engine = find(engineId);
    if (engine == null) throw new IllegalArgumentException("unsupported engine: " + engineId);
    return new GameAdapterProfile(engine, packageName, signatures, versionCode, versionName, buildId);
  }

  public static final class EngineBuild {
    private final String engineId;
    private final int metadataVersion;
    private final String unityBuildId;
    private final String unitySha256;

    private EngineBuild(String engineId, int metadataVersion, String unityBuildId,
        String unitySha256) {
      this.engineId = engineId;
      this.metadataVersion = metadataVersion;
      this.unityBuildId = unityBuildId;
      this.unitySha256 = unitySha256;
    }

    public String engineId() { return engineId; }
    public int metadataVersion() { return metadataVersion; }
    public String unityBuildId() { return unityBuildId; }
    public String unitySha256() { return unitySha256; }
  }
}
