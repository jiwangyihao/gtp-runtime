package io.github.community.gtp.hook;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.junit.Test;

public class SupportedEngineCatalogTest {
  private static final String ENGINE_ID = "unity-il2cpp-tmp";
  private static final String PACKAGE_NAME = "org.example.fixture";
  private static final String SIGNATURE = sha("a");
  private static final String ROTATED_SIGNATURE = sha("b");
  private static final String METADATA_SHA = sha("c");
  private static final String IL2CPP_SHA = sha("d");
  private static final String OTHER_SIGNATURE = sha("e");
  private static final String IL2CPP_BUILD = "a1b2c3d4";
  private final GameAdapterProfile profile = profile(null, null, null);

  private static String sha(String digit) {
    return String.join("", Collections.nCopies(64, digit));
  }

  private GameAdapterProfile profile(Integer versionCode, String versionName, String buildId) {
    return SupportedEngineCatalog.profile(ENGINE_ID, PACKAGE_NAME,
        Arrays.asList(SIGNATURE, ROTATED_SIGNATURE), versionCode, versionName, buildId);
  }

  private EngineTargetIdentity target(int version, String name, String signer) {
    return new EngineTargetIdentity(PACKAGE_NAME, version, name,
        Collections.singletonList(signer), ENGINE_ID, METADATA_SHA);
  }

  private EngineAdapterSpec bind(GameAdapterProfile selected, EngineTargetIdentity target,
      String buildId) {
    return selected.bind(target, selected.metadataVersion(), selected.unityBuildId(),
        selected.unitySha256(), buildId, IL2CPP_SHA);
  }

  @Test public void catalogContainsOnlyTheSupportedEngineBuild() {
    SupportedEngineCatalog.EngineBuild engine = SupportedEngineCatalog.find(ENGINE_ID);
    assertNotNull(engine);
    assertEquals(ENGINE_ID, engine.engineId());
    assertEquals(31, engine.metadataVersion());
    assertEquals("dd6b7d33905ec6a3b18415d88bb7968442541132", engine.unityBuildId());
    assertEquals("7bd6fe429f8b87c744367bef05c224681d59eee128abefbd2077ac50f2509ddf",
        engine.unitySha256());
    assertEquals(engine.engineId(), profile.gameProfileRef());
    assertEquals(engine.metadataVersion(), profile.metadataVersion());
    assertEquals(engine.unityBuildId(), profile.unityBuildId());
    assertEquals(engine.unitySha256(), profile.unitySha256());
    assertNull(SupportedEngineCatalog.find("unknown-engine"));
    assertNull(SupportedEngineCatalog.find(PACKAGE_NAME));
    assertNull(SupportedEngineCatalog.find(null));
    assertThrows(IllegalArgumentException.class, () -> SupportedEngineCatalog.profile(
        "unknown-engine", PACKAGE_NAME, Collections.singletonList(SIGNATURE), null, null, null));
  }

  @Test public void packTargetsDoNotNeedCodeLevelPackageOrVersionRegistration() {
    assertTrue(profile.matchesInstall(PACKAGE_NAME, 101, "fixture-release",
        Collections.singletonList(SIGNATURE)));
    assertTrue(profile.matchesInstall(PACKAGE_NAME, 102, "next-release",
        Collections.singletonList(SIGNATURE)));
    GameAdapterProfile another = SupportedEngineCatalog.profile(ENGINE_ID, "org.example.other",
        Collections.singletonList(OTHER_SIGNATURE), null, null, null);
    assertTrue(another.matchesInstall("org.example.other", 7, "other-release",
        Collections.singletonList(OTHER_SIGNATURE)));
    assertFalse(profile.matchesGame("org.example.other", Collections.singletonList(SIGNATURE)));
    assertFalse(another.matchesGame(PACKAGE_NAME, Collections.singletonList(OTHER_SIGNATURE)));
  }

  @Test public void identityRequiresIntersectingSignerSets() {
    List<String> actual = Arrays.asList(OTHER_SIGNATURE, ROTATED_SIGNATURE.toUpperCase(Locale.ROOT));
    assertTrue(profile.matchesGame(PACKAGE_NAME, actual));
    assertTrue(profile.matchesInstall(PACKAGE_NAME, 101, "fixture-release", actual));
    assertFalse(profile.matchesGame(PACKAGE_NAME, Collections.singletonList(OTHER_SIGNATURE)));
    assertFalse(profile.matchesGame(PACKAGE_NAME, Collections.emptyList()));
    assertFalse(profile.matchesGame(PACKAGE_NAME, null));
    assertFalse(profile.matchesGame(null, actual));
    assertFalse(profile.matchesInstall(PACKAGE_NAME, 0, "fixture-release", actual));
    assertFalse(profile.matchesInstall(PACKAGE_NAME, 101, null, actual));
    assertFalse(profile.matchesInstall(PACKAGE_NAME, 101, " ", actual));
  }

  @Test public void profileKeepsAnImmutableCopyOfPackSignatures() {
    ArrayList<String> signatures = new ArrayList<>(Collections.singletonList(SIGNATURE));
    GameAdapterProfile selected = SupportedEngineCatalog.profile(ENGINE_ID, PACKAGE_NAME,
        signatures, null, null, null);
    signatures.set(0, OTHER_SIGNATURE);
    assertEquals(Collections.singletonList(SIGNATURE), selected.signatureSha256());
    assertTrue(selected.matchesGame(PACKAGE_NAME, Collections.singletonList(SIGNATURE)));
    assertFalse(selected.matchesGame(PACKAGE_NAME, signatures));
    assertThrows(UnsupportedOperationException.class,
        () -> selected.signatureSha256().add(OTHER_SIGNATURE));
  }

  @Test public void optionalVersionCodeIsEnforcedAtInstallAndBind() {
    GameAdapterProfile selected = profile(101, null, null);
    assertTrue(selected.matchesInstall(PACKAGE_NAME, 101, "any-name",
        Collections.singletonList(SIGNATURE)));
    assertFalse(selected.matchesInstall(PACKAGE_NAME, 102, "any-name",
        Collections.singletonList(SIGNATURE)));
    assertTrue(selected.matchesGame(PACKAGE_NAME, Collections.singletonList(SIGNATURE)));
    EngineTargetIdentity accepted = target(101, "any-name", SIGNATURE);
    assertTrue(bind(selected, accepted, IL2CPP_BUILD).matchesTarget(accepted));
    assertThrows(IllegalArgumentException.class,
        () -> bind(selected, target(102, "any-name", SIGNATURE), IL2CPP_BUILD));
  }

  @Test public void optionalVersionNameIsEnforcedIndependently() {
    GameAdapterProfile selected = profile(null, "chosen-release", null);
    assertTrue(selected.matchesInstall(PACKAGE_NAME, 102, "chosen-release",
        Collections.singletonList(SIGNATURE)));
    assertFalse(selected.matchesInstall(PACKAGE_NAME, 102, "other-release",
        Collections.singletonList(SIGNATURE)));
    EngineTargetIdentity accepted = target(102, "chosen-release", SIGNATURE);
    assertTrue(bind(selected, accepted, IL2CPP_BUILD).matchesTarget(accepted));
    assertThrows(IllegalArgumentException.class,
        () -> bind(selected, target(102, "other-release", SIGNATURE), IL2CPP_BUILD));
    GameAdapterProfile both = profile(101, "chosen-release", null);
    assertTrue(both.matchesInstall(PACKAGE_NAME, 101, "chosen-release",
        Collections.singletonList(SIGNATURE)));
    assertFalse(both.matchesInstall(PACKAGE_NAME, 102, "chosen-release",
        Collections.singletonList(SIGNATURE)));
    assertFalse(both.matchesInstall(PACKAGE_NAME, 101, "other-release",
        Collections.singletonList(SIGNATURE)));
  }

  @Test public void optionalBuildConstraintUsesTheActualIl2CppBuild() {
    GameAdapterProfile selected = profile(null, null, IL2CPP_BUILD.toUpperCase(Locale.ROOT));
    EngineTargetIdentity target = target(101, "fixture-release", SIGNATURE);
    assertTrue(selected.matchesInstall(PACKAGE_NAME, 101, "fixture-release",
        Collections.singletonList(SIGNATURE)));
    assertEquals(IL2CPP_BUILD, bind(selected, target, IL2CPP_BUILD).buildId(LibraryKind.IL2CPP));
    assertThrows(IllegalArgumentException.class, () -> bind(selected, target, "e5f60718"));
    assertEquals("e5f60718", bind(profile, target, "e5f60718").buildId(LibraryKind.IL2CPP));
  }

  @Test public void bindUsesAnActualIntersectingSignerNotTheFirstPackSigner() {
    String signer = ROTATED_SIGNATURE.toUpperCase(Locale.ROOT);
    EngineTargetIdentity target = new EngineTargetIdentity(PACKAGE_NAME, 101, "fixture-release",
        Arrays.asList(OTHER_SIGNATURE, signer), ENGINE_ID, METADATA_SHA);
    EngineAdapterSpec snapshot = bind(profile, target, IL2CPP_BUILD);
    assertEquals(signer, snapshot.signatureSha256());
    assertTrue(snapshot.matchesTarget(target));
    assertFalse(snapshot.matchesTarget(target(101, "fixture-release", SIGNATURE)));
    assertFalse(snapshot.matchesTarget(target(101, "fixture-release", OTHER_SIGNATURE)));
  }

  @Test public void changingGameArtifactsCreatesANewExactSessionSnapshot() {
    EngineTargetIdentity target = target(102, "next-release", SIGNATURE);
    EngineAdapterSpec snapshot = bind(profile, target, IL2CPP_BUILD);
    assertTrue(snapshot.matchesTarget(target));
    assertFalse(snapshot.matchesTarget(target(101, "fixture-release", SIGNATURE)));
    assertEquals(IL2CPP_SHA, snapshot.sha256(LibraryKind.IL2CPP));
    assertEquals(METADATA_SHA, snapshot.metadataSha256());
    assertEquals(102, snapshot.versionCode());
    assertEquals("next-release", snapshot.versionName());
    assertEquals(ENGINE_ID, snapshot.gameProfileRef());
  }

  @Test public void unknownEngineAbiIsNotAcceptedByPackRouting() {
    EngineTargetIdentity target = target(101, "fixture-release", SIGNATURE);
    assertThrows(IllegalArgumentException.class, () -> profile.bind(target, 32,
        profile.unityBuildId(), profile.unitySha256(), IL2CPP_BUILD, IL2CPP_SHA));
    assertThrows(IllegalArgumentException.class, () -> profile.bind(target, 31,
        "another-engine", profile.unitySha256(), IL2CPP_BUILD, IL2CPP_SHA));
    assertThrows(IllegalArgumentException.class, () -> profile.bind(target, 31,
        profile.unityBuildId(), IL2CPP_SHA, IL2CPP_BUILD, IL2CPP_SHA));
  }

  @Test public void bindRejectsDifferentTargetIdentity() {
    assertThrows(IllegalArgumentException.class, () -> bind(profile, null, IL2CPP_BUILD));
    assertThrows(IllegalArgumentException.class,
        () -> bind(profile, target(101, "fixture-release", OTHER_SIGNATURE), IL2CPP_BUILD));
    EngineTargetIdentity otherPackage = new EngineTargetIdentity("org.example.other", 101,
        "fixture-release", Collections.singletonList(SIGNATURE), ENGINE_ID, METADATA_SHA);
    EngineTargetIdentity otherEngine = new EngineTargetIdentity(PACKAGE_NAME, 101,
        "fixture-release", Collections.singletonList(SIGNATURE), "other-engine", METADATA_SHA);
    assertThrows(IllegalArgumentException.class, () -> bind(profile, otherPackage, IL2CPP_BUILD));
    assertThrows(IllegalArgumentException.class, () -> bind(profile, otherEngine, IL2CPP_BUILD));
  }

  @Test public void snapshotCannotAuthorizeInvalidArtifacts() {
    EngineTargetIdentity target = target(101, "fixture-release", SIGNATURE);
    assertThrows(IllegalArgumentException.class, () -> profile.bind(target, 31,
        profile.unityBuildId(), profile.unitySha256(), IL2CPP_BUILD, "bad-digest"));
    assertThrows(IllegalArgumentException.class, () -> bind(profile, target, "bad-build"));
    assertThrows(IllegalArgumentException.class, () -> bind(profile, target, null));
    EngineTargetIdentity invalidMetadata = new EngineTargetIdentity(PACKAGE_NAME, 101,
        "fixture-release", Collections.singletonList(SIGNATURE), ENGINE_ID, "bad-metadata");
    assertThrows(IllegalArgumentException.class, () -> bind(profile, invalidMetadata, IL2CPP_BUILD));
  }

  @Test public void packIdentityAndDeclaredConstraintsMustNotBeEmpty() {
    assertThrows(IllegalArgumentException.class, () -> SupportedEngineCatalog.profile(
        ENGINE_ID, PACKAGE_NAME, null, null, null, null));
    assertThrows(IllegalArgumentException.class, () -> SupportedEngineCatalog.profile(
        ENGINE_ID, PACKAGE_NAME, Collections.emptyList(), null, null, null));
    assertThrows(IllegalArgumentException.class, () -> SupportedEngineCatalog.profile(
        ENGINE_ID, PACKAGE_NAME, Collections.singletonList(" "), null, null, null));
    assertThrows(IllegalArgumentException.class, () -> profile(0, null, null));
    assertThrows(IllegalArgumentException.class, () -> profile(null, " ", null));
    assertThrows(IllegalArgumentException.class, () -> profile(null, null, " "));
  }
}
