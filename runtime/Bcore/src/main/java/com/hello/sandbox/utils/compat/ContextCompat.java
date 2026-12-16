package com.hello.sandbox.utils.compat;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import black.android.app.BRContextImpl;
import black.android.app.BRContextImplKitkat;
import black.android.content.BRContentResolver;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.fake.service.IUserManagerProxy;
import io.github.community.gtp.provider.GuestSessionRef;

/** Created by Milk on 3/31/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class ContextCompat {
  public static final String TAG = "ContextCompat";

  public static void projectProviderArguments(
      Object[] arguments,
      String endpointPackage,
      int endpointUid,
      int endpointPid,
      GuestSessionRef guestSession) {
    if (arguments == null) return;
    for (int i = 0; i < arguments.length; i++) {
      Object argument = arguments[i];
      if (argument instanceof AttributionSource) {
        AttributionSource original = (AttributionSource) argument;
        AttributionSource next = null;
        if (guestSession != null) {
          AttributionSource.Builder guestBuilder =
              new AttributionSource.Builder(BActivityThread.getBUid())
                  .setPackageName(guestSession.packageName())
                  .setAttributionTag(guestSession.sessionId());
          if (original.getNext() != null) guestBuilder.setNext(original.getNext());
          next = guestBuilder.build();
        }
        AttributionSource.Builder endpointBuilder =
            new AttributionSource.Builder(endpointUid)
                .setPid(endpointPid)
                .setPackageName(endpointPackage)
                .setAttributionTag(original.getAttributionTag())
                .setDeviceId(original.getDeviceId());
        if (next != null) endpointBuilder.setNext(next);
        arguments[i] = endpointBuilder.build();
        return;
      }
    }
    for (int i = 0; i < arguments.length; i++) {
      if (arguments[i] instanceof String) {
        arguments[i] = endpointPackage;
        return;
      }
    }
  }

  public static void fix(Context context) {
    try {
      int deep = 0;
      while (context instanceof ContextWrapper) {
        context = ((ContextWrapper) context).getBaseContext();
        deep++;
        if (deep >= 10) {
          return;
        }
      }
      BRContextImpl.get(context)._set_mPackageManager(null);
      try {
        context.getPackageManager();
      } catch (Throwable e) {
        e.printStackTrace();
      }

      BRContextImpl.get(context)._set_mBasePackageName(SandBoxCore.getHostPkg());
      BRContextImplKitkat.get(context)._set_mOpPackageName(SandBoxCore.getHostPkg());
      BRContentResolver.get(context.getContentResolver())
          ._set_mPackageName(SandBoxCore.getHostPkg());
      // Contexts created before hook installation may retain the original UserManager binder.
      if (SandBoxCore.get().isBlackProcess() || SandBoxCore.get().isServerProcess()) {
        IUserManagerProxy.rebindUserManager(context);
      }

    } catch (Exception e) {
      e.printStackTrace();
    }
  }
}
