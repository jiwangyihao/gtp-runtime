package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class DefaultHookRuntimeTest {
  private static final String PACKAGE_NAME = "org.example.fixture";
  private static final String ENGINE_ID = "unity-il2cpp-tmp";
  private static final String UNITY_BUILD = "unity-build";
  private static final String IL2CPP_BUILD = "il2cpp-build";
  private static final String UNITY_SHA = "unity-sha";
  private static final String IL2CPP_SHA = "il2cpp-sha";

  private static final class RecordingAdapter implements EngineAdapter {
    int ready;
    int stopped;
    @Override public void onReady(EngineAdapterSpec spec, LibraryReady unity, LibraryReady il2cpp) {
      ready++;
    }
    @Override public void onStop() { stopped++; }
  }

  private static final class Factory implements EngineAdapterFactory {
    final List<RecordingAdapter> created = new ArrayList<>();
    @Override public EngineAdapter create(GuestSessionRef session, EngineAdapterSpec spec) {
      RecordingAdapter adapter = new RecordingAdapter();
      created.add(adapter);
      return adapter;
    }
  }

  private final GuestSessionRegistry sessions = new GuestSessionRegistry();
  private final Factory factory = new Factory();
  private final DefaultHookRuntime runtime = new DefaultHookRuntime(sessions, factory);

  private EngineAdapterSpec spec() {
    return new EngineAdapterSpec(PACKAGE_NAME, 101, "fixture-release", ENGINE_ID,
        "sig", "metadata", UNITY_BUILD, UNITY_SHA, IL2CPP_BUILD, IL2CPP_SHA);
  }

  private EngineTargetIdentity target() {
    return new EngineTargetIdentity(PACKAGE_NAME, 101, "fixture-release",
        java.util.Collections.singletonList("sig"), ENGINE_ID, "metadata");
  }

  private GuestSessionRef openSession(long generation) {
    return sessions.startWithGeneration(0, PACKAGE_NAME, PACKAGE_NAME, generation).value();
  }

  private LibraryReady ready(GuestSessionRef session, LibraryKind kind, long sequence) {
    return new LibraryReady(session, kind, kind == LibraryKind.UNITY ? "/libunity.so" : "/libil2cpp.so",
        kind == LibraryKind.UNITY ? UNITY_BUILD : IL2CPP_BUILD,
        kind == LibraryKind.UNITY ? UNITY_SHA : IL2CPP_SHA, 0x70000000L + sequence, sequence);
  }

  @Test public void requiresActiveSessionAndBothLibraries() {
    GuestSessionRef session = openSession(1);
    HookRuntimeResult opened = runtime.open(session, target(), spec());
    assertEquals(HookRuntimeStatus.OPENED, opened.status());
    HookRuntimeLease lease = opened.lease();
    assertEquals(HookRuntimeStatus.WAITING_FOR_LIBRARY, lease.onLibraryReady(ready(session, LibraryKind.UNITY, 1)).status());
    assertEquals(HookRuntimeStatus.READY, lease.onLibraryReady(ready(session, LibraryKind.IL2CPP, 2)).status());
    assertEquals(1, factory.created.get(0).ready);
  }

  @Test public void duplicateIsIdempotentAndGenerationMismatchIsRejected() {
    GuestSessionRef session = openSession(1);
    HookRuntimeLease lease = runtime.open(session, target(), spec()).lease();
    lease.onLibraryReady(ready(session, LibraryKind.UNITY, 1));
    assertEquals(HookRuntimeStatus.DUPLICATE, lease.onLibraryReady(ready(session, LibraryKind.UNITY, 1)).status());
    GuestSessionRef newer = openSession(2);
    HookRuntimeResult stale = lease.onLibraryReady(ready(newer, LibraryKind.IL2CPP, 2));
    assertEquals(HookRuntimeStatus.REJECTED, stale.status());
    assertEquals(HookRuntimeFailureCode.STALE_GENERATION, stale.failure().code());
    assertEquals(HookRuntimeStatus.OPENED, runtime.open(newer, target(), spec()).status());
  }

  @Test public void mismatchedBuildFailsClosed() {
    GuestSessionRef session = openSession(1);
    HookRuntimeLease lease = runtime.open(session, target(), spec()).lease();
    LibraryReady bad = new LibraryReady(session, LibraryKind.UNITY, "/libunity.so", "wrong", UNITY_SHA, 0x70000000L, 1);
    HookRuntimeResult result = lease.onLibraryReady(bad);
    assertEquals(HookRuntimeStatus.REJECTED, result.status());
    assertEquals(HookRuntimeFailureCode.BUILD_MISMATCH, result.failure().code());
  }

  @Test public void mismatchedInstallIdentityFailsClosed() {
    GuestSessionRef session = openSession(1);
    EngineTargetIdentity wrong = new EngineTargetIdentity(PACKAGE_NAME, 102, "next-release",
        java.util.Collections.singletonList("sig"), ENGINE_ID, "metadata");
    HookRuntimeResult result = runtime.open(session, wrong, spec());
    assertEquals(HookRuntimeStatus.REJECTED, result.status());
    assertEquals(HookRuntimeFailureCode.PACKAGE_MISMATCH, result.failure().code());
  }


  @Test public void snapshotRejectsWrongSignerAndMetadataBeforeCreatingAdapter() {
    EngineAdapterSpec official = spec();
    GuestSessionRef session = openSession(1);
    for (EngineTargetIdentity wrong : new EngineTargetIdentity[] {
        officialTarget(official, "wrong", official.metadataSha256()),
        officialTarget(official, official.signatureSha256(), "wrong"),
        officialTarget(official, official.signatureSha256(),
            "previous-metadata")}) {
      HookRuntimeResult result = runtime.open(session, wrong, official);
      assertEquals(HookRuntimeStatus.REJECTED, result.status());
      assertEquals(HookRuntimeFailureCode.PACKAGE_MISMATCH, result.failure().code());
      assertNull(result.lease());
    }
    assertTrue(factory.created.isEmpty());
  }

  @Test public void snapshotRejectsEachLibraryDigestAndBuildIndependently() {
    EngineAdapterSpec official = spec();
    long generation = 1;
    for (LibraryKind kind : LibraryKind.values()) {
      for (boolean wrongBuild : new boolean[] {false, true}) {
        GuestSessionRef session = openSession(generation++);
        HookRuntimeLease lease = runtime.open(session, officialTarget(official,
            official.signatureSha256(), official.metadataSha256()), official).lease();
        HookRuntimeResult rejected = lease.onLibraryReady(officialLibrary(session, kind,
            wrongBuild ? "wrong" : official.buildId(kind),
            wrongBuild ? official.sha256(kind) : "wrong"));
        assertEquals(HookRuntimeStatus.REJECTED, rejected.status());
        assertEquals(wrongBuild ? HookRuntimeFailureCode.BUILD_MISMATCH
            : HookRuntimeFailureCode.ARTIFACT_MISMATCH, rejected.failure().code());
        assertEquals(0, factory.created.get(factory.created.size() - 1).ready);
        lease.close();
      }
    }
  }

  private static EngineTargetIdentity officialTarget(
      EngineAdapterSpec spec, String signature, String metadata) {
    return new EngineTargetIdentity(spec.packageName(), spec.versionCode(), spec.versionName(),
        java.util.Collections.singletonList(signature), spec.gameProfileRef(), metadata);
  }

  private static LibraryReady officialLibrary(GuestSessionRef session,
      LibraryKind kind, String buildId, String sha256) {
    return new LibraryReady(session, kind,
        kind == LibraryKind.UNITY ? "/libunity.so" : "/libil2cpp.so",
        buildId, sha256, 0x70000000L + kind.ordinal(), kind.ordinal() + 1L);
  }

  @Test public void disableStopsAdapterAndCloseInvalidatesLease() {
    GuestSessionRef session = openSession(1);
    HookRuntimeLease lease = runtime.open(session, target(), spec()).lease();
    assertEquals(HookRuntimeStatus.DISABLED, lease.disable().status());
    assertEquals(HookRuntimeStatus.DISABLED, lease.onLibraryReady(ready(session, LibraryKind.UNITY, 1)).status());
    lease.enable();
    assertEquals(HookRuntimeStatus.CLOSED, lease.close().status());
    assertEquals(HookRuntimeStatus.CLOSED, lease.onLibraryReady(ready(session, LibraryKind.UNITY, 1)).status());
    assertTrue(factory.created.get(0).stopped >= 2);
  }

  @Test public void inactiveLifecycleDoesNotConsumeInitializationBudget() {
    ActivePollBudget budget = new ActivePollBudget(2);
    budget.record(false);
    budget.record(false);
    assertEquals(2, budget.remaining());
    assertFalse(budget.exhausted());
    budget.record(true);
    assertEquals(1, budget.remaining());
    budget.record(false);
    assertFalse(budget.exhausted());
    budget.record(true);
    assertTrue(budget.exhausted());
  }
}
