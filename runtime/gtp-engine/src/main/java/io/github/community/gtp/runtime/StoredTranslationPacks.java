package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.community.TranslationPack;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

/** The registry is descriptive metadata, never proof that a pinned pack's bytes are still valid. */
final class StoredTranslationPacks {
  private static final String[] TARGET_FIELDS = {
      "engine", "packageName", "signatureSha256", "versionCode", "versionName", "buildId"
  };
  private StoredTranslationPacks() {}

  static TranslationPack open(File directory, JSONObject entry) throws Exception {
    String sha = entry.getString("sha256");
    if (!"translation-pack".equals(entry.getString("type")) || !sha.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException("不是有效的翻译包pin");
    TranslationPack pack = TranslationPack.open(new File(directory, sha), sha);
    verifyEntry(entry, pack.manifest());
    return pack;
  }

  static void verifyEntry(JSONObject entry, JSONObject manifest) throws Exception {
    String sha = entry.getString("sha256");
    if (!"translation-pack".equals(entry.getString("type"))
        || !sha.matches("[0-9a-f]{64}")
        || !entry.getString("key").equals(CommunityProtocol.key(entry.getString("sourceId"), "translation-pack",
            entry.getString("id"), entry.getString("version"), sha))
        || !entry.getString("id").equals(manifest.getString("id"))
        || !entry.getString("version").equals(manifest.getString("version")))
      throw new IllegalArgumentException("来源pin与翻译包 ID/版本/摘要不一致");
    JSONObject target = manifest.getJSONObject("target"), savedTarget = entry.getJSONObject("targetConstraints");
    JSONArray targets = entry.getJSONArray("targetPackages");
    if (targets.length() != 1 || !target.getString("packageName").equals(targets.getString(0)))
      throw new IllegalArgumentException("来源清单与翻译包目标不一致");
    for (String field : TARGET_FIELDS) {
      if (target.has(field) != savedTarget.has(field)
          || target.has(field) && !target.get(field).toString().equals(savedTarget.get(field).toString()))
        throw new IllegalArgumentException("已存目标约束与翻译包不一致: " + field);
    }
  }
}
