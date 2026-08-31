package com.hello.sandbox.provider;

import android.os.IInterface;
import io.github.community.gtp.provider.ProviderTarget;
import io.github.community.gtp.provider.SystemProviderKind;

public final class SystemLeaseProviderStub extends LeaseContentProviderStub<SystemProviderKind> {
  public SystemLeaseProviderStub(String authority) {
    super(ProviderTarget.system(authority));
  }

  @Override
  protected void register(String authority, IInterface provider) {
    AndroidProviderLeaseRuntime.registerSystem(authority, provider);
  }
}
