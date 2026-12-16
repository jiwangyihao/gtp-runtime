package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.community.TranslationPack;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Network I/O never owns the configuration lock. Recheck the source before publishing a result. */
final class PackSources {
  interface Installer {
    String store(PackStoreState.Transaction transaction, File temporary, JSONObject entry, String name) throws Exception;
  }

  private final PackStoreState configuration;
  private final GtpPackFiles files;

  PackSources(PackStoreState configuration, GtpPackFiles files) {
    this.configuration = configuration;
    this.files = files;
  }

  private static final class Source {
    final String id, url, revision;

    Source(JSONObject source) throws Exception {
      if (!source.optBoolean("enabled")) throw new IllegalStateException("来源已停用");
      id = source.getString("id");
      url = source.getString("url");
      revision = source.optString("cacheRevision");
    }

    JSONObject current(JSONObject state) throws Exception {
      JSONObject source = GtpPackStore.find(state.getJSONArray("sources"), "id", id);
      return source != null && source.optBoolean("enabled") && url.equals(source.optString("url"))
          && revision.equals(source.optString("cacheRevision")) ? source : null;
    }
  }

  void refresh(String id, String mirrorPrefix) throws Exception {
    Source source = configuration.access(t -> new Source(GtpPackStore.source(t.state, id)));
    String name;
    JSONArray entries;
    try {
      String prefix = GtpPackFiles.mirrorPrefix(mirrorPrefix);
      byte[] bytes = files.index(source.url, prefix);
      name = (prefix.isEmpty() ? "" : "[镜像索引] ") + CommunityProtocol.text(CommunityProtocol.json(bytes), "name");
      // The mirror or release endpoint is a transport only, never the base of relative URLs.
      entries = CommunityProtocol.index(bytes, source.url, id, name);
      for (int i = 0; i < entries.length(); i++) {
        JSONObject entry = entries.getJSONObject(i);
        if ("translation-pack".equals(entry.getString("type"))) byteLength(entry);
      }
    } catch (Exception error) {
      // Parser excerpts and subscription URLs can contain credentials.
      String message = "刷新失败（" + error.getClass().getSimpleName() + "），保留上次成功缓存";
      configuration.access(transaction -> {
        JSONObject current = source.current(transaction.state);
        if (current != null) {
          current.put("lastError", message);
          transaction.save();
        }
        return null;
      });
      throw new IllegalStateException(message, error);
    }
    configuration.access(transaction -> {
      JSONObject current = source.current(transaction.state);
      if (current == null) throw new IllegalStateException("刷新期间来源已改变，请重新刷新");
      current.put("name", name).put("cache", entries).put("cacheRevision", UUID.randomUUID().toString())
          .put("lastSuccess", System.currentTimeMillis()).put("lastError", "");
      transaction.save();
      return null;
    });
  }

  static long byteLength(JSONObject entry) throws Exception {
    JSONObject artifact = entry.getJSONObject("manifest").getJSONObject("artifact");
    if (!artifact.has("byteLength")) return -1;
    Object value = artifact.get("byteLength");
    if (value instanceof Long || value instanceof Integer) {
      long length = ((Number) value).longValue();
      if (length > 0 && length <= TranslationPack.MAX_PACK_BYTES) return length;
    }
    throw new IllegalArgumentException("制品 byteLength 必须为不超过 256 MiB 的正整数");
  }

  private static final class Artifact {
    final Source source;
    final String url, sha, type;
    final long length;

    Artifact(JSONObject owner, JSONObject entry, boolean allowModules) throws Exception {
      source = new Source(owner);
      if (!source.id.equals(entry.getString("sourceId"))) throw new IllegalArgumentException("制品来源不匹配");
      String type = entry.getString("type");
      if (!"translation-pack".equals(type) && !(allowModules && "module".equals(type)))
        throw new IllegalArgumentException("此入口只接受纯数据翻译包");
      url = entry.getString("url");
      sha = entry.getString("sha256");
      this.type = type;
      if (!sha.equalsIgnoreCase(entry.getJSONObject("manifest").getJSONObject("artifact").getString("sha256"))
          || !entry.getString("key").equals(CommunityProtocol.key(source.id, type, entry.getString("id"),
              entry.getString("version"), sha))) throw new IllegalArgumentException("来源缓存的制品标识或摘要不一致");
      length = byteLength(entry);
    }

    JSONObject current(JSONObject state, String key) throws Exception {
      JSONObject owner = source.current(state);
      JSONObject entry = owner == null ? null : GtpPackStore.find(owner.optJSONArray("cache"), "key", key);
      if (entry == null || !source.id.equals(entry.getString("sourceId")) || !type.equals(entry.getString("type"))
          || !sha.equals(entry.getString("sha256")) || !url.equals(entry.getString("url"))
          || length != byteLength(entry)) throw new IllegalStateException("下载期间来源制品已改变，请重新选择");
      // The installer replaces top-level metadata only; keep the cached manifest untouched.
      JSONObject pin = new JSONObject();
      for (java.util.Iterator<String> fields = entry.keys(); fields.hasNext();) {
        String field = fields.next();
        pin.put(field, entry.get(field));
      }
      return pin;
    }
  }

  private static Artifact available(JSONObject state, String key, boolean allowModules) throws Exception {
    JSONArray sources = state.getJSONArray("sources");
    for (int i = 0; i < sources.length(); i++) {
      JSONObject source = sources.getJSONObject(i);
      if (!source.optBoolean("enabled")) continue;
      JSONObject entry = GtpPackStore.find(source.optJSONArray("cache"), "key", key);
      if (entry != null) return new Artifact(source, entry, allowModules);
    }
    throw new IllegalArgumentException("制品未在启用来源缓存中找到，请刷新来源");
  }

  String install(String key, String mirror, PackDownload download, boolean allowModules, File cache,
      Installer installer) throws Exception {
    if (download != null) download.begin();
    try {
      Artifact found = configuration.access(t -> available(t.state, key, allowModules));
      File temporary = File.createTempFile("gtp-download-", ".tmp", cache);
      try {
        try (FileOutputStream output = new FileOutputStream(temporary)) {
          files.artifact(found.url, mirror, (int) TranslationPack.MAX_PACK_BYTES, found.length, output, download,
              GtpPackStore.OFFICIAL_INDEX.equals(found.source.url) && "translation-pack".equals(found.type), found.sha);
          output.getFD().sync();
        }
        if (download != null) download.verifying();
        return configuration.access(transaction -> {
          JSONObject entry = found.current(transaction.state, key);
          return installer.store(transaction, temporary, entry, entry.optString("name"));
        });
      } finally {
        GtpPackFiles.remove(temporary);
      }
    } finally {
      if (download != null) download.finish();
    }
  }
}
