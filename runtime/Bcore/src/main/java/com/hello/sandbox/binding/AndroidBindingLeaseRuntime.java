package com.hello.sandbox.binding;

import android.os.Binder;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.proxy.record.ProxyServiceRecord;
import io.github.community.gtp.binding.BindingLease;
import io.github.community.gtp.provider.GuestSessionRegistry;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.KernelIdentity;
import io.github.community.gtp.provider.ProviderOutcome;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns the exact service-binding identity scope for the current Binder transaction. */
public final class AndroidBindingLeaseRuntime {
  private static final ThreadLocal<BindingLease.Scope> CURRENT = new ThreadLocal<>();

  private AndroidBindingLeaseRuntime() {}

  public static BindingLeaseBinder wrap(ProxyServiceRecord record, android.os.IBinder delegate) {
    if (record == null || record.mServiceInfo == null || delegate == null) {
      throw new IllegalArgumentException(
          "binding record, service info and delegate must not be null");
    }
    if (BActivityThread.getAppConfig() == null
        || record.mTargetGeneration != BActivityThread.getAppConfig().processGeneration) {
      throw new SecurityException("target process generation mismatch");
    }
    GuestSessionRegistry registry =
        com.hello.sandbox.runtime.AndroidGuestSessionRuntime.registry();
    ProviderOutcome<GuestSessionRef, io.github.community.gtp.provider.SessionFailure> imported =
        registry.startWithGeneration(
            record.mSenderUserId,
            record.mSenderPackageName,
            record.mSenderProcessName,
            record.mSenderGeneration);
    if (!imported.isSuccess()) {
      throw new SecurityException(imported.failure().toString());
    }
    GuestSessionRef sender = imported.value();
    AtomicBoolean alive = new AtomicBoolean(true);
    BindingLease lease =
        new BindingLease(
            registry,
            sender,
            record.mServiceInfo.packageName,
            record.mServiceInfo.name,
            new KernelIdentity(record.mSenderKernelUid, record.mSenderKernelPid),
            record.mTargetGeneration,
            alive);
    if (record.mSenderProcessToken != null) {
      try {
        record.mSenderProcessToken.linkToDeath(
            () -> {
              alive.set(false);
              lease.close();
              registry.end(sender);
            },
            0);
      } catch (android.os.RemoteException error) {
        alive.set(false);
        lease.close();
        registry.end(sender);
      }
    }
    return new BindingLeaseBinder(delegate, lease, alive);
  }

  public static BindingLease.Scope enter(BindingLease lease) {
    if (CURRENT.get() != null) throw new IllegalStateException("nested binding scope");
    if (BActivityThread.getAppConfig() == null
        || BActivityThread.getAppConfig().processGeneration != lease.targetGeneration()) {
      throw new SecurityException("target process generation mismatch");
    }
    int callerPid = Binder.getCallingPid();
    ProviderOutcome<BindingLease.Scope, io.github.community.gtp.binding.BindingFailure> result =
        lease.enter(
            new KernelIdentity(
                Binder.getCallingUid(),
                callerPid == 0 ? KernelIdentity.INVALID_PID : callerPid));
    if (!result.isSuccess()) throw new SecurityException(result.failure().toString());
    BindingLease.Scope scope = result.value();
    CURRENT.set(scope);
    return scope;
  }

  public static void exit(BindingLease.Scope scope) {
    if (CURRENT.get() != scope) throw new IllegalStateException("binding scope mismatch");
    CURRENT.remove();
    scope.close();
  }

  /** Returns the actual Binder caller UID only for the sender package bound to this transaction. */
  public static int projectedPackageUid(String packageName, int normalVirtualUid) {
    BindingLease.Scope scope = CURRENT.get();
    if (scope == null || !scope.sender().packageName().equals(packageName)) return normalVirtualUid;
    return scope.actualCaller().uid();
  }

  public static GuestSessionRef currentSender() {
    BindingLease.Scope scope = CURRENT.get();
    return scope == null ? null : scope.sender();
  }

  public static int currentCallerUid() {
    BindingLease.Scope scope = CURRENT.get();
    return scope == null ? -1 : scope.actualCaller().uid();
  }

  public static String currentSenderPackage() {
    BindingLease.Scope scope = CURRENT.get();
    return scope == null ? null : scope.sender().packageName();
  }
}
