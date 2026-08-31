package com.hello.sandbox.provider;

import android.os.IInterface;
import io.github.community.gtp.provider.ProviderTarget;
import io.github.community.gtp.provider.VirtualProviderKind;

public final class VirtualLeaseProviderStub extends LeaseContentProviderStub<VirtualProviderKind> {
  public VirtualLeaseProviderStub(String authority) {
    super(ProviderTarget.virtual(authority));
  }

  @Override
  protected void register(String authority, IInterface provider) {
    AndroidProviderLeaseRuntime.registerVirtual(authority, provider);
  }
}
