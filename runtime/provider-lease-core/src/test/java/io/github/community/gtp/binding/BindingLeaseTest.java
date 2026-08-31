package io.github.community.gtp.binding;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import io.github.community.gtp.provider.KernelIdentity;
import io.github.community.gtp.provider.ProviderOutcome;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public final class BindingLeaseTest {
  @Test public void matchingKernelCallerEntersBoundSenderScope() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();
    BindingLease lease = lease(sessions, sender, new AtomicBoolean(true));

    ProviderOutcome<BindingLease.Scope, BindingFailure> entered =
        lease.enter(new KernelIdentity(10400, 200));
    assertTrue(entered.isSuccess());
    assertEquals("game", entered.value().sender().packageName());
    entered.value().close();
  }

  @Test public void onewayCallerWithUnavailablePidUsesVerifiedUid() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();

    ProviderOutcome<BindingLease.Scope, BindingFailure> entered =
        lease(sessions, sender, new AtomicBoolean(true))
            .enter(new KernelIdentity(10400, KernelIdentity.INVALID_PID));

    assertTrue(entered.isSuccess());
    assertEquals(KernelIdentity.INVALID_PID, entered.value().actualCaller().pid());
  }

  @Test public void synchronousCallerWithWrongPidIsRejected() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();

    ProviderOutcome<BindingLease.Scope, BindingFailure> entered =
        lease(sessions, sender, new AtomicBoolean(true))
            .enter(new KernelIdentity(10400, 201));

    assertFalse(entered.isSuccess());
    assertEquals(BindingFailure.Code.KERNEL_IDENTITY_MISMATCH, entered.failure().code());
  }

  @Test public void kernelMismatchIsRejected() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();
    ProviderOutcome<BindingLease.Scope, BindingFailure> entered =
        lease(sessions, sender, new AtomicBoolean(true))
            .enter(new KernelIdentity(10401, 200));
    assertFalse(entered.isSuccess());
    assertEquals(BindingFailure.Code.KERNEL_IDENTITY_MISMATCH, entered.failure().code());
  }

  @Test public void staleGenerationCannotEnter() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();
    BindingLease lease = lease(sessions, sender, new AtomicBoolean(true));
    sessions.startWithGeneration(0, "game", "game", 5);

    assertEquals(
        BindingFailure.Code.INVALID_SESSION,
        lease.enter(new KernelIdentity(10400, 200)).failure().code());
  }

  @Test public void deathAndCloseAreStructured() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef sender = sessions.startWithGeneration(0, "game", "game", 4).value();
    AtomicBoolean alive = new AtomicBoolean(true);
    BindingLease lease = lease(sessions, sender, alive);
    alive.set(false);
    assertEquals(
        BindingFailure.Code.TRANSPORT_DEAD,
        lease.enter(new KernelIdentity(10400, 200)).failure().code());
    alive.set(true);
    lease.close();
    assertEquals(
        BindingFailure.Code.CLOSED,
        lease.enter(new KernelIdentity(10400, 200)).failure().code());
  }

  @Test public void closingOneSameGenerationLeaseDoesNotInvalidateSibling() {
    GuestSessionRegistry sessions = new GuestSessionRegistry();
    GuestSessionRef firstSender =
        sessions.startWithGeneration(0, "game", "game", 4).value();
    GuestSessionRef secondSender =
        sessions.startWithGeneration(0, "game", "game", 4).value();
    BindingLease first = lease(sessions, firstSender, new AtomicBoolean(true));
    BindingLease second = lease(sessions, secondSender, new AtomicBoolean(true));

    first.close();

    assertEquals(
        BindingFailure.Code.CLOSED,
        first.enter(new KernelIdentity(10400, 200)).failure().code());
    ProviderOutcome<BindingLease.Scope, BindingFailure> entered =
        second.enter(new KernelIdentity(10400, 200));
    assertTrue(entered.isSuccess());
    entered.value().close();
  }

  private static BindingLease lease(
      GuestSessionRegistry sessions, GuestSessionRef sender, AtomicBoolean alive) {
    return new BindingLease(
        sessions,
        sender,
        "com.android.vending",
        "LicensingService",
        new KernelIdentity(10400, 200),
        9,
        alive);
  }
}
