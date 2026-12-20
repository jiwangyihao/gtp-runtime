package io.github.community.gtp.community;

import static org.junit.Assert.*;
import io.github.community.gtp.translation.TranslationRule;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class CommunityProtocolTest {
  private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
  private static JSONObject manifest() throws Exception {
    return new JSONObject().put("schema", "gtp.community-artifact/v1").put("schemaVersion", 1)
        .put("id", "same-id").put("type", "translation-pack").put("name", "规则").put("version", "1")
        .put("authors", new JSONArray().put("Fixture author")).put("license", "CC0-1.0")
        .put("targets", new JSONArray().put(new JSONObject().put("packageName", "test.game")
            .put("engine", "unity-il2cpp-tmp").put("signatureSha256", new JSONArray().put(CommunityProtocol.sha256(bytes("fixture signer"))))))
        .put("artifact", new JSONObject().put("url", "../packs/a.zip").put("sha256", CommunityProtocol.sha256(bytes("payload"))));
  }
  private static JSONObject index() throws Exception {
    return new JSONObject().put("schema", "gtp.community-index/v1").put("schemaVersion", 1)
        .put("id", "repo").put("name", "自托管源").put("artifacts", new JSONArray().put(manifest()));
  }
  private static TranslationRule rule(String id, String target, int priority) {
    return new TranslationRule(id, TranslationRule.MatchMode.EXACT, "source", target, priority);
  }

  @Test public void standaloneDataArtifactsAreRejected() throws Exception {
    for (String type : new String[]{"game-profile", "rule-pack", "unknown"}) {
      JSONObject manifest = manifest().put("type", type);
      assertThrows(Exception.class, () -> CommunityProtocol.entry(manifest, "source", "来源",
          CommunityProtocol.sha256(bytes("payload")), false));
    }
  }

  @Test public void rejectsWrongProtocolVersionAndDamagedUtf8() throws Exception {
    JSONObject invalid = index().put("schemaVersion", 2);
    assertThrows(Exception.class, () -> CommunityProtocol.index(bytes(invalid.toString()), "https://repo.test/index.json", "one", "one"));
    assertThrows(Exception.class, () -> CommunityProtocol.json(new byte[]{(byte) 0xc3, 0x28}));
    assertThrows(Exception.class, () -> CommunityProtocol.json(bytes("{broken")));
  }

  @Test public void resolvesRelativeArtifactsAcrossArbitraryHttpsHosts() throws Exception {
    JSONArray result = CommunityProtocol.index(bytes(index().toString()), "https://personal.example/data/index.json", "one", "one");
    assertEquals("https://personal.example/packs/a.zip", result.getJSONObject(0).getString("url"));
    JSONObject bad = index(); bad.getJSONArray("artifacts").getJSONObject(0).getJSONObject("artifact").put("url", "file:///etc/passwd");
    assertThrows(Exception.class, () -> CommunityProtocol.index(bytes(bad.toString()), "https://repo.test/index.json", "one", "one"));
    assertThrows(Exception.class, () -> CommunityProtocol.https("C:/private/index.json"));
  }

  @Test public void indexRejectsDamagedPackDeclarationsBeforeAdvertisingThem() throws Exception {
    JSONObject badVersion = manifest(), badBuild = manifest();
    badVersion.getJSONArray("targets").getJSONObject(0).put("versionCode", 0);
    badBuild.getJSONArray("targets").getJSONObject(0).put("buildId", JSONObject.NULL);
    for (JSONObject damaged : Arrays.asList(badVersion, badBuild,
        manifest().put("authors", new JSONArray().put(17)),
        manifest().put("homepage", "file:///pack"),
        manifest().put("web", new JSONObject().put("origins", new JSONArray().put(17))),
        manifest().put("modules", new JSONArray().put(new JSONObject().put("package", "invalid"))))) {
      JSONObject broken = index().put("artifacts", new JSONArray().put(damaged));
      assertThrows(Exception.class, () -> CommunityProtocol.index(bytes(broken.toString()),
          "https://repo.test/index.json", "one", "one"));
    }
  }

  @Test public void sameArtifactIdInDifferentSourcesNeverSharesPin() throws Exception {
    String sha = CommunityProtocol.sha256(bytes("payload"));
    assertNotEquals(CommunityProtocol.key("source-a", "translation-pack", "same-id", "1", sha),
        CommunityProtocol.key("source-b", "translation-pack", "same-id", "1", sha));
    assertNotEquals(CommunityProtocol.key("source-a", "translation-pack", "same-id", "1", sha),
        CommunityProtocol.key("source-a", "translation-pack", "same-id", "2", sha));
  }

  @Test public void digestMismatchRejectsModifiedBytes() throws Exception {
    String sha = CommunityProtocol.sha256(bytes("original"));
    CommunityProtocol.verify(bytes("original"), sha);
    assertThrows(Exception.class, () -> CommunityProtocol.verify(bytes("modified"), sha));
    assertThrows(Exception.class, () -> CommunityProtocol.verify(bytes("original"), "not-a-sha"));
  }

  @Test public void removingSourceRetainsPinsAndSelectionsWithoutMutatingInput() throws Exception {
    JSONObject state = CommunityProtocol.emptyState();
    state.getJSONArray("sources").put(new JSONObject().put("id", "one"));
    state.getJSONArray("installed").put(new JSONObject().put("key", "installed-pin"));
    state.getJSONArray("assignments").put(new JSONObject().put("packKeys", new JSONArray().put("installed-pin")));
    JSONObject removed = CommunityProtocol.removeSource(state, "one");
    assertEquals(0, removed.getJSONArray("sources").length());
    assertEquals("installed-pin", removed.getJSONArray("installed").getJSONObject(0).getString("key"));
    assertEquals(1, removed.getJSONArray("assignments").length());
    assertEquals(1, state.getJSONArray("sources").length());
  }

  @Test public void restorationProducesPendingScopesNotActiveExecution() throws Exception {
    JSONObject active = new JSONObject().put("test.module", new JSONArray().put("0:test.game"));
    JSONObject requested = new JSONObject().put("test.module", new JSONArray().put("10:test.other"));
    JSONObject pending = CommunityProtocol.pendingScopes(null, requested);
    assertEquals("10:test.other", pending.getJSONArray("test.module").getString(0));
    assertEquals("0:test.game", active.getJSONArray("test.module").getString(0));
    assertFalse(pending.has("enabled"));
    requested.getJSONArray("test.module").put("1:test.extra");
    assertEquals(1, pending.getJSONArray("test.module").length());
  }

  @Test public void conflictsNeverChooseSourceOrderWinner() {
    assertTrue(CommunityProtocol.deterministic(Arrays.asList(rule("a", "甲", 1), rule("b", "乙", 1))).isEmpty());
    assertTrue(CommunityProtocol.deterministic(Arrays.asList(rule("b", "乙", 1), rule("a", "甲", 1))).isEmpty());
    List<TranslationRule> rules = CommunityProtocol.deterministic(Arrays.asList(rule("a", "甲", 1), rule("b", "乙", 1), rule("c", "丙", 2)));
    assertEquals(1, rules.size()); assertEquals("丙", rules.get(0).target());
  }

  @Test public void emptyScopeNeverMeansAllAndUsersRemainDistinct() {
    assertFalse(CommunityProtocol.scopeAllows(Collections.emptyList(), 0, "test.game"));
    assertFalse(CommunityProtocol.scopeAllows(Collections.singletonList("0:test.game"), 1, "test.game"));
    assertTrue(CommunityProtocol.scopeAllows(Collections.singletonList("0:test.game"), 0, "test.game"));
    assertThrows(Exception.class, () -> CommunityProtocol.scope("-1:test.game"));
    assertThrows(Exception.class, () -> CommunityProtocol.scope("01:test.game"));
  }

  @Test public void urlsNormalizeButCredentialUrlsCannotExport() throws Exception {
    assertEquals("https://example.com/index.json", CommunityProtocol.https("https://EXAMPLE.com:443/a/../index.json"));
    assertFalse(CommunityProtocol.exportableUrl("https://user:password@example.com/index.json"));
    assertFalse(CommunityProtocol.exportableUrl("https://example.com/index.json?token=private"));
    assertTrue(CommunityProtocol.exportableUrl("https://my-git.example/index.json"));
  }

  @Test public void explicitEmptyRulesSurviveConfigurationParsing() throws Exception {
    JSONObject state = CommunityProtocol.emptyState();
    state.getJSONArray("assignments").put(new JSONObject().put("userId", 4).put("packageName", "test.game").put("packKeys", new JSONArray()));
    JSONObject restored = CommunityProtocol.configuration(state.toString());
    assertTrue(restored.getJSONArray("assignments").getJSONObject(0).has("packKeys"));
    assertEquals(0, restored.getJSONArray("assignments").getJSONObject(0).getJSONArray("packKeys").length());
  }

  @Test public void rulePayloadPreservesLongExactUtf16AndMetadata() throws Exception {
    String source = String.join("", Collections.nCopies(400, "原文"));
    JSONObject payload = new JSONObject().put("schemaVersion", 1).put("id", "long-rule")
        .put("displayName", "长文本").put("revision", 2).put("license", "CC0-1.0")
        .put("target", new JSONObject().put("packageName", "test.game"))
        .put("languages", new JSONObject().put("source", "ja-JP").put("target", "zh-CN"))
        .put("matchSemantics", "utf16-exact").put("rules", new JSONArray().put(new JSONObject()
            .put("id", "line").put("source", source).put("target", "固定译文").put("priority", 3)));
    assertEquals(source, CommunityProtocol.rules(payload, "source-a").get(0).source());
    assertEquals(3, CommunityProtocol.rules(payload, "source-a").get(0).priority());
    payload.put("matchSemantics", "regex");
    assertThrows(Exception.class, () -> CommunityProtocol.rules(payload, "source-a"));
  }

  @Test public void restoredPrivateAndExecutableFieldsAreNotCopied() throws Exception {
    JSONObject state = CommunityProtocol.emptyState().put("password", "secret").put("enabled", true);
    state.getJSONArray("sources").put(new JSONObject().put("id", "source-a").put("name", "自有源")
        .put("requiresUrl", true).put("url", "https://user:password@repo.test/index?token=secret"));
    JSONObject restored = CommunityProtocol.configuration(state.toString());
    assertFalse(restored.has("password")); assertFalse(restored.has("enabled"));
    assertFalse(restored.getJSONArray("sources").getJSONObject(0).has("url"));
    assertFalse(restored.getJSONArray("sources").getJSONObject(0).getBoolean("enabled"));
    assertThrows(Exception.class, () -> CommunityProtocol.json(bytes("{} trailing")));
  }

  @Test public void backupKeepsUnresolvedPinsAcrossAnotherRestore() throws Exception {
    JSONObject missing = pin("recovery-source", "translation-pack", "missing-rules", "1", "fictional missing rules");
    JSONObject imported = CommunityProtocol.emptyState();
    imported.getJSONArray("installed").put(missing);
    JSONObject restored = CommunityProtocol.configuration(imported.toString());
    JSONObject state = CommunityProtocol.emptyState().put("restoredPins", restored.getJSONArray("installed"));
    JSONObject profile = pin("local-source", "translation-pack", "local-pack", "1", "fictional translation pack");
    JSONObject module = pin("local-source", "module", "local-module", "2", "fictional module bytes");
    JSONArray actual = new JSONArray().put(profile).put(module);

    JSONObject backup = CommunityProtocol.backup(state, actual, new JSONObject());
    JSONObject reparsed = CommunityProtocol.configuration(backup.toString());
    for (JSONObject result : new JSONObject[]{backup, reparsed}) {
      JSONArray pins = result.getJSONArray("installed");
      assertEquals("Unresolved and actual pins must all survive", 3, pins.length());
      assertPin(missing, row(pins, "key", missing.getString("key")));
      assertPin(profile, row(pins, "key", profile.getString("key")));
      assertPin(module, row(pins, "key", module.getString("key")));
    }
    JSONArray originalPins = state.getJSONArray("restoredPins");
    assertEquals(1, originalPins.length());
    assertPin(missing, originalPins.getJSONObject(0));
    assertEquals(0, state.getJSONArray("installed").length());
    row(backup.getJSONArray("installed"), "key", missing.getString("key")).put("version", "changed-output");
    assertPin(missing, originalPins.getJSONObject(0));
    assertEquals(2, actual.length());
  }

  @Test public void backupDeduplicatesOnlyExactPinKeysAcrossSourcesAndVersions() throws Exception {
    JSONObject first = pin("source-one", "module", "shared-module", "1", "identical fictional module bytes")
        .put("modulePackage", "example.RecoveryModule");
    JSONObject otherSource = pin("source-two", "module", "shared-module", "1", "identical fictional module bytes")
        .put("modulePackage", "example.RecoveryModule");
    JSONObject otherVersion = pin("source-one", "module", "shared-module", "2", "different fictional module bytes")
        .put("modulePackage", "example.RecoveryModule");
    JSONObject actualFirst = new JSONObject(first.toString()).put("installed", true);
    JSONObject state = CommunityProtocol.emptyState().put("restoredPins", new JSONArray().put(first).put(otherSource));
    JSONObject backup = CommunityProtocol.backup(state, new JSONArray().put(actualFirst).put(otherVersion), new JSONObject());
    for (JSONObject result : new JSONObject[]{backup, CommunityProtocol.configuration(backup.toString())}) {
      JSONArray pins = result.getJSONArray("installed");
      assertEquals("Only the duplicate exact key may collapse", 3, pins.length());
      for (JSONObject expected : new JSONObject[]{first, otherSource, otherVersion}) {
        assertPin(expected, row(pins, "key", expected.getString("key")));
      }
    }
    assertEquals(2, state.getJSONArray("restoredPins").length());
    assertFalse(first.has("installed"));
    assertTrue(actualFirst.getBoolean("installed"));
  }

  @Test public void mergePinsAcceptsNullAndEmptyInputsWithoutAliasing() throws Exception {
    assertEquals(0, CommunityProtocol.mergePins(null, null).length());
    assertEquals(0, CommunityProtocol.mergePins(new JSONArray(), null).length());
    assertEquals(0, CommunityProtocol.mergePins(null, new JSONArray()).length());
    assertEquals(0, CommunityProtocol.mergePins(new JSONArray(), new JSONArray()).length());
    JSONObject original = pin("source-one", "translation-pack", "retained-rules", "1", "fictional retained bytes")
        .put("payload", new JSONObject().put("fictional", true));
    JSONArray input = new JSONArray().put(original);
    for (JSONArray result : new JSONArray[]{CommunityProtocol.mergePins(input, null),
        CommunityProtocol.mergePins(null, input), CommunityProtocol.mergePins(input, new JSONArray()),
        CommunityProtocol.mergePins(new JSONArray(), input)}) {
      assertEquals(1, result.length());
      assertNotSame(input, result);
      assertNotSame(original, result.getJSONObject(0));
      assertPin(original, result.getJSONObject(0));
      result.getJSONObject(0).put("version", "changed-output");
      result.put(new JSONObject());
      assertEquals(1, input.length());
      assertEquals("1", original.getString("version"));
      assertTrue(original.getJSONObject("payload").getBoolean("fictional"));
    }
  }

  @Test public void mergePinsRetainsPreviousOrderAndProjectsIndependentCopies() throws Exception {
    JSONObject first = pin("source-one", "translation-pack", "first", "1", "fictional first bytes").put("cache", "fake-cache");
    JSONObject shared = pin("source-one", "translation-pack", "shared", "1", "fictional shared bytes").put("file", "fake-file");
    JSONObject incomingShared = new JSONObject(shared.toString()).put("payload", "fake-payload");
    JSONObject added = pin("source-two", "translation-pack", "shared", "1", "fictional shared bytes").put("password", "fake-password");
    JSONArray previous = new JSONArray().put(first).put(shared);
    JSONArray incoming = new JSONArray().put(incomingShared).put(added);

    JSONArray result = CommunityProtocol.mergePins(previous, incoming);
    assertEquals("Merging may not discard a prior unresolved pin", 3, result.length());
    assertPin(first, result.getJSONObject(0));
    assertPin(incomingShared, result.getJSONObject(1));
    assertPin(added, result.getJSONObject(2));
    assertNotSame(shared, result.getJSONObject(1));
    assertNotSame(incomingShared, result.getJSONObject(1));
    for (int i = 0; i < result.length(); i++) result.getJSONObject(i).put("version", "changed-output");
    result.put(new JSONObject());
    assertEquals(2, previous.length());
    assertEquals(2, incoming.length());
    for (JSONObject input : new JSONObject[]{first, shared, incomingShared, added}) assertEquals("1", input.getString("version"));
    assertEquals("fake-file", shared.getString("file"));
    assertEquals("fake-payload", incomingShared.getString("payload"));
    assertEquals("fake-password", added.getString("password"));
  }

  @Test public void backupPendingScopesOverrideActiveIncludingExplicitEmpty() throws Exception {
    JSONObject active = new JSONObject()
        .put("example.ModuleA", new JSONArray().put("1:example.Game"))
        .put("example.ModuleC", new JSONArray().put("0:example.Game").put("1:example.game"));
    JSONObject pending = new JSONObject().put("example.ModuleA", new JSONArray())
        .put("example.ModuleB", new JSONArray().put("1:example.Game").put("0:example.Game"));
    JSONObject state = CommunityProtocol.emptyState().put("pendingModuleScopes", pending)
        .put("enabled", true).put("modulesEnabled", true);

    JSONObject backup = CommunityProtocol.backup(state, new JSONArray(), active);
    for (JSONObject result : new JSONObject[]{backup, CommunityProtocol.configuration(backup.toString())}) {
      JSONObject scopes = result.getJSONObject("moduleScopes");
      assertFields(scopes, "example.ModuleA", "example.ModuleB", "example.ModuleC");
      assertScope(scopes, "example.ModuleA");
      assertScope(scopes, "example.ModuleB", "1:example.Game", "0:example.Game");
      assertScope(scopes, "example.ModuleC", "0:example.Game", "1:example.game");
      assertFalse(result.has("enabled"));
      assertFalse(result.has("modulesEnabled"));
    }
    JSONObject exportedScopes = backup.getJSONObject("moduleScopes");
    exportedScopes.getJSONArray("example.ModuleA").put("2:example.OtherGame");
    exportedScopes.getJSONArray("example.ModuleB").put("2:example.OtherGame");
    exportedScopes.getJSONArray("example.ModuleC").put("2:example.OtherGame");
    assertScope(active, "example.ModuleA", "1:example.Game");
    assertScope(active, "example.ModuleC", "0:example.Game", "1:example.game");
    assertScope(pending, "example.ModuleA");
    assertScope(pending, "example.ModuleB", "1:example.Game", "0:example.Game");
  }

  @Test public void backupKeepsPendingScopesWithoutAnyInstalledModule() throws Exception {
    JSONObject pending = new JSONObject().put("example.UnavailableModule", new JSONArray().put("7:example.Game"))
        .put("example.EmptyModule", new JSONArray());
    JSONObject state = CommunityProtocol.emptyState().put("pendingModuleScopes", pending);
    JSONObject backup = CommunityProtocol.backup(state, new JSONArray(), new JSONObject());
    for (JSONObject result : new JSONObject[]{backup, CommunityProtocol.configuration(backup.toString())}) {
      assertEquals(0, result.getJSONArray("installed").length());
      JSONObject scopes = result.getJSONObject("moduleScopes");
      assertFields(scopes, "example.UnavailableModule", "example.EmptyModule");
      assertScope(scopes, "example.UnavailableModule", "7:example.Game");
      assertScope(scopes, "example.EmptyModule");
      assertFalse(result.has("enabled"));
    }
  }

  @Test public void backupRedactsCredentialUrlsWithoutLosingSourceIdentity() throws Exception {
    JSONArray sources = new JSONArray()
        .put(new JSONObject().put("id", "public-source").put("name", "Fictional public source").put("enabled", true)
            .put("url", "https://public.example/index.json"))
        .put(new JSONObject().put("id", "userinfo-source").put("name", "Fictional userinfo source").put("enabled", true)
            .put("url", "https://fictional-user:fictional-password@userinfo.example/index.json"))
        .put(new JSONObject().put("id", "query-source").put("name", "Fictional query source").put("enabled", true)
            .put("url", "https://query.example/index.json?token=fictional-token"))
        .put(new JSONObject().put("id", "empty-source").put("name", "Fictional empty source").put("enabled", false)
            .put("requiresUrl", true).put("url", ""))
        .put(new JSONObject().put("id", "missing-source").put("name", "Fictional missing source").put("enabled", false)
            .put("requiresUrl", true));
    JSONObject state = CommunityProtocol.emptyState().put("sources", sources);
    JSONObject backup = CommunityProtocol.backup(state, new JSONArray(), new JSONObject());
    for (JSONObject result : new JSONObject[]{backup, CommunityProtocol.configuration(backup.toString())}) {
      JSONArray exported = result.getJSONArray("sources");
      assertEquals(5, exported.length());
      for (int i = 0; i < sources.length(); i++) {
        JSONObject original = sources.getJSONObject(i);
        JSONObject source = row(exported, "id", original.getString("id"));
        assertEquals(original.getString("name"), source.getString("name"));
        assertNotEquals("builtin", source.getString("id"));
        if (original.getString("id").equals("public-source")) {
          assertFields(source, "id", "name", "enabled", "url");
          assertEquals("https://public.example/index.json", source.getString("url"));
          assertTrue(source.getBoolean("enabled"));
        } else {
          assertFields(source, "id", "name", "enabled", "requiresUrl");
          assertTrue("Missing URL intent for " + source.getString("id"), source.getBoolean("requiresUrl"));
          assertFalse("Redacted source must remain disabled: " + source.getString("id"), source.getBoolean("enabled"));
        }
      }
    }
    row(backup.getJSONArray("sources"), "id", "public-source").put("name", "Changed output name");
    assertEquals("Fictional public source", sources.getJSONObject(0).getString("name"));
    assertEquals("https://fictional-user:fictional-password@userinfo.example/index.json", sources.getJSONObject(1).getString("url"));
    assertEquals("https://query.example/index.json?token=fictional-token", sources.getJSONObject(2).getString("url"));
    assertTrue(sources.getJSONObject(1).getBoolean("enabled"));
    assertTrue(sources.getJSONObject(2).getBoolean("enabled"));
    assertEquals("", sources.getJSONObject(3).getString("url"));
    assertFalse(sources.getJSONObject(4).has("url"));
  }

  @Test public void backupProjectsSafeFieldsBeforeConfigurationParsing() throws Exception {
    JSONObject missing = pin("source-one", "translation-pack", "missing", "1", "fictional missing bytes")
        .put("file", "fake-missing-file").put("payload", new JSONObject().put("fake", true)).put("installed", false);
    JSONObject actual = pin("source-one", "module", "module", "1", "fictional installed bytes")
        .put("file", "fake-installed-file").put("payload", "fake-payload").put("cache", "fake-cache")
        .put("password", "fake-password").put("enabled", true).put("modulePackage", "example.Module").put("installed", true);
    JSONObject source = new JSONObject().put("id", "source-one").put("name", "Fictional source").put("enabled", false)
        .put("url", "https://safe.example/index.json").put("password", "fake-password")
        .put("cache", new JSONArray().put("fake-cache")).put("file", "fake-file").put("payload", "fake-payload");
    JSONObject assignment = new JSONObject().put("userId", 1).put("packageName", "example.Game")
        .put("packKeys", new JSONArray().put(missing.getString("key")))
        .put("enabled", true).put("password", "fake-password");
    JSONObject state = CommunityProtocol.emptyState().put("restoredPins", new JSONArray().put(missing))
        .put("enabled", true).put("modulesEnabled", true).put("password", "fake-password")
        .put("file", "fake-file").put("payload", new JSONObject().put("fake", true)).put("cache", "fake-cache");
    state.getJSONArray("sources").put(source);
    state.getJSONArray("assignments").put(assignment);

    JSONObject backup = CommunityProtocol.backup(state, new JSONArray().put(actual), new JSONObject());
    assertFields(backup, "schema", "schemaVersion", "sources", "installed", "assignments", "moduleScopes");
    assertEquals("gtp.community-configuration/v2", backup.getString("schema"));
    assertEquals(2, backup.getInt("schemaVersion"));
    assertFields(backup.getJSONArray("sources").getJSONObject(0), "id", "name", "enabled", "url");
    assertFalse(backup.getJSONArray("sources").getJSONObject(0).getBoolean("enabled"));
    assertPin(missing, row(backup.getJSONArray("installed"), "key", missing.getString("key")));
    assertPin(actual, row(backup.getJSONArray("installed"), "key", actual.getString("key")));
    assertFields(backup.getJSONArray("assignments").getJSONObject(0), "userId", "packageName", "packKeys");
    assertEquals(2, CommunityProtocol.configuration(backup.toString()).getJSONArray("installed").length());
    assertEquals("fake-password", state.getString("password"));
    assertEquals("fake-password", source.getString("password"));
    assertTrue(actual.getBoolean("enabled"));
    assertFalse(missing.getBoolean("installed"));
    assertTrue(missing.getJSONObject("payload").getBoolean("fake"));
  }

  @Test public void backupPreservesOrderedPacksEmptyAbsentAndPerUserChoices() throws Exception {
    JSONObject first = pin("source-one", "translation-pack", "first", "1", "fictional first pack");
    JSONObject second = pin("source-one", "translation-pack", "second", "1", "fictional second pack");
    JSONArray selected = new JSONArray().put(second.getString("key")).put(first.getString("key"));
    JSONArray assignments = new JSONArray()
        .put(new JSONObject().put("userId", 1).put("packageName", "example.Game").put("packKeys", new JSONArray()))
        .put(new JSONObject().put("userId", 2).put("packageName", "example.Game"))
        .put(new JSONObject().put("userId", 1).put("packageName", "example.game").put("packKeys", selected));
    JSONObject state = CommunityProtocol.emptyState().put("assignments", assignments)
        .put("restoredPins", new JSONArray().put(first).put(second));
    JSONObject backup = CommunityProtocol.backup(state, new JSONArray(), new JSONObject());
    for (JSONObject result : new JSONObject[]{backup, CommunityProtocol.configuration(backup.toString())}) {
      JSONArray exported = result.getJSONArray("assignments");
      assertEquals(3, exported.length());
      assertEquals(0, assignment(exported, 1, "example.Game").getJSONArray("packKeys").length());
      assertFalse(assignment(exported, 2, "example.Game").has("packKeys"));
      JSONArray packs = assignment(exported, 1, "example.game").getJSONArray("packKeys");
      assertEquals(2, packs.length());
      assertEquals(second.getString("key"), packs.getString(0));
      assertEquals(first.getString("key"), packs.getString(1));
      for (int i = 0; i < exported.length(); i++) assertFalse(exported.getJSONObject(i).has("profileKey"));
    }
    assignment(backup.getJSONArray("assignments"), 1, "example.Game").getJSONArray("packKeys").put(first.getString("key"));
    assignment(backup.getJSONArray("assignments"), 1, "example.game").getJSONArray("packKeys").put("changed-output");
    assertEquals(0, assignment(assignments, 1, "example.Game").getJSONArray("packKeys").length());
    assertEquals(2, selected.length());
    assertFalse(assignment(assignments, 2, "example.Game").has("packKeys"));
  }

  @Test public void versionOneMigrationRetainsOnlyModulePinsAndScopes() throws Exception {
    JSONObject module = pin("source", "module", "fixture-module", "1", "module")
        .put("file", "/fixture/module.apk").put("modulePackage", "example.Module");
    JSONObject oldProfile = pin("source", "game-profile", "profile", "1", "profile");
    JSONObject oldRules = pin("source", "rule-pack", "rules", "1", "rules");
    JSONObject old = new JSONObject().put("schema", "gtp.community-configuration/v1").put("schemaVersion", 1)
        .put("sources", new JSONArray().put(new JSONObject().put("id", "source").put("name", "Fixture source")
            .put("url", "https://repo.example/index.json").put("enabled", true)
            .put("cache", new JSONArray().put(oldProfile).put(module).put(oldRules))))
        .put("installed", new JSONArray().put(oldProfile).put(module).put(oldRules))
        .put("restoredPins", new JSONArray().put(oldRules).put(module))
        .put("assignments", new JSONArray().put(new JSONObject().put("userId", 0).put("packageName", "test.game")
            .put("profileKey", oldProfile.getString("key")).put("ruleKeys", new JSONArray().put(oldRules.getString("key")))))
        .put("moduleScopes", new JSONObject().put("example.Module", new JSONArray().put("0:test.game")))
        .put("pendingModuleScopes", new JSONObject().put("example.Module", new JSONArray()));
    JSONObject migrated = CommunityProtocol.migrateState(old);
    assertEquals("gtp.community-configuration/v2", migrated.getString("schema"));
    assertEquals(2, migrated.getInt("schemaVersion"));
    CommunityProtocol.schema(migrated, "gtp.community-configuration/v2");
    assertEquals(0, migrated.getJSONArray("assignments").length());
    assertEquals(1, migrated.getJSONArray("installed").length());
    assertEquals("/fixture/module.apk", migrated.getJSONArray("installed").getJSONObject(0).getString("file"));
    assertEquals(1, migrated.getJSONArray("restoredPins").length());
    assertEquals(1, migrated.getJSONArray("sources").getJSONObject(0).getJSONArray("cache").length());
    assertScope(migrated.getJSONObject("moduleScopes"), "example.Module", "0:test.game");
    assertScope(migrated.getJSONObject("pendingModuleScopes"), "example.Module");
    assertEquals(migrated.toString(), CommunityProtocol.migrateState(migrated).toString());
    JSONObject restored = CommunityProtocol.configuration(old.toString());
    assertEquals(0, restored.getJSONArray("assignments").length());
    assertPin(module, restored.getJSONArray("installed").getJSONObject(0));
    assertScope(restored.getJSONObject("pendingModuleScopes"), "example.Module");
    migrated.getJSONArray("sources").getJSONObject(0).put("name", "changed");
    assertEquals(3, old.getJSONArray("installed").length());
    assertEquals(1, old.getJSONArray("assignments").length());
    assertEquals("Fixture source", old.getJSONArray("sources").getJSONObject(0).getString("name"));
  }

  @Test public void orderedSelectionsRejectDuplicatesAndLegacyKeys() throws Exception {
    JSONObject pack = pin("source", "translation-pack", "fixture", "1", "data");
    JSONObject choice = new JSONObject().put("userId", 0).put("packageName", "test.game")
        .put("packKeys", new JSONArray().put(pack.getString("key")).put(pack.getString("key")));
    JSONObject state = CommunityProtocol.emptyState().put("assignments", new JSONArray().put(choice));
    assertThrows(Exception.class, () -> CommunityProtocol.configuration(state.toString()));
    choice.put("packKeys", new JSONArray()).put("ruleKeys", new JSONArray());
    assertThrows(Exception.class, () -> CommunityProtocol.configuration(state.toString()));
    state.put("schemaVersion", 1);
    assertThrows(Exception.class, () -> CommunityProtocol.configuration(state.toString()));
  }

  @Test public void artifactMetadataHasNoBuiltinTrustAndExposesPackDeclarations() throws Exception {
    JSONObject manifest = manifest().put("web", new JSONObject().put("origins", new JSONArray().put(
        new JSONObject().put("origin", "https://web.example").put("pathPrefix", "/view/"))))
        .put("modules", new JSONArray().put(new JSONObject().put("package", "example.Module").put("provides", new JSONArray().put("tables"))));
    JSONObject entry = CommunityProtocol.entry(manifest, "source", "Fixture", CommunityProtocol.sha256(bytes("pack")), true);
    assertFalse(entry.has("builtIn"));
    assertEquals("unity-il2cpp-tmp", entry.getString("engine"));
    assertEquals("test.game", entry.getJSONObject("targetConstraints").getString("packageName"));
    assertEquals(1, entry.getJSONArray("webOrigins").length());
    assertEquals("example.Module", entry.getJSONArray("recommendedModules").getJSONObject(0).getString("package"));
    entry.getJSONObject("targetConstraints").put("packageName", "example.Changed");
    assertEquals("test.game", manifest.getJSONArray("targets").getJSONObject(0).getString("packageName"));
  }

  @Test public void strictJsonRejectsAmbiguousOrNonJsonInputOnEveryPlatform() throws Exception {
    for (String invalid : new String[]{"{\"a\":1,\"a\":2}", "{\"nested\":{\"a\":1,\"a\":2}}",
        "{unquoted:1}", "{'single':1}", "{\"trailing\":1,}", "{\"rows\":[1,]}", "{\"value\":01}",
        "{\"value\":NaN}", "{\"value\":true} extra", "{\"value\":\"\\ud800\"}"}) {
      assertThrows(invalid, Exception.class, () -> CommunityProtocol.json(bytes(invalid)));
    }
    assertEquals("𐐀", CommunityProtocol.json(bytes("{\"value\":\"\\ud801\\udc00\"}")).getString("value"));
  }

  @Test public void jsonRejectsOverflowAndHugeNumberTokensBeforeArbitraryPrecisionParsing() throws Exception {
    for (String number : new String[]{"9223372036854775808", "-9223372036854775809"}) {
      assertThrows(Exception.class, () -> CommunityProtocol.json(bytes("{\"revision\":" + number + "}")));
    }
    char[] digits = new char[1024 * 1024]; Arrays.fill(digits, '9');
    String huge = new String(digits);
    for (String number : new String[]{huge, "0." + huge, "1e" + huge}) {
      Exception failure = assertThrows(Exception.class, () -> CommunityProtocol.json(bytes("{\"revision\":" + number + "}")));
      assertTrue(failure.getMessage().contains("JSON数字长度超限"));
    }
    assertEquals(Long.MAX_VALUE, CommunityProtocol.json(bytes("{\"value\":9223372036854775807}")).getLong("value"));
    assertEquals(Long.MIN_VALUE, CommunityProtocol.json(bytes("{\"value\":-9223372036854775808}")).getLong("value"));
    assertEquals(1.25, CommunityProtocol.json(bytes("{\"value\":1.25}")).getDouble("value"), 0.0);
  }

  @Test public void directAssignmentsValidateBackupAndProtectPins() throws Exception {
    JSONObject first = pin("source-one", "translation-pack", "direct-a", "1", "direct pack a");
    JSONObject second = pin("source-one", "translation-pack", "direct-b", "1", "direct pack b");
    JSONArray direct = new JSONArray().put(new JSONObject()
        .put("packageName", "example.DirectGame")
        .put("enabled", true)
        .put("packKeys", new JSONArray().put(first.getString("key")).put(second.getString("key")))
        .put("password", "must-strip"));
    JSONObject state = CommunityProtocol.emptyState()
        .put("installed", new JSONArray().put(first).put(second))
        .put("directAssignments", direct);

    assertThrows(IllegalStateException.class,
        () -> CommunityProtocol.removeArtifactPin(state, first.getString("key")));

    JSONObject backup = CommunityProtocol.backup(state, state.getJSONArray("installed"), new JSONObject());
    JSONObject restored = CommunityProtocol.configuration(backup.toString());
    for (JSONObject result : new JSONObject[]{backup, restored}) {
      JSONArray exported = result.getJSONArray("directAssignments");
      assertEquals(1, exported.length());
      JSONObject row = exported.getJSONObject(0);
      assertFields(row, "packageName", "enabled", "packKeys");
      assertEquals("example.DirectGame", row.getString("packageName"));
      assertTrue(row.getBoolean("enabled"));
      assertEquals(2, row.getJSONArray("packKeys").length());
      assertEquals(first.getString("key"), row.getJSONArray("packKeys").getString(0));
    }

    // Reject duplicate direct packageName and non-boolean enabled
    JSONObject dup = CommunityProtocol.emptyState().put("directAssignments", new JSONArray()
        .put(new JSONObject().put("packageName", "example.Dup").put("enabled", true))
        .put(new JSONObject().put("packageName", "example.Dup").put("enabled", false)));
    assertThrows(Exception.class, () -> CommunityProtocol.configuration(dup.toString()));

    JSONObject badEnabled = CommunityProtocol.emptyState().put("directAssignments", new JSONArray()
        .put(new JSONObject().put("packageName", "example.Bad").put("enabled", "yes")));
    assertThrows(Exception.class, () -> CommunityProtocol.configuration(badEnabled.toString()));
  }

  private static JSONObject pin(String source, String type, String id, String version, String content) throws Exception {
    String sha = CommunityProtocol.sha256(bytes(content));
    return new JSONObject().put("key", CommunityProtocol.key(source, type, id, version, sha))
        .put("sourceId", source).put("type", type).put("id", id).put("version", version).put("sha256", sha);
  }

  private static void assertPin(JSONObject expected, JSONObject actual) throws Exception {
    String[] fields = {"key", "sourceId", "type", "id", "version", "sha256"};
    assertFields(actual, fields);
    for (String field : fields) assertEquals("Pin " + expected.getString("key") + " field " + field,
        expected.getString(field), actual.getString(field));
  }

  private static void assertFields(JSONObject object, String... fields) {
    assertEquals("Unexpected fields in " + object, fields.length, object.length());
    for (String field : fields) assertTrue("Missing field " + field + " in " + object, object.has(field));
  }

  private static JSONObject row(JSONArray rows, String field, String value) throws Exception {
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (value.equals(row.getString(field))) return row;
    }
    throw new AssertionError("Missing " + field + "=" + value);
  }

  private static void assertScope(JSONObject scopes, String module, String... expected) throws Exception {
    assertTrue("Missing explicit scope for " + module, scopes.has(module));
    JSONArray actual = scopes.getJSONArray(module);
    assertEquals("Scope count for " + module, expected.length, actual.length());
    for (int i = 0; i < expected.length; i++) assertEquals("Scope for " + module + " at " + i, expected[i], actual.getString(i));
  }

  private static JSONObject assignment(JSONArray rows, int user, String pkg) throws Exception {
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (row.getInt("userId") == user && pkg.equals(row.getString("packageName"))) return row;
    }
    throw new AssertionError("Missing assignment " + user + ":" + pkg);
  }
}
