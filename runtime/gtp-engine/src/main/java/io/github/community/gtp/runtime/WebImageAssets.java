package io.github.community.gtp.runtime;

import android.net.Uri;
import android.util.Base64;
import io.github.community.gtp.community.TranslationPack;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Verified pack image descriptors; PNG bytes are rechecked when a page requests them. */
final class WebImageAssets {
  private WebImageAssets() {}

  static List<Artwork> load(TranslationPack pack, String path, JSONObject manifest) throws Exception {
    if (!"gtp.web-image-assets/v1".equals(manifest.getString("schema"))) {
      throw new IllegalArgumentException("网页图片清单协议无效");
    }
    JSONArray rows = manifest.getJSONArray("images");
    if (rows.length() > 128) throw new IllegalArgumentException("网页图片数量超限");
    List<Artwork> result = new ArrayList<>(rows.length());
    for (int i = 0; i < rows.length(); i++) result.add(new Artwork(pack, path, rows.getJSONObject(i)));
    return result;
  }

  static Map<String, Artwork> definitions(List<Artwork> rows) {
    Map<String, Artwork> result = new LinkedHashMap<>();
    Set<String> conflicts = new HashSet<>();
    for (Artwork artwork : rows) {
      Artwork previous = result.get(artwork.url);
      if (previous == null) result.put(artwork.url, artwork);
      else if (!previous.sameContent(artwork)) conflicts.add(artwork.url);
    }
    for (String url : conflicts) result.remove(url);
    if (result.size() > 128) throw new IllegalArgumentException("网页图片数量超限");
    long total = 0;
    for (Artwork artwork : result.values()) {
      total += artwork.length;
      if (total > 16L * 1024 * 1024) throw new IllegalArgumentException("网页图片总大小超限");
    }
    return Collections.unmodifiableMap(result);
  }

  static String json(Map<String, Artwork> definitions) throws Exception {
    JSONArray result = new JSONArray();
    for (Artwork artwork : definitions.values()) {
      result.put(new JSONObject().put("imgUrl", artwork.url).put("asset", artwork.asset)
          .put("width", artwork.width).put("height", artwork.height));
    }
    return result.toString();
  }

  static final class Artwork {
    final TranslationPack pack;
    final String url, asset, sha256, sourceSha256;
    final int width, height, length;

    Artwork(TranslationPack pack, String manifest, JSONObject row) throws Exception {
      this.pack = pack;
      url = row.getString("imgUrl");
      Uri uri = Uri.parse(url);
      asset = TranslationPackRules.imagePath(manifest, row.getString("asset"));
      sha256 = row.getString("sha256");
      sourceSha256 = row.getString("sourceSha256");
      width = integer(row, "width", 8192);
      height = integer(row, "height", 8192);
      length = integer(row, "byteLength", 8 * 1024 * 1024);
      if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
          || uri.getFragment() != null || !asset.endsWith(".png")
          || !sha256.matches("[0-9a-f]{64}") || !sourceSha256.matches("[0-9a-f]{64}")
          || (long) width * height > 8_388_608L || length < 24) {
        throw new IllegalArgumentException("网页图片资产定义无效");
      }
    }

    boolean sameContent(Artwork other) {
      return width == other.width && height == other.height && length == other.length
          && sha256.equals(other.sha256) && sourceSha256.equals(other.sourceSha256);
    }

    String encoded() throws Exception {
      byte[] bytes = TranslationPackRules.imageBytes(pack, asset, 8 * 1024 * 1024);
      if (bytes.length != length) throw new IllegalArgumentException("网页图片资产大小不符");
      ByteBuffer header = ByteBuffer.wrap(bytes);
      if (header.getInt() != 0x89504e47 || header.getInt() != 0x0d0a1a0a
          || header.getInt() != 13 || header.getInt() != 0x49484452
          || header.getInt() != width || header.getInt() != height) {
        throw new IllegalArgumentException("网页图片摘要或尺寸不符");
      }
      return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }
  }

  private static int integer(JSONObject row, String key, int maximum) throws Exception {
    Object value = row.get(key);
    if (!(value instanceof Number)) throw new IllegalArgumentException("网页图片需要整数");
    Number number = (Number) value;
    long result = number.longValue();
    if (result < 1 || result > maximum || number.doubleValue() != result) {
      throw new IllegalArgumentException("网页图片整数超出范围");
    }
    return (int) result;
  }
}
