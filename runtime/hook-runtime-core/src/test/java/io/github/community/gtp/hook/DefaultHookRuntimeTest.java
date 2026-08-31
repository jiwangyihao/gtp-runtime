package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class DefaultHookRuntimeTest {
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
    return new EngineAdapterSpec("jp.gree_ent.mushoku", 828343, "1.0.8", "mushoku-v828343-d3", "sig", "metadata", UNITY_BUILD, UNITY_SHA, IL2CPP_BUILD, IL2CPP_SHA);
  }

  private EngineTargetIdentity target() {
    return new EngineTargetIdentity("jp.gree_ent.mushoku", 828343, "1.0.8", java.util.Collections.singletonList("sig"), "mushoku-v828343-d3", "metadata");
  }

  private GuestSessionRef openSession(long generation) {
    return sessions.startWithGeneration(0, "jp.gree_ent.mushoku", "jp.gree_ent.mushoku", generation).value();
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
    EngineTargetIdentity wrong = new EngineTargetIdentity("jp.gree_ent.mushoku", 828344, "1.0.9", java.util.Collections.singletonList("sig"), "mushoku@1.0.8", "metadata");
    HookRuntimeResult result = runtime.open(session, wrong, spec());
    assertEquals(HookRuntimeStatus.REJECTED, result.status());
    assertEquals(HookRuntimeFailureCode.PACKAGE_MISMATCH, result.failure().code());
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
