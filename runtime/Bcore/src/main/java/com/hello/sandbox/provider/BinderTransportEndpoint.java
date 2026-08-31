package com.hello.sandbox.provider;

import android.os.IBinder;
import android.os.RemoteException;
import io.github.community.gtp.provider.TransportEndpoint;
import java.util.IdentityHashMap;
import java.util.Map;

/** Binder-backed endpoint owned by the Android Provider adapter. */
final class BinderTransportEndpoint implements TransportEndpoint {
  private final IBinder binder;
  private final String id;
  private final Map<Runnable, IBinder.DeathRecipient> recipients = new IdentityHashMap<>();

  BinderTransportEndpoint(IBinder binder, String id) {
    if (binder == null) throw new IllegalArgumentException("binder must not be null");
    this.binder = binder;
    this.id = id;
  }

  IBinder binder() {
    return binder;
  }

  @Override
  public String id() {
    return id;
  }

  @Override
  public boolean isAlive() {
    return binder.isBinderAlive();
  }

  @Override
  public synchronized void linkToDeath(Runnable callback) {
    if (recipients.containsKey(callback)) return;
    IBinder.DeathRecipient recipient = callback::run;
    try {
      binder.linkToDeath(recipient, 0);
      recipients.put(callback, recipient);
    } catch (RemoteException e) {
      callback.run();
    }
  }

  @Override
  public synchronized void unlinkToDeath(Runnable callback) {
    IBinder.DeathRecipient recipient = recipients.remove(callback);
    if (recipient != null) binder.unlinkToDeath(recipient, 0);
  }
}
