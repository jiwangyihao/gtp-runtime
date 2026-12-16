package io.github.community.gtp.runtime;

import android.util.Log;
import io.github.community.gtp.community.TranslationPack;
import io.github.community.gtp.engine.GtpEngineNative;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Select images for their recorded version and base APK, not by selector similarity. */
final class UnityImageRulePack {
  static final UnityImageRulePack EMPTY = new UnityImageRulePack(
      new String[0][], new int[0][], new byte[0][], false);
  private static final int MAX_REGIONS = 2048;
  private static final int MAX_PNG_BYTES = 8 * 1024 * 1024;
  private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
  private final String[][] selectors;
  private final int[][] layouts;
  private final byte[][] pngs;
  private final boolean applicable;

  private UnityImageRulePack(String[][] selectors, int[][] layouts, byte[][] pngs,
      boolean applicable) {
    this.selectors = selectors;
    this.layouts = layouts;
    this.pngs = pngs;
    this.applicable = applicable;
  }

  static UnityImageRulePack load(List<TranslationPackData> selected,
      TranslationPackRules.InstallationSource source) throws Exception {
    Map<List<String>, ImageDefinition> images = new LinkedHashMap<>();
    Set<List<String>> conflicts = new HashSet<>();
    boolean applicable = false;
    for (int packIndex = 0; packIndex < selected.size(); packIndex++) {
      TranslationPack pack = selected.get(packIndex).pack;
      String path = pack.manifest().optString("unityImages");
      if (path.isEmpty()) continue;
      JSONObject manifest = pack.readJson(path);
      if (!"gtp.unity-image-overlays/v3".equals(manifest.getString("schema"))) {
        throw new IllegalArgumentException("图片译文清单协议无效");
      }
      if (manifest.has("packageName")
          && !source.installation.packageName.equals(manifest.getString("packageName"))) {
        notApplicable(source.installation, "source-package-mismatch");
        continue;
      }
      if (!source.matches(manifest, "versionCode")) {
        notApplicable(source.installation, "source-installation-mismatch");
        continue;
      }
      applicable = true;
      JSONArray rows = manifest.getJSONArray("images");
      if (rows.length() > 256) throw new IllegalArgumentException("图片译文数量超限");
      Set<String> ids = new HashSet<>();
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        ImageDefinition image = new ImageDefinition(pack, path, "pack" + packIndex + "/image" + i, row);
        if (!ids.add(row.getString("id"))) throw new IllegalArgumentException("图片标识重复");
        List<String> key = Arrays.asList(image.selector[0], image.selector[2], image.selector[3],
            Integer.toString(image.sourceWidth), Integer.toString(image.sourceHeight));
        ImageDefinition previous = images.get(key);
        if (previous == null) images.put(key, image);
        else if (!previous.sameContent(image)) conflicts.add(key);
      }
    }
    for (List<String> key : conflicts) images.remove(key);
    if (images.size() > 256) throw new IllegalArgumentException("图片译文数量超限");
    List<String[]> selectors = new ArrayList<>();
    List<int[]> layouts = new ArrayList<>();
    List<byte[]> pngs = new ArrayList<>();
    long totalBytes = 0;
    for (ImageDefinition image : images.values()) {
      if (image.layouts.length > MAX_REGIONS - selectors.size()) {
        throw new IllegalArgumentException("图片文字区域数量超限");
      }
      for (int i = 0; i < image.layouts.length; i++) {
        int[] layout = image.layouts[i];
        int maximum = (int) Math.min(MAX_PNG_BYTES, MAX_TOTAL_BYTES - totalBytes);
        byte[] png = TranslationPackRules.imageBytes(image.pack, image.paths[i], maximum);
        totalBytes += png.length;
        if (be32(png, 0) != 0x89504e47 || be32(png, 4) != 0x0d0a1a0a
            || be32(png, 8) != 13 || be32(png, 12) != 0x49484452
            || be32(png, 16) != layout[4] || be32(png, 20) != layout[5]) {
          throw new IllegalArgumentException("图片文字资产格式或尺寸不匹配");
        }
        selectors.add(image.selector);
        layouts.add(layout);
        pngs.add(png);
      }
    }
    return new UnityImageRulePack(selectors.toArray(new String[0][]),
        layouts.toArray(new int[0][]), pngs.toArray(new byte[0][]), applicable);
  }

  private static final class ImageDefinition {
    final TranslationPack pack;
    final String[] selector, paths, hashes;
    final int[][] layouts;
    final int sourceWidth, sourceHeight;

    ImageDefinition(TranslationPack pack, String manifest, String runtimeId, JSONObject image)
        throws Exception {
      this.pack = pack;
      JSONObject selection = image.getJSONObject("selector");
      String kind = selection.getString("kind");
      if (kind.equals("resource")) {
        selector = new String[] {kind, runtimeId, selectorText(selection, "address"), ""};
      } else if (kind.equals("sprite")) {
        selector = new String[] {kind, runtimeId,
            selectorText(selection, "name"), selectorText(selection, "texture")};
      } else {
        throw new IllegalArgumentException("未知图片选择器");
      }
      sourceWidth = integer(image.get("sourceWidth"), 1, 8192);
      sourceHeight = integer(image.get("sourceHeight"), 1, 8192);
      String mode = image.getString("mode");
      if (!mode.equals("overlay") && !mode.equals("replace")) {
        throw new IllegalArgumentException("未知图片呈现方式");
      }
      boolean replacement = mode.equals("replace");
      JSONArray regions = image.getJSONArray("regions");
      if (regions.length() > MAX_REGIONS || (replacement && regions.length() != 1)) {
        throw new IllegalArgumentException("图片文字区域数量无效");
      }
      layouts = new int[regions.length()][];
      paths = new String[regions.length()];
      hashes = new String[regions.length()];
      for (int i = 0; i < regions.length(); i++) {
        JSONObject region = regions.getJSONObject(i);
        JSONArray box = region.getJSONArray("box");
        if (box.length() != 4) throw new IllegalArgumentException("图片文字区域必须包含四个坐标");
        int x = integer(box.get(0), 0, sourceWidth);
        int y = integer(box.get(1), 0, sourceHeight);
        int width = integer(box.get(2), 1, sourceWidth);
        int height = integer(box.get(3), 1, sourceHeight);
        if ((long) x + width > sourceWidth || (long) y + height > sourceHeight
            || (long) width * height > 8_388_608L) {
          throw new IllegalArgumentException("图片文字区域超出原图或像素限制");
        }
        if (replacement && (x != 0 || y != 0 || width != sourceWidth || height != sourceHeight)) {
          throw new IllegalArgumentException("替换图片尺寸必须与原图一致");
        }
        paths[i] = TranslationPackRules.imagePath(manifest, region.getString("asset"));
        hashes[i] = region.getString("sha256");
        layouts[i] = new int[] {sourceWidth, sourceHeight, x, y, width, height, replacement ? 1 : 0};
      }
    }

    boolean sameContent(ImageDefinition other) {
      return Arrays.deepEquals(layouts, other.layouts) && Arrays.equals(hashes, other.hashes);
    }
  }

  private static String selectorText(JSONObject selector, String field) throws Exception {
    String value = selector.getString(field);
    if (value.isEmpty() || value.length() > 512) throw new IllegalArgumentException("图片选择器无效");
    for (int i = 0; i < value.length(); i++) {
      if (Character.isISOControl(value.charAt(i))) throw new IllegalArgumentException("图片选择器含控制字符");
    }
    return value;
  }

  int size() { return selectors.length; }
  boolean isApplicable() { return applicable; }

  void configureNative() {
    GtpEngineNative.configureIl2CppImageOverlays(selectors, layouts, pngs);
  }

  private static UnityImageRulePack notApplicable(TargetInstallationInfo installation, String reason) {
    Log.i(GtpTranslationRuntime.TAG, "event=UNITY_IMAGE_RULES_NOT_APPLICABLE user=" + installation.userId
        + " package=" + installation.packageName + " installedVersionCode=" + installation.versionCode
        + " reason=" + reason + " action=keep-original");
    return EMPTY;
  }


  private static int integer(Object value, int minimum, int maximum) {
    if (!(value instanceof Number)) throw new IllegalArgumentException("图片清单需要整数");
    Number number = (Number) value;
    long result = number.longValue();
    if (result < minimum || result > maximum || number.doubleValue() != result) {
      throw new IllegalArgumentException("图片清单整数超出范围");
    }
    return (int) result;
  }

  private static int be32(byte[] value, int offset) {
    return (value[offset] & 255) << 24 | (value[offset + 1] & 255) << 16
        | (value[offset + 2] & 255) << 8 | value[offset + 3] & 255;
  }

}
