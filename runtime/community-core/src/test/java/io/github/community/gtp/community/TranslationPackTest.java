package io.github.community.gtp.community;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TranslationPackTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
  private static String sha(byte[] value) throws Exception { return CommunityProtocol.sha256(value); }
  private static JSONObject rules(String id) throws Exception {
    return new JSONObject().put("schemaVersion", 1).put("id", id).put("displayName", "Fixture " + id)
        .put("revision", 1).put("license", "CC0-1.0").put("matchSemantics", "utf16-exact")
        .put("target", new JSONObject().put("packageName", "example.Game"))
        .put("languages", new JSONObject().put("source", "en-US").put("target", "zh-CN"))
        .put("rules", new JSONArray().put(new JSONObject().put("id", id + "-line").put("source", "Source " + id).put("target", "Target " + id)));
  }

  private final class Fixture {
    final JSONObject manifest;
    final Map<String, byte[]> members = new LinkedHashMap<>();
    Fixture() throws Exception {
      manifest = new JSONObject().put("schema", "gtp.translation-pack/v1").put("schemaVersion", 1)
          .put("id", "fixture.translation").put("version", "1").put("displayName", "Fixture translation")
          .put("license", "CC0-1.0").put("authors", new JSONArray().put("Fixture author"))
          .put("target", new JSONObject().put("packageName", "example.Game").put("engine", "unity-il2cpp-tmp")
              .put("signatureSha256", new JSONArray().put(sha(bytes("fixture signer")))))
          .put("languages", new JSONObject().put("source", "en-US").put("target", "zh-CN"))
          .put("rules", new JSONArray().put("rules/b.json").put("rules/a.json"));
      members.put("rules/a.json", bytes(rules("a").toString()));
      members.put("rules/b.json", bytes(rules("b").toString()));
      members.put("NOTICE", bytes("Fixture data under CC0-1.0.\n"));
      refresh();
    }
    void refresh() throws Exception {
      JSONObject files = new JSONObject();
      for (Map.Entry<String, byte[]> member : members.entrySet()) files.put(member.getKey(), sha(member.getValue()));
      manifest.put("files", files);
    }
    byte[] zipBytes() throws Exception {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
        // pack.json不必是ZIP的首成员。
        for (Map.Entry<String, byte[]> member : members.entrySet()) add(zip, member.getKey(), member.getValue());
        add(zip, "pack.json", TranslationPackTest.bytes(manifest.toString()));
      }
      return bytes.toByteArray();
    }
    TranslationPack extract() throws Exception { return TranslationPackTest.this.extract(zipBytes()); }
    void images() throws Exception {
      byte[] png = png(); members.put("images/pixel.png", png);
      JSONObject region = new JSONObject().put("asset", "pixel.png").put("sha256", sha(png))
          .put("box", new JSONArray().put(0).put(0).put(1).put(1));
      JSONObject unity = new JSONObject().put("schema", "gtp.unity-image-overlays/v3").put("packageName", "example.Game")
          .put("versionCode", 7).put("sourceApkSha256", sha(bytes("fixture apk")))
          .put("images", new JSONArray().put(new JSONObject().put("id", "fixture-image")
              .put("selector", new JSONObject().put("kind", "sprite").put("name", "FixtureSprite").put("texture", "FixtureTexture"))
              .put("mode", "replace").put("sourceWidth", 1).put("sourceHeight", 1).put("regions", new JSONArray().put(region))));
      JSONObject web = new JSONObject().put("schema", "gtp.web-image-assets/v1").put("versionCode", 7)
          .put("sourceApkSha256", sha(bytes("fixture apk"))).put("images", new JSONArray().put(new JSONObject()
              .put("imgUrl", "https://images.example/pixel.png").put("width", 1).put("height", 1)
              .put("sourceSha256", sha(bytes("original artwork"))).put("asset", "pixel.png")
              .put("sha256", sha(png)).put("byteLength", png.length)));
      members.put("images/unity.json", bytes(unity.toString())); members.put("images/web.json", bytes(web.toString()));
      manifest.put("unityImages", "images/unity.json").put("webImages", "images/web.json")
          .put("web", new JSONObject().put("origins", new JSONArray().put(new JSONObject()
              .put("origin", "https://web.example").put("pathPrefix", "/view/"))))
          .put("modules", new JSONArray().put(new JSONObject().put("package", "example.Module").put("provides", new JSONArray().put("tables"))));
      refresh();
    }
  }

  private static void add(ZipOutputStream zip, String name, byte[] value) throws Exception {
    ZipEntry entry = new ZipEntry(name); entry.setTime(0); zip.putNextEntry(entry); zip.write(value); zip.closeEntry();
  }
  private File zipFile(byte[] bytes) throws Exception {
    File file = temporary.newFile(); Files.write(file.toPath(), bytes); return file;
  }
  private TranslationPack extract(byte[] bytes) throws Exception {
    return TranslationPack.extract(zipFile(bytes), temporary.newFolder(), sha(bytes));
  }
  private void reject(Fixture fixture) { assertThrows(Exception.class, fixture::extract); }

  @Test public void missingUnselectedZipDoesNotHideHealthyGameOrPreventRemoval() throws Exception {
    damagedUnselectedPackKeepsCatalogUsable(true);
  }

  @Test public void missingUnselectedMemberDoesNotHideHealthyGameOrPreventRemoval() throws Exception {
    damagedUnselectedPackKeepsCatalogUsable(false);
  }

  private void damagedUnselectedPackKeepsCatalogUsable(boolean missingZip) throws Exception {
    File root = temporary.newFolder();
    Fixture healthy = new Fixture(), damaged = new Fixture();
    damaged.manifest.put("id", "fixture.damaged").put("displayName", "Damaged fixture");
    byte[] healthyZip = healthy.zipBytes(), damagedZip = damaged.zipBytes();
    String healthySha = sha(healthyZip), damagedSha = sha(damagedZip);
    TranslationPack healthyPack = TranslationPack.extract(zipFile(healthyZip), root, healthySha);
    TranslationPack damagedPack = TranslationPack.extract(zipFile(damagedZip), root, damagedSha);
    JSONObject healthyPin = installedPin(healthy, healthySha), damagedPin = installedPin(damaged, damagedSha);
    JSONObject state = CommunityProtocol.emptyState();
    // 坏包故意排在首位，确保失败不会让后续健康包或游戏配置消失。
    state.getJSONArray("installed").put(damagedPin).put(healthyPin);
    state.put("restoredPins", new JSONArray().put(new JSONObject(damagedPin.toString())));
    JSONObject game = new JSONObject().put("userId", 0).put("packageName", "example.Game")
        .put("packKeys", new JSONArray().put(healthyPin.getString("key")));
    state.getJSONArray("assignments").put(game);
    if (missingZip) {
      Files.delete(new File(root, damagedSha + ".zip").toPath());
    } else {
      assertTrue(damagedPack.directory().setWritable(true, true));
      Files.delete(new File(damagedPack.directory(), "NOTICE").toPath());
    }

    JSONArray pins = state.getJSONArray("installed");
    for (int i = 0; i < pins.length(); i++) CommunityProtocol.refreshPackSnapshot(pins.getJSONObject(i), root);
    assertEquals(2, pins.length());
    assertFalse(damagedPin.getString("validationError").isEmpty());
    assertEquals("Damaged fixture", damagedPin.getString("name"));
    assertTrue(damagedPin.getBoolean("installed"));
    assertEquals("example.Game", damagedPin.getJSONObject("targetConstraints").getString("packageName"));
    assertFalse(healthyPin.has("validationError"));
    assertSame(game, state.getJSONArray("assignments").getJSONObject(0));
    assertEquals(2, TranslationPack.open(healthyPack.directory(), healthySha).ruleFiles().size());
    // 展示错误不改变 guest 的严格读取边界。
    assertThrows(Exception.class, () -> TranslationPack.open(damagedPack.directory(), damagedSha));

    CommunityProtocol.removeArtifactPin(state, damagedPin.getString("key"));
    assertEquals(1, state.getJSONArray("installed").length());
    assertSame(healthyPin, state.getJSONArray("installed").getJSONObject(0));
    assertEquals(0, state.getJSONArray("restoredPins").length());
    assertSame(game, state.getJSONArray("assignments").getJSONObject(0));
    assertThrows(IllegalStateException.class,
        () -> CommunityProtocol.removeArtifactPin(state, healthyPin.getString("key")));
    assertEquals(1, state.getJSONArray("installed").length());
  }

  @Test public void snapshotValidationErrorClearsOnlyAfterSuccessfulReverification() throws Exception {
    Fixture fixture = new Fixture(); byte[] archive = fixture.zipBytes(); String sha = sha(archive);
    File root = temporary.newFolder(); TranslationPack.extract(zipFile(archive), root, sha);
    JSONObject pin = installedPin(fixture, sha); File savedZip = new File(root, sha + ".zip");
    Files.delete(savedZip.toPath());
    CommunityProtocol.refreshPackSnapshot(pin, root);
    assertTrue(pin.has("validationError"));
    Files.write(savedZip.toPath(), archive);
    CommunityProtocol.refreshPackSnapshot(pin, root);
    assertFalse(pin.has("validationError"));
  }

  private static JSONObject installedPin(Fixture fixture, String sha) throws Exception {
    JSONObject manifest = fixture.manifest;
    JSONObject pin = new JSONObject().put("key", CommunityProtocol.key("fixture", "translation-pack",
        manifest.getString("id"), manifest.getString("version"), sha))
        .put("type", "translation-pack").put("id", manifest.getString("id"))
        .put("name", manifest.getString("displayName")).put("version", manifest.getString("version"))
        .put("sourceId", "fixture").put("sourceName", "Fixture source").put("sha256", sha).put("installed", true);
    CommunityProtocol.packMetadata(pin, manifest);
    return pin;
  }

  @Test public void extractsInRuleOrderAndReopensWithAuthenticatedManifest() throws Exception {
    Fixture fixture = new Fixture(); fixture.images(); byte[] archive = fixture.zipBytes(); String sha = sha(archive);
    File root = temporary.newFolder(); File input = zipFile(archive);
    TranslationPack pack = TranslationPack.extract(input, root, sha);
    assertEquals(new File(root, sha).getCanonicalFile(), pack.directory());
    assertTrue(new File(root, sha + ".zip").isFile());
    assertEquals("fixture.translation", pack.manifest().getString("id"));
    List<JSONObject> rules = pack.ruleFiles();
    assertEquals(2, rules.size()); assertEquals("b", rules.get(0).getString("id")); assertEquals("a", rules.get(1).getString("id"));
    assertArrayEquals(fixture.members.get("images/pixel.png"), pack.readFile("images/pixel.png"));
    assertEquals("gtp.web-image-assets/v1", pack.readJson("images/web.json").getString("schema"));
    pack.manifest().getJSONObject("files").put("NOTICE", sha(new byte[0]));
    assertArrayEquals(fixture.members.get("NOTICE"), pack.readFile("NOTICE"));
    assertEquals(2, TranslationPack.open(pack.directory(), sha).ruleFiles().size());
    assertEquals(pack.directory(), TranslationPack.extract(input, root, sha).directory());
    if (Files.getFileStore(root.toPath()).supportsFileAttributeView("posix")) {
      assertFalse(Files.getPosixFilePermissions(new File(pack.directory(), "pack.json").toPath()).contains(PosixFilePermission.OWNER_WRITE));
      assertFalse(Files.getPosixFilePermissions(pack.directory().toPath()).contains(PosixFilePermission.OWNER_WRITE));
    }
  }

  @Test public void gameConstraintsRemainOptionalAndUnsupportedEnginesAreRejected() throws Exception {
    Fixture fixture = new Fixture();
    fixture.manifest.getJSONObject("target").put("versionCode", 7).put("versionName", "future").put("buildId", "fixture-build");
    assertEquals(7, fixture.extract().manifest().getJSONObject("target").getInt("versionCode"));
    fixture.manifest.getJSONObject("target").put("versionCode", 0); reject(fixture);
    fixture.manifest.getJSONObject("target").remove("versionCode");
    fixture.manifest.getJSONObject("target").put("engine", "unsupported-engine"); reject(fixture);
  }

  @Test public void rejectsEveryUnsafeMemberPath() throws Exception {
    for (String path : new String[]{"../escape.json", "/absolute.json", "C:/drive.json", "dir\\file.json", "a/../escape.json", "a/./file.json", "a//file.json", "dir/", "control\u0001.json"}) {
      Fixture fixture = new Fixture(); fixture.members.put(path, bytes("{}")); fixture.refresh(); reject(fixture);
    }
    TranslationPack pack = new Fixture().extract();
    for (String path : new String[]{"../pack.json", "/pack.json", "rules\\a.json", "missing.json"})
      assertThrows(Exception.class, () -> pack.readFile(path));
  }

  @Test public void rejectsDuplicateMissingUnlistedAndWrongDigestMembers() throws Exception {
    Fixture fixture = new Fixture(); byte[] duplicate = fixture.zipBytes();
    replaceAscii(duplicate, "rules/b.json", "rules/a.json");
    assertThrows(Exception.class, () -> extract(duplicate));
    fixture = new Fixture(); fixture.members.remove("NOTICE"); reject(fixture);
    fixture = new Fixture(); fixture.members.put("unlisted.json", bytes("{}")); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONObject("files").put("NOTICE", sha(bytes("different"))); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONObject("files").put("missing.json", sha(bytes("{}"))); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONObject("files").put("pack.json", sha(bytes("{}"))); reject(fixture);
  }

  @Test public void rejectsWrongZipDigestWithoutPublishingAnything() throws Exception {
    Fixture fixture = new Fixture(); byte[] archive = fixture.zipBytes(); File root = temporary.newFolder();
    assertThrows(Exception.class, () -> TranslationPack.extract(zipFile(archive), root, sha(bytes("other"))));
    assertEquals(0, root.list().length);
    assertThrows(Exception.class, () -> TranslationPack.extract(zipFile(archive), root, "not-a-digest"));
    assertEquals(0, root.list().length);
  }

  @Test public void rejectsCodeExtensionsExecutableModesAndSymlinks() throws Exception {
    for (String name : new String[]{"classes.dex", "plugin.so", "plugin.apk", "plugin.jar", "script.js", "script.py", "script.sh", "payload.bin"}) {
      Fixture fixture = new Fixture(); fixture.members.put(name, bytes("payload")); fixture.refresh(); reject(fixture);
    }
    for (int mode : new int[]{0100755, 0120644, 0040755, 0020600}) {
      byte[] archive = new Fixture().zipBytes(); int central = central(archive, "rules/a.json");
      put32(archive, central + 38, ((long) mode) << 16);
      assertThrows(Exception.class, () -> extract(archive));
    }
    Fixture fixture = new Fixture(); fixture.members.put("NOTICE", bytes("#!/bin/sh\necho fixture")); fixture.refresh(); reject(fixture);
    fixture = new Fixture(); fixture.members.put("LICENSE", new byte[]{0x7f, 'E', 'L', 'F', 0}); fixture.refresh(); reject(fixture);
    fixture = new Fixture(); fixture.members.put("images/fake.png", bytes("not a PNG")); fixture.refresh(); reject(fixture);
  }

  @Test public void rejectsEncryptedUnsupportedAndCorruptZipEntries() throws Exception {
    for (int flag : new int[]{1, 64, 8192}) {
      byte[] archive = new Fixture().zipBytes(); int central = central(archive, "rules/a.json");
      archive[central + 8] |= flag & 255; archive[central + 9] |= (flag >>> 8) & 255;
      assertThrows(Exception.class, () -> extract(archive));
    }
    byte[] archive = new Fixture().zipBytes(); int central = central(archive, "rules/a.json"); archive[central + 10] = 99;
    assertThrows(Exception.class, () -> extract(archive));
    byte[] corrupt = new Fixture().zipBytes(); central = central(corrupt, "rules/a.json"); put32(corrupt, central + 16, 0);
    assertThrows(Exception.class, () -> extract(corrupt));
  }

  @Test public void rejectsSizeBudgetsBeforeDecompression() throws Exception {
    for (String member : new String[]{"rules/a.json", "images/pixel.png"}) {
      Fixture fixture = new Fixture(); fixture.images(); byte[] archive = fixture.zipBytes();
      put32(archive, central(archive, member) + 24, member.endsWith(".png") ? TranslationPack.MAX_PNG_BYTES + 1L : CommunityProtocol.MAX_JSON_BYTES + 1L);
      assertThrows(Exception.class, () -> extract(archive));
    }
    Fixture fixture = new Fixture();
    for (int i = 0; i < 17; i++) fixture.members.put("extra/" + i + ".json", bytes("{}"));
    fixture.refresh(); byte[] archive = fixture.zipBytes();
    for (int i = 0; i < 17; i++) put32(archive, central(archive, "extra/" + i + ".json") + 24, CommunityProtocol.MAX_JSON_BYTES);
    assertThrows(Exception.class, () -> extract(archive));
    File oversized = temporary.newFile();
    try (RandomAccessFile file = new RandomAccessFile(oversized, "rw")) { file.setLength(TranslationPack.MAX_PACK_BYTES + 1); }
    assertThrows(Exception.class, () -> TranslationPack.extract(oversized, temporary.newFolder(), sha(bytes("unused"))));
  }

  @Test public void actualInflatedBytesCannotBypassAdvertisedEntryLength() throws Exception {
    Fixture fixture = new Fixture(); fixture.members.put("extra.json", new byte[CommunityProtocol.MAX_JSON_BYTES + 1]); fixture.refresh();
    byte[] archive = fixture.zipBytes(); put32(archive, central(archive, "extra.json") + 24, 1);
    assertThrows(Exception.class, () -> extract(archive));
    assertThrows(Exception.class, () -> CommunityProtocol.json(new byte[CommunityProtocol.MAX_JSON_BYTES + 1]));
  }

  @Test public void reopeningRejectsModifiedMembersAndModifiedManifestHashes() throws Exception {
    Fixture fixture = new Fixture(); byte[] archive = fixture.zipBytes(); TranslationPack pack = extract(archive); String sha = sha(archive);
    JSONObject changed = rules("a"); changed.getJSONArray("rules").getJSONObject(0).put("target", "Changed target");
    byte[] changedBytes = bytes(changed.toString());
    rewrite(new File(pack.directory(), "rules/a.json"), changedBytes);
    assertThrows(Exception.class, () -> pack.readFile("rules/a.json"));
    assertThrows(Exception.class, () -> pack.ruleFiles());
    JSONObject forged = pack.manifest(); forged.getJSONObject("files").put("rules/a.json", sha(changedBytes));
    rewrite(new File(pack.directory(), "pack.json"), bytes(forged.toString()));
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
  }

  @Test public void reopeningRequiresOriginalZipAndRejectsExtraOrMissingFiles() throws Exception {
    byte[] archive = new Fixture().zipBytes(); TranslationPack pack = extract(archive); String sha = sha(archive);
    File original = new File(pack.directory().getParentFile(), sha + ".zip"); rewrite(original, bytes("changed ZIP"));
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
    rewrite(original, archive);
    pack.directory().setWritable(true, true);
    Files.write(new File(pack.directory(), "extra.json").toPath(), bytes("{}"));
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
    assertTrue(new File(pack.directory(), "extra.json").delete());
    assertTrue(new File(pack.directory(), "NOTICE").delete());
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
  }

  @Test public void rejectsRuleTargetLanguagesAndHiddenInvalidSectionsAtInstallation() throws Exception {
    for (String kind : new String[]{"target", "languages", "unknown", "supplemental"}) {
      Fixture fixture = new Fixture(); JSONObject rules = rules("a");
      if (kind.equals("target")) rules.getJSONObject("target").put("packageName", "example.Other");
      if (kind.equals("languages")) rules.getJSONObject("languages").put("target", "fr-FR");
      if (kind.equals("unknown")) rules.put("executable", new JSONObject());
      if (kind.equals("supplemental")) rules.put("terms", new JSONArray().put(new JSONObject().put("source", "a").put("target", "b").put("tier", 0)));
      fixture.members.put("rules/a.json", bytes(rules.toString())); fixture.refresh(); reject(fixture);
    }
  }

  @Test public void directoryRevalidationRejectsLinksAndUnlistedDirectories() throws Exception {
    org.junit.Assume.assumeFalse(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"));
    byte[] archive = new Fixture().zipBytes(); TranslationPack pack = extract(archive); String sha = sha(archive);
    File original = new File(pack.directory(), "rules/a.json");
    File outside = temporary.newFile(); Files.write(outside.toPath(), Files.readAllBytes(original.toPath()));
    assertTrue(original.getParentFile().setWritable(true, true));
    assertTrue(original.delete());
    Files.createSymbolicLink(original.toPath(), outside.toPath());
    assertThrows(Exception.class, () -> pack.readFile("rules/a.json"));
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
    Files.delete(original.toPath()); Files.copy(outside.toPath(), original.toPath());
    assertTrue(pack.directory().setWritable(true, true));
    assertTrue(new File(pack.directory(), "unlisted").mkdir());
    assertThrows(Exception.class, () -> TranslationPack.open(pack.directory(), sha));
  }

  @Test public void rejectsDifferentLocalNamesAndUnlistedZipPreambles() throws Exception {
    byte[] mismatched = new Fixture().zipBytes();
    mismatched[30] = '.';
    assertThrows(Exception.class, () -> extract(mismatched));
    byte[] archive = new Fixture().zipBytes(), prefixed = new byte[archive.length + 4];
    prefixed[0] = 'M'; prefixed[1] = 'Z';
    System.arraycopy(archive, 0, prefixed, 4, archive.length);
    assertThrows(Exception.class, () -> extract(prefixed));
  }

  @Test public void optionalPackMetadataRequiresStringsButAllowsEmptyDescriptionAndHomepage() throws Exception {
    for (String field : new String[]{"description", "homepage"}) {
      for (Object value : new Object[]{false, 42, JSONObject.NULL, new JSONObject(), new JSONArray()}) {
        Fixture fixture = new Fixture(); fixture.manifest.put(field, value); reject(fixture);
      }
    }
    for (String field : new String[]{"versionName", "buildId"}) {
      for (Object value : new Object[]{false, 42, JSONObject.NULL}) {
        Fixture fixture = new Fixture(); fixture.manifest.getJSONObject("target").put(field, value); reject(fixture);
      }
    }
    Fixture fixture = new Fixture(); fixture.manifest.put("description", "").put("homepage", "");
    assertEquals("", fixture.extract().manifest().getString("description"));
  }

  @Test public void nonStreamingZip64RequiresItsActualLocalSizes() throws Exception {
    Fixture fixture = new Fixture();
    Map<String, byte[]> members = new LinkedHashMap<>(fixture.members);
    members.put("pack.json", bytes(fixture.manifest.toString()));
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(output)) {
      for (Map.Entry<String, byte[]> member : members.entrySet()) {
        byte[] data = member.getValue(); CRC32 crc = new CRC32(); crc.update(data);
        ZipEntry entry = new ZipEntry(member.getKey()); entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length); entry.setCompressedSize(data.length); entry.setCrc(crc.getValue());
        zip.putNextEntry(entry); zip.write(data); zip.closeEntry();
      }
    }
    byte[] archive = forceZip64FirstMember(output.toByteArray());
    assertEquals("fixture.translation", extract(archive).manifest().getString("id"));
    int extra = 30 + little16(archive, 26) + little16(archive, 28) - 20;
    byte[] wrongExpanded = archive.clone();
    put32(wrongExpanded, extra + 4, little32(wrongExpanded, extra + 4) + 1);
    assertThrows(Exception.class, () -> extract(wrongExpanded));
    byte[] wrongCompressed = archive.clone();
    put32(wrongCompressed, extra + 12, little32(wrongCompressed, extra + 12) + 1);
    assertThrows(Exception.class, () -> extract(wrongCompressed));
    byte[] missing = archive.clone(); missing[extra] = 2;
    assertThrows(Exception.class, () -> extract(missing));
  }

  private static byte[] forceZip64FirstMember(byte[] original) {
    int insertion = 30 + little16(original, 26) + little16(original, 28);
    byte[] archive = new byte[original.length + 20];
    System.arraycopy(original, 0, archive, 0, insertion);
    System.arraycopy(original, insertion, archive, insertion + 20, original.length - insertion);
    archive[4] = 45; archive[5] = 0;
    put32(archive, 18, 0xffffffffL); put32(archive, 22, 0xffffffffL);
    int extraLength = little16(original, 28) + 20;
    archive[28] = (byte) extraLength; archive[29] = (byte) (extraLength >>> 8);
    archive[insertion] = 1; archive[insertion + 2] = 16;
    put32(archive, insertion + 4, little32(original, 22));
    put32(archive, insertion + 12, little32(original, 18));
    int directory = (int) little32(original, original.length - 6) + 20;
    put32(archive, archive.length - 6, directory);
    for (int position = directory; position < archive.length - 22;) {
      long local = little32(archive, position + 42);
      if (local == 0) { archive[position + 6] = 45; archive[position + 7] = 0; }
      else put32(archive, position + 42, local + 20);
      position += 46 + little16(archive, position + 28) + little16(archive, position + 30) + little16(archive, position + 32);
    }
    return archive;
  }

  private static int little16(byte[] bytes, int offset) {
    return (bytes[offset] & 255) | (bytes[offset + 1] & 255) << 8;
  }

  private static long little32(byte[] bytes, int offset) {
    return little16(bytes, offset) | (long) little16(bytes, offset + 2) << 16;
  }

  @Test public void validatesPackMetadataAndOriginRestrictions() throws Exception {
    for (String origin : new String[]{"http://web.example", "https://*.example", "https://user@web.example", "https://web.example/", "https://web.example?q=1", "https://web.example#fragment"}) {
      Fixture fixture = new Fixture(); fixture.images();
      fixture.manifest.getJSONObject("web").getJSONArray("origins").getJSONObject(0).put("origin", origin); reject(fixture);
    }
    for (String path : new String[]{"relative", "//host/path", "/../path", "/%2e%2e/path", "/path?x=1", "/%5cpath", "/path*", "/%20path"}) {
      Fixture fixture = new Fixture(); fixture.images();
      fixture.manifest.getJSONObject("web").getJSONArray("origins").getJSONObject(0).put("pathPrefix", path); reject(fixture);
    }
    Fixture fixture = new Fixture(); fixture.manifest.put("authors", new JSONArray()); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONObject("target").put("signatureSha256", new JSONArray()); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONObject("target").getJSONArray("signatureSha256").put(0, "bad"); reject(fixture);
    fixture = new Fixture(); fixture.manifest.put("script", "untrusted"); reject(fixture);
    fixture = new Fixture(); fixture.manifest.getJSONArray("rules").put("rules/a.json"); reject(fixture);
    fixture = new Fixture(); fixture.manifest.put("unityImages", "missing.json"); reject(fixture);
  }

  @Test public void imageManifestsVerifyRelativePathsDimensionsDigestsAndApplicability() throws Exception {
    for (String failure : new String[]{"digest", "dimension", "path", "box", "version", "package", "selector", "mode"}) {
      Fixture fixture = new Fixture(); fixture.images(); JSONObject manifest = CommunityProtocol.json(fixture.members.get("images/unity.json"));
      JSONObject image = manifest.getJSONArray("images").getJSONObject(0), region = image.getJSONArray("regions").getJSONObject(0);
      if (failure.equals("digest")) region.put("sha256", sha(new byte[0]));
      if (failure.equals("dimension")) { image.put("sourceWidth", 2); region.getJSONArray("box").put(2, 2); }
      if (failure.equals("path")) region.put("asset", "../images/pixel.png");
      if (failure.equals("box")) region.getJSONArray("box").put(0, 1);
      if (failure.equals("version")) manifest.put("versionCode", 0);
      if (failure.equals("package")) manifest.put("packageName", "example.Other");
      if (failure.equals("selector")) image.getJSONObject("selector").put("kind", "code");
      if (failure.equals("mode")) image.put("mode", "unknown");
      fixture.members.put("images/unity.json", bytes(manifest.toString())); fixture.refresh(); reject(fixture);
    }
    Fixture fixture = new Fixture(); fixture.images(); JSONObject web = CommunityProtocol.json(fixture.members.get("images/web.json"));
    web.getJSONArray("images").getJSONObject(0).put("byteLength", 1);
    fixture.members.put("images/web.json", bytes(web.toString())); fixture.refresh(); reject(fixture);
    fixture = new Fixture(); fixture.images(); fixture.manifest.remove("web"); reject(fixture);
    fixture = new Fixture(); fixture.images(); byte[] malformed = fixture.members.get("images/pixel.png").clone(); malformed[20] ^= 1;
    fixture.members.put("images/pixel.png", malformed); fixture.refresh(); reject(fixture);
  }

  @Test public void validatesDeclarativeEngineHooksAndRejectsInvalidSpecs() throws Exception {
    Fixture valid = new Fixture();
    JSONObject byteArray = new JSONObject().put("assembly", "mscorlib.dll").put("namespace", "System")
        .put("class", "Byte").put("array", true);
    JSONObject imageArray = new JSONObject().put("assembly", "UnityEngine.UI.dll").put("namespace", "UnityEngine.UI")
        .put("class", "Image").put("array", true);
    JSONObject singleImage = new JSONObject().put("assembly", "UnityEngine.UI.dll").put("namespace", "UnityEngine.UI")
        .put("class", "Image").put("array", false);
    JSONObject spriteType = new JSONObject().put("assembly", "UnityEngine.CoreModule.dll").put("namespace", "UnityEngine")
        .put("class", "Sprite");
    JSONObject hooks = new JSONObject()
        .put("tableHooks", new JSONArray().put(new JSONObject()
            .put("id", "fixture-table")
            .put("assembly", "Example.Data.dll").put("namespace", "Example.Data").put("class", "TableLoader")
            .put("method", "Decode").put("static", true).put("returnType", "System.String")
            .put("paramTypes", new JSONArray().put(byteArray).put("System.Int64"))))
        .put("imageOwners", new JSONArray()
            .put(new JSONObject()
                .put("id", "fixture-owner-array")
                .put("assembly", "Assembly-CSharp.dll").put("namespace", "Example.Ui").put("class", "BannerHolder")
                .put("addressSource", new JSONObject().put("kind", "method").put("name", "get_Address").put("returnType", "System.String"))
                .put("imagesSource", new JSONObject().put("kind", "field").put("name", "slots").put("type", imageArray))
                .put("loadMethods", new JSONArray().put(new JSONObject()
                    .put("name", "Apply").put("returnType", "System.Void").put("paramTypes", new JSONArray().put(spriteType))))
                .put("unloadMethods", new JSONArray().put(new JSONObject()
                    .put("name", "Clear").put("returnType", "System.Void").put("paramTypes", new JSONArray()))))
            .put(new JSONObject()
                .put("id", "fixture-owner-single")
                .put("assembly", "Assembly-CSharp.dll").put("namespace", "").put("class", "SingleHolder")
                .put("addressSource", new JSONObject().put("kind", "field").put("name", "path").put("type", "System.String"))
                .put("imagesSource", new JSONObject().put("kind", "method").put("name", "GetImage").put("returnType", singleImage))
                .put("loadMethods", new JSONArray().put(new JSONObject()
                    .put("name", "Bind").put("returnType", "System.Boolean").put("paramTypes", new JSONArray().put("System.UInt64"))))))
        .put("textComposers", new JSONArray()
            .put(new JSONObject().put("id", "rank-marker").put("kind", "markerDigitsSuffix").put("marker", "<gap>Rk."))
            .put(templateComposer())
            .put(new JSONObject().put("id", "bullet-list").put("kind", "multilineLinePrefix").put("prefixes", new JSONArray().put("* ").put("TAG "))));
    valid.manifest.put("engineHooks", hooks);
    TranslationPack extracted = valid.extract();
    assertEquals(1, extracted.manifest().getJSONObject("engineHooks").getJSONArray("tableHooks").length());
    JSONObject pin = installedPin(valid, sha(valid.zipBytes()));
    assertEquals(3, pin.getJSONObject("engineHooks").getJSONArray("textComposers").length());

    // Reject float/double built-in TypeRef.
    for (String badType : new String[]{"System.Single", "System.Double", "System.Void", "System.Int32&", "Box`1"}) {
      Fixture f = new Fixture();
      JSONObject copy = new JSONObject(hooks.toString());
      copy.getJSONArray("tableHooks").getJSONObject(0).getJSONArray("paramTypes").put(badType);
      f.manifest.put("engineHooks", copy);
      reject(f);
    }
    // Reject non-String returnType on tableHook.
    Fixture badRet = new Fixture();
    JSONObject copyRet = new JSONObject(hooks.toString());
    copyRet.getJSONArray("tableHooks").getJSONObject(0).put("returnType", "System.Void");
    badRet.manifest.put("engineHooks", copyRet);
    reject(badRet);

    // Reject instance tableHook with 6 params (max is 5).
    Fixture badArity = new Fixture();
    JSONObject copyArity = new JSONObject(hooks.toString());
    copyArity.getJSONArray("tableHooks").getJSONObject(0).put("static", false)
        .put("paramTypes", new JSONArray().put("System.Int32").put("System.Int32").put("System.Int32")
            .put("System.Int32").put("System.Int32").put("System.Int32"));
    badArity.manifest.put("engineHooks", copyArity);
    reject(badArity);

    // Reject non-Image imagesSource type.
    Fixture badImages = new Fixture();
    JSONObject copyImages = new JSONObject(hooks.toString());
    copyImages.getJSONArray("imageOwners").getJSONObject(0).getJSONObject("imagesSource")
        .put("type", spriteType);
    badImages.manifest.put("engineHooks", copyImages);
    reject(badImages);

    // Reject >16 total owner methods.
    Fixture tooManyMethods = new Fixture();
    JSONObject copyMethods = new JSONObject(hooks.toString());
    JSONArray loads = copyMethods.getJSONArray("imageOwners").getJSONObject(0).getJSONArray("loadMethods");
    JSONArray unloads = copyMethods.getJSONArray("imageOwners").getJSONObject(0).getJSONArray("unloadMethods");
    for (int i = 0; i < 7; i++) loads.put(new JSONObject().put("name", "L" + i).put("returnType", "System.Void").put("paramTypes", new JSONArray()));
    for (int i = 0; i < 7; i++) unloads.put(new JSONObject().put("name", "U" + i).put("returnType", "System.Void").put("paramTypes", new JSONArray()));
    tooManyMethods.manifest.put("engineHooks", copyMethods);
    reject(tooManyMethods);

    // Reject malformed multiline prefixes and undeclared template captures.
    Fixture badLine = new Fixture();
    JSONObject copyLine = new JSONObject(hooks.toString());
    copyLine.getJSONArray("textComposers").getJSONObject(2).getJSONArray("prefixes").put("bad\nline");
    badLine.manifest.put("engineHooks", copyLine);
    reject(badLine);

    Fixture badCapture = new Fixture();
    JSONObject copyCapture = new JSONObject(hooks.toString());
    copyCapture.getJSONArray("textComposers").getJSONObject(1).getJSONArray("output")
        .getJSONObject(0).put("capture", "missing");
    badCapture.manifest.put("engineHooks", copyCapture);
    reject(badCapture);
  }

  private static JSONObject templateComposer() throws Exception {
    return new JSONObject().put("id", "cargo").put("kind", "segmentedTemplate")
        .put("maxInputUnits", 48).put("maxOutputUnits", 80)
        .put("input", new JSONArray().put(new JSONObject().put("literal", "Cargo["))
            .put(new JSONObject().put("capture", "item").put("charset", "utf16").put("minUnits", 1).put("maxUnits", 12))
            .put(new JSONObject().put("literal", "]="))
            .put(new JSONObject().put("capture", "mass").put("charset", "asciiDigits").put("minUnits", 1).put("maxUnits", 4))
            .put(new JSONObject().put("literal", "kg")))
        .put("output", new JSONArray().put(new JSONObject().put("capture", "mass"))
            .put(new JSONObject().put("literal", " kilograms of "))
            .put(new JSONObject().put("lookup", new JSONArray().put(new JSONObject().put("literal", "item:"))
                .put(new JSONObject().put("capture", "item")))));
  }

  @Test public void validatesTemplateBoundsReferencesAndUtf16Units() throws Exception {
    JSONObject exact = new JSONObject().put("id", "units").put("kind", "segmentedTemplate")
        .put("maxInputUnits", 2).put("maxOutputUnits", 2)
        .put("input", new JSONArray().put(new JSONObject().put("literal", "\uD83D\uDE80")))
        .put("output", new JSONArray().put(new JSONObject().put("literal", "\uD83C\uDF0D")));
    JSONObject whitespace = new JSONObject().put("id", "space").put("kind", "segmentedTemplate")
        .put("maxInputUnits", 3).put("maxOutputUnits", 3)
        .put("input", new JSONArray().put(new JSONObject().put("literal", " "))
            .put(new JSONObject().put("capture", "pair").put("charset", "utf16").put("minUnits", 2).put("maxUnits", 2)))
        .put("output", new JSONArray().put(new JSONObject().put("capture", "pair"))
            .put(new JSONObject().put("literal", "\n")));
    Fixture whitespacePack = new Fixture();
    whitespacePack.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(whitespace)));
    whitespacePack.extract();
    Fixture accepted = new Fixture();
    accepted.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(exact)));
    accepted.extract();
    exact.put("maxInputUnits", 1);
    Fixture split = new Fixture();
    split.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(exact)));
    reject(split);

    for (int change = 0; change < 13; change++) {
      JSONObject template = templateComposer();
      JSONArray input = template.getJSONArray("input"), output = template.getJSONArray("output");
      switch (change) {
        case 0: input.getJSONObject(1).put("minUnits", 0); break;
        case 1: input.getJSONObject(1).put("maxUnits", 0); break;
        case 2: input.getJSONObject(1).put("minUnits", true); break;
        case 3: input.getJSONObject(1).put("charset", "regex"); break;
        case 4: input.put(2, new JSONObject().put("capture", "other").put("charset", "utf16").put("minUnits", 1).put("maxUnits", 1)); break;
        case 5: input.getJSONObject(4).put("literal", "2kg"); break;
        case 6: input.getJSONObject(3).put("capture", "item"); break;
        case 7: output.getJSONObject(0).put("capture", "missing"); break;
        case 8: output.getJSONObject(2).getJSONArray("lookup").put(new JSONObject().put("capture", "item")); break;
        case 9: template.put("maxInputUnits", 8193); break;
        case 10: template.put("maxOutputUnits", 0); break;
        case 11: input.getJSONObject(1).put("maxUnits", 257); template.put("maxInputUnits", 512); break;
        default: output.getJSONObject(0).put("literal", "conflicting-kind"); break;
      }
      Fixture rejected = new Fixture();
      rejected.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(template)));
      reject(rejected);
    }
  }

  @Test public void requiresExplicitAnchoredTemplateKeyReservation() throws Exception {
    JSONObject template = new JSONObject().put("id", "context-key-isolation").put("kind", "segmentedTemplate")
        .put("maxInputUnits", 46).put("maxOutputUnits", 80)
        .put("input", new JSONArray().put(new JSONObject().put("literal", "Cargo:"))
            .put(new JSONObject().put("capture", "item").put("charset", "utf16").put("minUnits", 1).put("maxUnits", 40)))
        .put("output", new JSONArray().put(new JSONObject().put("lookup",
            new JSONArray().put(new JSONObject().put("capture", "item")))));
    Fixture ordinary = new Fixture();
    ordinary.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(template)));
    ordinary.extract();
    JSONObject lookup = template.getJSONArray("output").getJSONObject(0);
    lookup.put("reserveKey", true);
    Fixture wildcard = new Fixture();
    wildcard.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(template)));
    reject(wildcard);
    lookup.put("lookup", new JSONArray().put(new JSONObject().put("literal", "item:"))
        .put(new JSONObject().put("capture", "item")));
    Fixture anchored = new Fixture();
    anchored.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(template)));
    anchored.extract();
    lookup.put("reserveKey", "true");
    Fixture notBoolean = new Fixture();
    notBoolean.manifest.put("engineHooks", new JSONObject().put("textComposers", new JSONArray().put(template)));
    reject(notBoolean);
  }

  private static void rewrite(File file, byte[] bytes) throws Exception {
    assertTrue(file.setWritable(true, true)); Files.write(file.toPath(), bytes);
  }
  private static int central(byte[] archive, String path) {
    byte[] name = bytes(path);
    for (int i = 0; i <= archive.length - 46 - name.length; i++) {
      if (archive[i] == 'P' && archive[i + 1] == 'K' && archive[i + 2] == 1 && archive[i + 3] == 2
          && Arrays.equals(name, Arrays.copyOfRange(archive, i + 46, i + 46 + name.length))) return i;
    }
    throw new AssertionError("No ZIP entry: " + path);
  }
  private static void put32(byte[] bytes, int offset, long value) {
    for (int i = 0; i < 4; i++) bytes[offset + i] = (byte) (value >>> (i * 8));
  }
  private static void replaceAscii(byte[] bytes, String source, String target) {
    byte[] from = bytes(source), to = bytes(target); assertEquals(from.length, to.length);
    for (int i = 0; i <= bytes.length - from.length; i++) {
      boolean match = true;
      for (int j = 0; j < from.length; j++) if (bytes[i + j] != from[j]) { match = false; break; }
      if (match) { System.arraycopy(to, 0, bytes, i, to.length); i += to.length - 1; }
    }
  }
  private static byte[] png() throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream output = new DataOutputStream(bytes)) {
      output.writeLong(0x89504e470d0a1a0aL);
      ByteArrayOutputStream header = new ByteArrayOutputStream();
      try (DataOutputStream h = new DataOutputStream(header)) { h.writeInt(1); h.writeInt(1); h.write(new byte[]{8, 6, 0, 0, 0}); }
      chunk(output, "IHDR", header.toByteArray());
      ByteArrayOutputStream compressed = new ByteArrayOutputStream();
      try (DeflaterOutputStream pixels = new DeflaterOutputStream(compressed)) { pixels.write(new byte[]{0, 0, 0, 0, (byte) 255}); }
      chunk(output, "IDAT", compressed.toByteArray()); chunk(output, "IEND", new byte[0]);
    }
    return bytes.toByteArray();
  }
  private static void chunk(DataOutputStream output, String name, byte[] data) throws Exception {
    byte[] type = bytes(name); CRC32 crc = new CRC32(); crc.update(type); crc.update(data);
    output.writeInt(data.length); output.write(type); output.write(data); output.writeInt((int) crc.getValue());
  }
}
