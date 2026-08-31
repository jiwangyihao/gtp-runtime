package io.github.community.gtp.provider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public class DefaultProviderTransportTest {
  @Test
  public void systemAndVirtualUseDistinctBindingsAndPolicies() {
    Fixture fixture = new Fixture();
    GuestSessionRef sender = fixture.start(0, "game.one");

    ProviderLease<SystemProviderKind> system =
        fixture.transport.open(sender, ProviderTarget.system("settings")).value();
    ProviderLease<VirtualProviderKind> virtual =
        fixture.transport.open(sender, ProviderTarget.virtual("game.provider")).value();

    assertEquals("system:game.one", system.call(operation("read", "system:game.one")).value().value());
    assertEquals("virtual:game.one", virtual.call(operation("read", "virtual:game.one")).value().value());
    assertEquals(ProjectionPolicy.SYSTEM_KERNEL_CALLER, fixture.system.lastBinding.projectionPolicy());
    assertEquals(ReturnCallerPolicy.KERNEL_CALLER, fixture.system.lastBinding.returnCallerPolicy());
    assertEquals(ProjectionPolicy.VIRTUAL_SESSION_CHAIN, fixture.virtual.lastBinding.projectionPolicy());
    assertEquals(
        ReturnCallerPolicy.VERIFIED_GUEST_PRINCIPAL,
        fixture.virtual.lastBinding.returnCallerPolicy());
    assertNotEquals(
        fixture.system.lastBinding.endpoint().id(), fixture.virtual.lastBinding.endpoint().id());
  }

  @Test
  public void endingOneGuestInvalidatesOnlyItsLeases() {
    Fixture fixture = new Fixture();
    GuestSessionRef first = fixture.start(0, "game.one");
    GuestSessionRef second = fixture.start(0, "game.two");
    ProviderLease<SystemProviderKind> firstLease =
        fixture.transport.open(first, ProviderTarget.system("settings")).value();
    ProviderLease<SystemProviderKind> secondLease =
        fixture.transport.open(second, ProviderTarget.system("settings")).value();

    assertTrue(fixture.transport.endSession(first));
    assertEquals(
        CallFailure.Code.STALE_LEASE,
        firstLease.call(operation("read", "ignored")).failure().code());
    assertEquals(
        "system:game.two",
        secondLease.call(operation("read", "system:game.two")).value().value());
  }

  @Test
  public void samePackageProcessesHaveIndependentGenerationsAndLeases() {
    Fixture fixture = new Fixture();
    GuestSessionRef main = fixture.sessions.start(0, "game.one", "game.one").value();
    GuestSessionRef remote = fixture.sessions.start(0, "game.one", "game.one:remote").value();
    ProviderLease<VirtualProviderKind> mainLease =
        fixture.transport.open(main, ProviderTarget.virtual("game.provider")).value();
    ProviderLease<VirtualProviderKind> remoteLease =
        fixture.transport.open(remote, ProviderTarget.virtual("game.provider")).value();

    assertNotEquals(main.processGeneration(), remote.processGeneration());
    assertTrue(fixture.transport.endSession(main));
    assertEquals(
        CallFailure.Code.STALE_LEASE,
        mainLease.call(operation("read", "ignored")).failure().code());
    assertEquals(
        "remote",
        remoteLease.call(operation("read", "remote")).value().value());
  }

  @Test
  public void replacementSessionCannotReuseOldLease() {
    Fixture fixture = new Fixture();
    GuestSessionRef first = fixture.start(0, "game.one");
    ProviderLease<VirtualProviderKind> oldLease =
        fixture.transport.open(first, ProviderTarget.virtual("game.provider")).value();
    fixture.transport.endSession(first);
    GuestSessionRef replacement = fixture.start(0, "game.one");

    assertNotEquals(first.processGeneration(), replacement.processGeneration());
    assertEquals(
        CallFailure.Code.STALE_LEASE,
        oldLease.call(operation("read", "ignored")).failure().code());
    assertTrue(
        fixture.transport.open(replacement, ProviderTarget.virtual("game.provider")).isSuccess());
  }

  @Test
  public void transportDeathAndProviderRestartAreStructuredFailures() {
    Fixture fixture = new Fixture();
    GuestSessionRef sender = fixture.start(0, "game.one");
    ProviderLease<VirtualProviderKind> deadLease =
        fixture.transport.open(sender, ProviderTarget.virtual("game.provider")).value();
    ProviderBinding deadBinding = fixture.virtual.lastBinding;
    fixture.virtual.endpointFor(deadBinding).die();

    assertEquals(
        CallFailure.Code.TRANSPORT_DEAD,
        deadLease.call(operation("read", "ignored")).failure().code());

    ProviderLease<VirtualProviderKind> restartedLease =
        fixture.transport.open(sender, ProviderTarget.virtual("game.provider")).value();
    fixture.virtual.restart("game.provider");
    assertEquals(
        CallFailure.Code.PROVIDER_RESTARTED,
        restartedLease.call(operation("read", "ignored")).failure().code());
    assertTrue(
        fixture.transport.open(sender, ProviderTarget.virtual("game.provider")).isSuccess());
  }

  @Test
  public void nonIdempotentPossibleDeliveryIsNeverReportedAsSafeFailure() {
    Fixture fixture = new Fixture();
    GuestSessionRef sender = fixture.start(0, "game.one");
    ProviderLease<SystemProviderKind> lease =
        fixture.transport.open(sender, ProviderTarget.system("settings")).value();
    fixture.system.nextFailure =
        new AdapterFailure(
            CallFailure.Code.REMOTE_ERROR,
            DeliveryPhase.POSSIBLY_DELIVERED,
            "binder died after transact",
            null);

    ProviderOutcome<ProviderReply<String>, CallFailure> result =
        lease.call(operation("write", "unused", DeliverySemantics.NON_IDEMPOTENT, 0));
    assertFalse(result.isSuccess());
    assertEquals(CallFailure.Code.INDETERMINATE_DELIVERY, result.failure().code());
    assertEquals(DeliveryPhase.POSSIBLY_DELIVERED, result.failure().phase());
  }

  @Test
  public void closeIsIdempotentAndRejectsNewCalls() {
    Fixture fixture = new Fixture();
    ProviderLease<SystemProviderKind> lease =
        fixture.transport
            .open(fixture.start(0, "game.one"), ProviderTarget.system("settings"))
            .value();

    assertTrue(lease.close().isSuccess());
    assertTrue(lease.close().isSuccess());
    assertEquals(
        CallFailure.Code.CLOSED, lease.call(operation("read", "ignored")).failure().code());
  }

  @Test
  public void concurrentCallsKeepUniqueIdsAndExplicitLineage() throws Exception {
    Fixture fixture = new Fixture();
    ProviderLease<VirtualProviderKind> lease =
        fixture.transport
            .open(fixture.start(0, "game.one"), ProviderTarget.virtual("game.provider"))
            .value();
    int count = 32;
    ExecutorService executor = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    List<ProviderReply<String>> replies = java.util.Collections.synchronizedList(new ArrayList<>());
    for (int i = 0; i < count; i++) {
      final int value = i;
      executor.execute(
          () -> {
            try {
              start.await();
              replies.add(
                  lease.call(operation("read", "value-" + value, DeliverySemantics.IDEMPOTENT, 77))
                      .value());
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
    }
    start.countDown();
    executor.shutdown();
    assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    assertEquals(count, replies.size());
    assertEquals(count, replies.stream().map(ProviderReply::callId).distinct().count());
    assertTrue(fixture.virtual.allParentsAre(77));
  }

  private static TestOperation operation(String name, String reply) {
    return operation(name, reply, DeliverySemantics.IDEMPOTENT, 0);
  }

  private static TestOperation operation(
      String name, String reply, DeliverySemantics semantics, long parentCallId) {
    return new TestOperation(name, reply, semantics, parentCallId);
  }

  private static final class TestOperation implements ProviderOperation<String> {
    final String name;
    final String reply;
    final DeliverySemantics semantics;
    final long parentCallId;

    TestOperation(
        String name, String reply, DeliverySemantics semantics, long parentCallId) {
      this.name = name;
      this.reply = reply;
      this.semantics = semantics;
      this.parentCallId = parentCallId;
    }

    @Override public String name() { return name; }
    @Override public DeliverySemantics deliverySemantics() { return semantics; }
    @Override public long parentCallId() { return parentCallId; }
  }

  private static final class Fixture {
    final GuestSessionRegistry sessions = new GuestSessionRegistry();
    final FakeAdapter<SystemProviderKind> system =
        new FakeAdapter<>(SystemProviderKind.INSTANCE, 2000, 3000);
    final FakeAdapter<VirtualProviderKind> virtual =
        new FakeAdapter<>(VirtualProviderKind.INSTANCE, 2000, 4000);
    final DefaultProviderTransport transport =
        new DefaultProviderTransport(sessions, system, virtual);

    GuestSessionRef start(int userId, String packageName) {
      return sessions.start(userId, packageName).value();
    }
  }

  private static final class FakeAdapter<K extends ProviderKind> implements ProviderAdapter<K> {
    final K kind;
    final int senderUid;
    final int receiverUid;
    final AtomicLong transportGeneration = new AtomicLong();
    final java.util.Map<String, AtomicLong> providerGenerations = new java.util.HashMap<>();
    final java.util.Map<ProviderBinding, FakeEndpoint> endpoints =
        new IdentityHashMapCompat<>();
    final List<Long> parents = java.util.Collections.synchronizedList(new ArrayList<>());
    volatile ProviderBinding lastBinding;
    volatile AdapterFailure nextFailure;

    FakeAdapter(K kind, int senderUid, int receiverUid) {
      this.kind = kind;
      this.senderUid = senderUid;
      this.receiverUid = receiverUid;
    }

    @Override public K kind() { return kind; }

    @Override
    public synchronized ProviderOutcome<ProviderBinding, OpenFailure> open(
        GuestSessionRef sender, ProviderTarget<K> target) {
      long providerGeneration =
          providerGenerations.computeIfAbsent(target.authority(), ignored -> new AtomicLong(1)).get();
      long transport = transportGeneration.incrementAndGet();
      FakeEndpoint endpoint = new FakeEndpoint(kind.id() + '-' + target.authority() + '-' + transport);
      ProviderBinding binding =
          new ProviderBinding(
              target,
              sender,
              new KernelIdentity(senderUid, 101),
              new KernelIdentity(receiverUid, 202),
              providerGeneration,
              transport,
              kind == SystemProviderKind.INSTANCE
                  ? ProjectionPolicy.SYSTEM_KERNEL_CALLER
                  : ProjectionPolicy.VIRTUAL_SESSION_CHAIN,
              kind == SystemProviderKind.INSTANCE
                  ? ReturnCallerPolicy.KERNEL_CALLER
                  : ReturnCallerPolicy.VERIFIED_GUEST_PRINCIPAL,
              endpoint);
      endpoints.put(binding, endpoint);
      lastBinding = binding;
      return ProviderOutcome.success(binding);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> ProviderOutcome<R, AdapterFailure> call(ProviderInvocation<R> invocation) {
      parents.add(invocation.parentCallId());
      AdapterFailure failure = nextFailure;
      nextFailure = null;
      if (failure != null) return ProviderOutcome.failure(failure);
      TestOperation operation = (TestOperation) invocation.operation();
      return ProviderOutcome.success((R) operation.reply);
    }

    @Override
    public ProviderOutcome<Void, AdapterFailure> close(ProviderBinding binding) {
      return ProviderOutcome.success(null);
    }

    @Override
    public synchronized BindingStatus status(ProviderBinding binding) {
      FakeEndpoint endpoint = endpoints.get(binding);
      if (endpoint == null || !endpoint.isAlive()) return BindingStatus.TRANSPORT_DEAD;
      long current = providerGenerations.get(binding.target().authority()).get();
      return current == binding.providerGeneration()
          ? BindingStatus.CURRENT
          : BindingStatus.PROVIDER_RESTARTED;
    }

    synchronized FakeEndpoint endpointFor(ProviderBinding binding) {
      return endpoints.get(binding);
    }

    synchronized void restart(String authority) {
      providerGenerations.get(authority).incrementAndGet();
    }

    boolean allParentsAre(long expected) {
      synchronized (parents) {
        return parents.stream().allMatch(value -> value == expected);
      }
    }
  }

  private static final class FakeEndpoint implements TransportEndpoint {
    final String id;
    final AtomicBoolean alive = new AtomicBoolean(true);
    final List<Runnable> callbacks = new ArrayList<>();

    FakeEndpoint(String id) { this.id = id; }
    @Override public String id() { return id; }
    @Override public boolean isAlive() { return alive.get(); }
    @Override public synchronized void linkToDeath(Runnable callback) { callbacks.add(callback); }
    @Override public synchronized void unlinkToDeath(Runnable callback) { callbacks.remove(callback); }

    void die() {
      List<Runnable> snapshot;
      synchronized (this) {
        if (!alive.compareAndSet(true, false)) return;
        snapshot = new ArrayList<>(callbacks);
      }
      for (Runnable callback : snapshot) callback.run();
    }
  }

  private static final class IdentityHashMapCompat<K, V> extends java.util.IdentityHashMap<K, V> {}
}
