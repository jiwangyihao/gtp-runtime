package io.github.community.gtp.runtime;

import static org.junit.Assert.*;

import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.community.TranslationPack;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class StoredTranslationPacksTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }

  private final class Fixture {
    final File root = temporary.newFolder();
    final JSONObject pin;
    final File originalZip;
    final File rulesFile;

    Fixture() throws Exception {
      JSONObject languages = new JSONObject().put("source", "en-US").put("target", "zh-CN");
      JSONObject rules = new JSONObject().put("schemaVersion", 1).put("id", "fixture.rules")
          .put("displayName", "Fixture rules").put("revision", 1).put("license", "CC0-1.0")
          .put("matchSemantics", "utf16-exact").put("target", new JSONObject().put("packageName", "example.Game"))
          .put("languages", languages).put("rules", new JSONArray().put(new JSONObject().put("id", "line")
              .put("source", "Original").put("target", "Translated")));
      byte[] ruleBytes = bytes(rules.toString());
      JSONObject target = new JSONObject().put("packageName", "example.Game").put("engine", "unity-il2cpp-tmp")
          .put("versionCode", 7).put("signatureSha256", new JSONArray().put(CommunityProtocol.sha256(bytes("signer"))));
      JSONObject manifest = new JSONObject().put("schema", "gtp.translation-pack/v1").put("schemaVersion", 1)
          .put("id", "fixture.pack").put("version", "1").put("displayName", "Fixture pack").put("license", "CC0-1.0")
          .put("authors", new JSONArray().put("Fixture author")).put("target", target).put("languages", languages)
          .put("rules", new JSONArray().put("rules.json"))
          .put("files", new JSONObject().put("rules.json", CommunityProtocol.sha256(ruleBytes)));
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      try (ZipOutputStream zip = new ZipOutputStream(data)) {
        zip.putNextEntry(new ZipEntry("pack.json"));
        zip.write(bytes(manifest.toString()));
        zip.closeEntry();
        zip.putNextEntry(new ZipEntry("rules.json"));
        zip.write(ruleBytes);
        zip.closeEntry();
      }
      File input = temporary.newFile();
      byte[] archive = data.toByteArray();
      Files.write(input.toPath(), archive);
      String sha = CommunityProtocol.sha256(archive);
      TranslationPack.extract(input, root, sha);
      JSONObject artifact = new JSONObject().put("type", "translation-pack").put("id", "fixture.pack").put("version", "1")
          .put("name", "Fixture pack").put("license", "CC0-1.0").put("authors", new JSONArray().put("Fixture author"))
          .put("targets", new JSONArray().put(target));
      pin = CommunityProtocol.entry(artifact, "fixture", "Fixture", sha, false);
      CommunityProtocol.packMetadata(pin, manifest);
      originalZip = new File(root, sha + ".zip");
      rulesFile = new File(new File(root, sha), "rules.json");
    }
  }

  @Test public void verifiedPinResolvesOriginalRulesWithoutChangingArchiveBytes() throws Exception {
    Fixture fixture = new Fixture();
    byte[] before = Files.readAllBytes(fixture.originalZip.toPath());
    TranslationPack pack = StoredTranslationPacks.open(fixture.root, fixture.pin);
    assertEquals("Translated", pack.ruleFiles().get(0).getJSONArray("rules").getJSONObject(0).getString("target"));
    assertArrayEquals(before, Files.readAllBytes(fixture.originalZip.toPath()));
  }

  @Test public void registryEntryCannotAuthorizeMissingOrModifiedOriginalZip() throws Exception {
    Fixture missing = new Fixture();
    Files.delete(missing.originalZip.toPath());
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(missing.root, missing.pin));
    Fixture modified = new Fixture();
    assertTrue(modified.originalZip.setWritable(true, true));
    Files.write(modified.originalZip.toPath(), new byte[]{'P', 'K', 0, 0});
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(modified.root, modified.pin));
  }

  @Test public void originalArchiveDoesNotExcuseMissingOrChangedExtractedMembers() throws Exception {
    Fixture missing = new Fixture();
    assertTrue(missing.rulesFile.getParentFile().setWritable(true, true));
    Files.delete(missing.rulesFile.toPath());
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(missing.root, missing.pin));
    Fixture modified = new Fixture();
    assertTrue(modified.rulesFile.setWritable(true, true));
    Files.write(modified.rulesFile.toPath(), bytes("{}"));
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(modified.root, modified.pin));
  }

  @Test public void validArchiveCannotBeRelabeledAsAnotherVersionOrSourcePin() throws Exception {
    Fixture fixture = new Fixture();
    JSONObject wrongVersion = new JSONObject(fixture.pin.toString()).put("version", "2");
    wrongVersion.put("key", CommunityProtocol.key("fixture", "translation-pack", "fixture.pack", "2", wrongVersion.getString("sha256")));
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, wrongVersion));
    JSONObject wrongKey = new JSONObject(fixture.pin.toString()).put("key", "different-source:translation-pack:wrong");
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, wrongKey));
  }

  @Test public void publishedTargetConstraintsMustDescribeTheAuthenticatedManifest() throws Exception {
    Fixture fixture = new Fixture();
    JSONObject wrongPackage = new JSONObject(fixture.pin.toString()).put("targetPackages", new JSONArray().put("example.Other"));
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, wrongPackage));
    JSONObject wrongSigner = new JSONObject(fixture.pin.toString());
    wrongSigner.getJSONObject("targetConstraints").put("signatureSha256", new JSONArray().put(CommunityProtocol.sha256(bytes("other signer"))));
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, wrongSigner));
    JSONObject omittedVersion = new JSONObject(fixture.pin.toString());
    omittedVersion.getJSONObject("targetConstraints").remove("versionCode");
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, omittedVersion));
  }

  @Test public void originalZipSymlinkCannotSubstituteForOwnedPinnedBytes() throws Exception {
    Fixture fixture = new Fixture();
    File moved = temporary.newFile();
    Files.write(moved.toPath(), Files.readAllBytes(fixture.originalZip.toPath()));
    Files.delete(fixture.originalZip.toPath());
    Files.createSymbolicLink(fixture.originalZip.toPath(), moved.toPath());
    assertThrows(Exception.class, () -> StoredTranslationPacks.open(fixture.root, fixture.pin));
  }
}
