package com.hello.sandbox.binding;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import io.github.community.gtp.binding.BindingLease;
import java.io.FileDescriptor;
import java.util.concurrent.atomic.AtomicBoolean;

/** Binder transport owned by one Service BindingLease. */
public final class BindingLeaseBinder extends Binder {
  private final IBinder delegate;
  private final BindingLease lease;
  private final AtomicBoolean alive;

  public BindingLeaseBinder(IBinder delegate, BindingLease lease, AtomicBoolean alive) {
    if (delegate == null || lease == null || alive == null) {
      throw new IllegalArgumentException("binding wrapper fields must not be null");
    }
    this.delegate = delegate;
    this.lease = lease;
    this.alive = alive;
    try {
      delegate.linkToDeath(() -> {
        alive.set(false);
        lease.close();
      }, 0);
    } catch (RemoteException error) {
      if (!delegate.isBinderAlive()) {
        alive.set(false);
        lease.close();
      }
    }
  }

  public void close() {
    alive.set(false);
    lease.close();
  }

  @Override public String getInterfaceDescriptor() {
    try {
      return delegate.getInterfaceDescriptor();
    } catch (RemoteException error) {
      throw new RuntimeException(error);
    }
  }

  @Override public boolean pingBinder() { return delegate.pingBinder(); }
  @Override public boolean isBinderAlive() { return alive.get() && delegate.isBinderAlive(); }
  @Override public IInterface queryLocalInterface(String descriptor) { return null; }
  @Override public void dump(FileDescriptor fd, String[] args) {
    try {
      delegate.dump(fd, args);
    } catch (RemoteException error) {
      throw new RuntimeException(error);
    }
  }
  @Override public void dumpAsync(FileDescriptor fd, String[] args) {
    try {
      delegate.dumpAsync(fd, args);
    } catch (RemoteException error) {
      throw new RuntimeException(error);
    }
  }

  @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
      throws RemoteException {
    BindingLease.Scope scope = AndroidBindingLeaseRuntime.enter(lease);
    try {
      return delegate.transact(code, data, reply, flags);
    } finally {
      AndroidBindingLeaseRuntime.exit(scope);
    }
  }
}
