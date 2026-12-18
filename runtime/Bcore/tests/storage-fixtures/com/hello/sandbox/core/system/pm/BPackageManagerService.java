package com.hello.sandbox.core.system.pm;

import com.hello.sandbox.core.system.user.BUserManagerService;
import java.util.HashSet;
import java.util.Set;

/** Storage-only backend double. Never compiled by the actual-PM integration target. */
public final class BPackageManagerService {
  private static final BPackageManagerService INSTANCE = new BPackageManagerService();
  private final Object lock = new Object();
  public final Set<Integer> residues = new HashSet<>();
  public int cleanups;
  public Runnable onCleanup;
  public static BPackageManagerService get() { return INSTANCE; }
  public Object getInstallLock() { return lock; }
  public boolean hasUserPackages(int id) { return residues.contains(id); }
  public void invalidateUserQueryState(int id) {}
  public void cleanupDeletedUser(int id, long generation) {
    if (!Thread.holdsLock(lock)
        || !BUserManagerService.get().matchesPendingUserDeletion(id, generation)) {
      throw new SecurityException("cleanup without committed matching receipt");
    }
    cleanups++;
    if (onCleanup != null) onCleanup.run();
    residues.remove(id);
  }
  public void reset() { residues.clear(); cleanups = 0; onCleanup = null; }
}
