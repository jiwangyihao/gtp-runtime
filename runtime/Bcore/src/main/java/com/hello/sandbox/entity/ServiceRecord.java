package com.hello.sandbox.entity;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;
import com.hello.sandbox.binding.BindingLeaseBinder;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Created by Milk on 4/7/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class ServiceRecord {
  private Service mService;
  private Map<Intent.FilterComparison, BoundInfo> mBounds = new HashMap<>();
  private boolean rebind;
  private int mStartId;

  public class BoundInfo {
    private IBinder mDelegateBinder;
    private final Map<IBinder, IBinder> mBindingBinders = new HashMap<>();
    private AtomicInteger mBindCount = new AtomicInteger(0);

    public int incrementAndGetBindCount() {
      return mBindCount.incrementAndGet();
    }

    public int decrementAndGetBindCount() {
      return mBindCount.decrementAndGet();
    }

    public IBinder getDelegateBinder() {
      return mDelegateBinder;
    }

    public void setDelegateBinder(IBinder binder) {
      mDelegateBinder = binder;
    }


    public void putBindingBinder(IBinder connection, IBinder binder) {
      IBinder previous = mBindingBinders.put(connection, binder);
      closeBinding(previous);
    }

    public void removeBindingBinder(IBinder connection) {
      closeBinding(mBindingBinders.remove(connection));
    }

    public void closeBindings() {
      for (IBinder binder : mBindingBinders.values()) {
        closeBinding(binder);
      }
      mBindingBinders.clear();
    }

    private void closeBinding(IBinder binder) {
      if (binder instanceof BindingLeaseBinder) {
        ((BindingLeaseBinder) binder).close();
      }
    }
  }

  public int getStartId() {
    return mStartId;
  }

  public void setStartId(int startId) {
    mStartId = startId;
  }

  public Service getService() {
    return mService;
  }

  public void setService(Service service) {
    mService = service;
  }

  public IBinder getDelegateBinder(Intent intent) {
    return getOrCreateBoundInfo(intent).getDelegateBinder();
  }

  public void setDelegateBinder(Intent intent, final IBinder binder) {
    final Intent.FilterComparison filterComparison = new Intent.FilterComparison(intent);
    BoundInfo boundInfo = getOrCreateBoundInfo(intent);
    boundInfo.setDelegateBinder(binder);
    try {
      binder.linkToDeath(
          new IBinder.DeathRecipient() {
            @Override
            public void binderDied() {
              binder.unlinkToDeath(this, 0);
              boundInfo.closeBindings();
              mBounds.remove(filterComparison);
            }
          },
          0);
    } catch (RemoteException e) {
      e.printStackTrace();
    }
  }

  public void addBindingBinder(Intent intent, IBinder connection, IBinder binder) {
    if (connection == null) throw new IllegalArgumentException("connection must not be null");
    getOrCreateBoundInfo(intent).putBindingBinder(connection, binder);
  }

  public void addDetachedBindingBinder(Intent intent, IBinder binder) {
    if (binder == null) throw new IllegalArgumentException("binder must not be null");
    getOrCreateBoundInfo(intent).putBindingBinder(binder, binder);
  }

  public void removeBindingBinder(Intent intent, IBinder connection) {
    if (connection == null) return;
    getOrCreateBoundInfo(intent).removeBindingBinder(connection);
  }

  public void closeBindings() {
    for (BoundInfo boundInfo : mBounds.values()) {
      boundInfo.closeBindings();
    }
  }

  public int incrementAndGetBindCount(Intent intent) {
    BoundInfo boundInfo = getOrCreateBoundInfo(intent);
    return boundInfo.incrementAndGetBindCount();
  }

  public boolean decreaseConnectionCount(Intent intent) {
    Intent.FilterComparison filterComparison = new Intent.FilterComparison(intent);
    BoundInfo boundInfo = mBounds.get(filterComparison);
    if (boundInfo == null) return true;
    int i = boundInfo.decrementAndGetBindCount();
    if (i <= 0) {
      //            mBounds.remove(filterComparison);
      return true;
    }
    return false;
  }

  public BoundInfo getOrCreateBoundInfo(Intent intent) {
    Intent.FilterComparison filterComparison = new Intent.FilterComparison(intent);
    BoundInfo boundInfo = mBounds.get(filterComparison);
    if (boundInfo == null) {
      boundInfo = new BoundInfo();
      mBounds.put(filterComparison, boundInfo);
    }
    return boundInfo;
  }

  public boolean isRebind() {
    return rebind;
  }

  public void setRebind(boolean rebind) {
    this.rebind = rebind;
  }
}
