package com.hello.sandbox.provider;

import android.os.IInterface;
import com.hello.sandbox.fake.hook.ClassInvocationStub;
import io.github.community.gtp.provider.CallFailure;
import io.github.community.gtp.provider.DeliverySemantics;
import io.github.community.gtp.provider.ProviderKind;
import io.github.community.gtp.provider.ProviderLease;
import io.github.community.gtp.provider.ProviderOutcome;
import io.github.community.gtp.provider.ProviderReply;
import io.github.community.gtp.provider.ProviderTarget;
import java.lang.reflect.Method;

abstract class LeaseContentProviderStub<K extends ProviderKind> extends ClassInvocationStub {
  private final ProviderTarget<K> target;
  private IInterface base;
  private ProviderLease<K> lease;

  LeaseContentProviderStub(ProviderTarget<K> target) {
    this.target = target;
  }

  public IInterface wrapper(IInterface provider) {
    if (provider == null) throw new IllegalArgumentException("provider must not be null");
    base = provider;
    register(target.authority(), provider);
    ProviderOutcome<ProviderLease<K>, io.github.community.gtp.provider.OpenFailure> opened =
        AndroidProviderLeaseRuntime.transport().open(
            AndroidProviderLeaseRuntime.requireSession(), target);
    if (!opened.isSuccess()) {
      throw new IllegalStateException(opened.failure().toString(), opened.failure().cause());
    }
    lease = opened.value();
    injectHook();
    return (IInterface) getProxyInvocation();
  }

  @Override
  protected Object getWho() {
    return base;
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {}

  @Override
  protected void onBindMethod() {}

  @Override
  public boolean isBadEnv() {
    return false;
  }

  @Override
  public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
    if ("asBinder".equals(method.getName())) return base.asBinder();
    AndroidProviderRequest request =
        new AndroidProviderRequest(base, method, args, semantics(method.getName()));
    ProviderOutcome<ProviderReply<Object>, CallFailure> result = lease.call(request);
    if (result.isSuccess()) return result.value().value();
    CallFailure failure = result.failure();
    if (failure.cause() != null) throw failure.cause();
    throw new IllegalStateException(failure.toString());
  }

  protected abstract void register(String authority, IInterface provider);

  private static DeliverySemantics semantics(String methodName) {
    if ("query".equals(methodName)
        || "getType".equals(methodName)
        || "getTypeAsync".equals(methodName)
        || "getTypeAnonymousAsync".equals(methodName)
        || "openFile".equals(methodName)
        || "openAssetFile".equals(methodName)
        || "openTypedAssetFile".equals(methodName)
        || "getStreamTypes".equals(methodName)
        || "canonicalize".equals(methodName)
        || "uncanonicalize".equals(methodName)
        || "refresh".equals(methodName)
        || "checkUriPermission".equals(methodName)
        || "createCancellationSignal".equals(methodName)) {
      return DeliverySemantics.IDEMPOTENT;
    }
    return DeliverySemantics.NON_IDEMPOTENT;
  }
}
