package com.hello.sandbox.provider;

import android.os.IInterface;
import android.os.Process;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.runtime.AndroidGuestSessionRuntime;
import com.hello.sandbox.utils.compat.ContextCompat;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import io.github.community.gtp.provider.KernelIdentity;
import io.github.community.gtp.provider.ProjectionPolicy;
import io.github.community.gtp.provider.ProviderBinding;
import io.github.community.gtp.provider.ReturnCallerPolicy;
import io.github.community.gtp.provider.SystemProviderKind;
import io.github.community.gtp.provider.VirtualProviderKind;

final class AndroidProviderLeaseRuntime {
  private static final GuestSessionRegistry SESSIONS = AndroidGuestSessionRuntime.registry();
  private static final SystemAdapter SYSTEM = new SystemAdapter();
  private static final VirtualAdapter VIRTUAL = new VirtualAdapter();
  private static final io.github.community.gtp.provider.DefaultProviderTransport TRANSPORT =
      new io.github.community.gtp.provider.DefaultProviderTransport(SESSIONS, SYSTEM, VIRTUAL);
  private AndroidProviderLeaseRuntime() {}

  static synchronized GuestSessionRef requireSession() {
    return AndroidGuestSessionRuntime.requireSession();
  }

  static synchronized void endCurrentSession() {
    GuestSessionRef session = AndroidGuestSessionRuntime.currentSession();
    if (session != null) {
      TRANSPORT.endSession(session);
      AndroidGuestSessionRuntime.clear(session);
    }
  }

  static io.github.community.gtp.provider.ProviderTransport transport() {
    return TRANSPORT;
  }

  static void registerSystem(String authority, IInterface provider) {
    SYSTEM.register(authority, provider, provider.asBinder());
  }

  static void registerVirtual(String authority, IInterface provider) {
    VIRTUAL.register(authority, provider, provider.asBinder());
  }

  private static final class SystemAdapter extends AndroidProviderAdapter<SystemProviderKind> {
    SystemAdapter() {
      super(
          SystemProviderKind.INSTANCE,
          ProjectionPolicy.SYSTEM_KERNEL_CALLER,
          ReturnCallerPolicy.KERNEL_CALLER);
    }

    @Override
    protected KernelIdentity receiverIdentity(RouteView route) {
      return carrierIdentity();
    }

    @Override
    protected void projectArguments(ProviderBinding binding, Object[] arguments) {
      ContextCompat.projectProviderArguments(
          arguments,
          SandBoxCore.getHostPkg(),
          SandBoxCore.getHostUid(),
          Process.myPid(),
          null);
    }
  }

  private static final class VirtualAdapter extends AndroidProviderAdapter<VirtualProviderKind> {
    VirtualAdapter() {
      super(
          VirtualProviderKind.INSTANCE,
          ProjectionPolicy.VIRTUAL_SESSION_CHAIN,
          ReturnCallerPolicy.VERIFIED_GUEST_PRINCIPAL);
    }

    @Override
    protected KernelIdentity receiverIdentity(RouteView route) {
      return carrierIdentity();
    }

    @Override
    protected void projectArguments(ProviderBinding binding, Object[] arguments) {
      ContextCompat.projectProviderArguments(
          arguments,
          SandBoxCore.getHostPkg(),
          SandBoxCore.getHostUid(),
          Process.myPid(),
          binding.sender());
    }
  }
}
