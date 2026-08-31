package com.hello.sandbox.provider;

import android.os.IBinder;
import android.os.Process;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import io.github.community.gtp.provider.AdapterFailure;
import io.github.community.gtp.provider.BindingStatus;
import io.github.community.gtp.provider.DeliveryPhase;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.KernelIdentity;
import io.github.community.gtp.provider.OpenFailure;
import io.github.community.gtp.provider.ProjectionPolicy;
import io.github.community.gtp.provider.ProviderAdapter;
import io.github.community.gtp.provider.ProviderBinding;
import io.github.community.gtp.provider.ProviderInvocation;
import io.github.community.gtp.provider.ProviderKind;
import io.github.community.gtp.provider.ProviderOutcome;
import io.github.community.gtp.provider.ProviderRequest;
import io.github.community.gtp.provider.ProviderTarget;
import io.github.community.gtp.provider.ReturnCallerPolicy;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

abstract class AndroidProviderAdapter<K extends ProviderKind> implements ProviderAdapter<K> {
  protected static final class RouteView {
    final Object provider;
    final BinderTransportEndpoint endpoint;
    final long providerGeneration;

    RouteView(Object provider, BinderTransportEndpoint endpoint, long providerGeneration) {
      this.provider = provider;
      this.endpoint = endpoint;
      this.providerGeneration = providerGeneration;
    }
  }

  private final K kind;
  private final ProjectionPolicy projectionPolicy;
  private final ReturnCallerPolicy returnCallerPolicy;
  private final Map<String, RouteView> routes = new HashMap<>();
  private final AtomicLong providerGenerations = new AtomicLong();
  private final AtomicLong transportGenerations = new AtomicLong();

  AndroidProviderAdapter(
      K kind, ProjectionPolicy projectionPolicy, ReturnCallerPolicy returnCallerPolicy) {
    this.kind = kind;
    this.projectionPolicy = projectionPolicy;
    this.returnCallerPolicy = returnCallerPolicy;
  }

  synchronized void register(String authority, Object provider, IBinder binder) {
    RouteView previous = routes.get(authority);
    if (previous != null && previous.endpoint.binder() == binder && binder.isBinderAlive()) return;
    routes.put(
        authority,
        new RouteView(
            provider,
            new BinderTransportEndpoint(binder, kind.id() + ':' + authority),
            providerGenerations.incrementAndGet()));
  }

  @Override
  public K kind() {
    return kind;
  }

  @Override
  public synchronized ProviderOutcome<ProviderBinding, OpenFailure> open(
      GuestSessionRef sender, ProviderTarget<K> target) {
    RouteView route = routes.get(target.authority());
    if (route == null) {
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.UNKNOWN_AUTHORITY,
              target.authority(),
              "provider route is not registered",
              null));
    }
    if (!route.endpoint.isAlive()) {
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.ENDPOINT_UNAVAILABLE,
              target.authority(),
              "provider binder is dead",
              null));
    }
    return ProviderOutcome.success(
        new ProviderBinding(
            target,
            sender,
            new KernelIdentity(Process.myUid(), Process.myPid()),
            receiverIdentity(route),
            route.providerGeneration,
            transportGenerations.incrementAndGet(),
            projectionPolicy,
            returnCallerPolicy,
            route.endpoint));
  }

  @Override
  public <R> ProviderOutcome<R, AdapterFailure> call(ProviderInvocation<R> invocation) {
    if (!(invocation.operation() instanceof ProviderRequest)) {
      return failure("unsupported provider operation", null, DeliveryPhase.NOT_SENT);
    }
    Object raw = ((ProviderRequest<?>) invocation.operation()).payload();
    if (!(raw instanceof AndroidProviderRequest.Payload)) {
      return failure("unsupported provider payload", null, DeliveryPhase.NOT_SENT);
    }
    AndroidProviderRequest.Payload payload = (AndroidProviderRequest.Payload) raw;
    try {
      projectArguments(invocation.binding(), payload.arguments);
      @SuppressWarnings("unchecked")
      R value = (R) payload.method.invoke(payload.receiver, payload.arguments);
      return ProviderOutcome.success(value);
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause() == null ? e : e.getCause();
      return failure("provider call failed", cause, DeliveryPhase.POSSIBLY_DELIVERED);
    } catch (Throwable e) {
      return failure("provider call failed before transact", e, DeliveryPhase.NOT_SENT);
    }
  }

  @Override
  public ProviderOutcome<Void, AdapterFailure> close(ProviderBinding binding) {
    return ProviderOutcome.success(null);
  }

  @Override
  public synchronized BindingStatus status(ProviderBinding binding) {
    RouteView route = routes.get(binding.target().authority());
    if (route == null || !route.endpoint.isAlive()) return BindingStatus.TRANSPORT_DEAD;
    if (route.providerGeneration != binding.providerGeneration()
        || route.endpoint != binding.endpoint()) {
      return BindingStatus.PROVIDER_RESTARTED;
    }
    return BindingStatus.CURRENT;
  }

  protected KernelIdentity carrierIdentity() {
    return new KernelIdentity(SandBoxCore.getHostUid(), Process.myPid());
  }

  protected KernelIdentity guestIdentity() {
    return new KernelIdentity(BActivityThread.getBUid(), Process.myPid());
  }

  protected abstract KernelIdentity receiverIdentity(RouteView route);

  protected abstract void projectArguments(ProviderBinding binding, Object[] arguments);

  private <R> ProviderOutcome<R, AdapterFailure> failure(
      String message, Throwable cause, DeliveryPhase phase) {
    return ProviderOutcome.failure(
        new AdapterFailure(
            cause instanceof SecurityException
                ? io.github.community.gtp.provider.CallFailure.Code.SECURITY_REJECTED
                : io.github.community.gtp.provider.CallFailure.Code.REMOTE_ERROR,
            phase,
            message,
            cause));
  }
}
