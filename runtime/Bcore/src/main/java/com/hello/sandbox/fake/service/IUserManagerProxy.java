package com.hello.sandbox.fake.service;

import android.content.Context;
import android.os.Build;
import android.os.UserManager;
import black.android.content.pm.BRUserInfo;
import black.android.os.BRIUserManagerStub;
import black.android.os.BRServiceManager;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.fake.hook.BinderInvocationStub;
import com.hello.sandbox.fake.hook.MethodHook;
import com.hello.sandbox.fake.hook.ProxyMethod;
import com.hello.sandbox.fake.hook.ProxyMethods;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Created by Milk on 4/8/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class IUserManagerProxy extends BinderInvocationStub {
  public IUserManagerProxy() {
    super(BRServiceManager.get().getService(Context.USER_SERVICE));
  }

  @Override
  protected Object getWho() {
    return BRIUserManagerStub.get()
        .asInterface(BRServiceManager.get().getService(Context.USER_SERVICE));
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {
    replaceSystemService(Context.USER_SERVICE);
    rebindUserManager(SandBoxCore.getContext());
  }

  @Override
  public boolean isBadEnv() {
    return false;
  }

  public static void rebindUserManager(Context context) {
    Object manager = context.getSystemService(Context.USER_SERVICE);
    if (manager == null) return;
    Object service = BRIUserManagerStub.get()
        .asInterface(BRServiceManager.get().getService(Context.USER_SERVICE));
    try {
      Field serviceField = UserManager.class.getDeclaredField("mService");
      serviceField.setAccessible(true);
      if (serviceField.get(manager) == service) return;
      serviceField.set(manager, service);
      if (Build.VERSION.SDK_INT >= 36) {
        // Android 16 caches retain RemoteCall closures bound to the previous IUserManager.
        // Rebuild under the framework's locks; invalidating values alone retains the old Binder.
        Class<?> cacheClass = Class.forName("android.os.UserManagerCache");
        resetUnlockCache(cacheClass, "sUserUnlocked");
        resetUnlockCache(cacheClass, "sUserUnlockingOrUnlocked");
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("Unable to rebind UserManager unlock queries", e);
    }
  }

  private static void resetUnlockCache(Class<?> cacheClass, String name)
      throws ReflectiveOperationException {
    Field cacheField = cacheClass.getDeclaredField(name);
    Field lockField = cacheClass.getDeclaredField(name + "Lock");
    cacheField.setAccessible(true);
    lockField.setAccessible(true);
    synchronized (lockField.get(null)) {
      cacheField.set(null, null);
    }
  }

  @ProxyMethods({"isUserUnlocked", "isUserUnlockingOrUnlocked"})
  public static class UserUnlockState extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      // Guest CE storage belongs to the carrier's Android user, not its virtual user ID.
      args[0] = SandBoxCore.getHostUserId();
      return method.invoke(who, args);
    }
  }

  @ProxyMethod("getApplicationRestrictions")
  public static class GetApplicationRestrictions extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      args[0] = SandBoxCore.getHostPkg();
      return method.invoke(who, args);
    }
  }

  @ProxyMethod("getProfileParent")
  public static class GetProfileParent extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      Object blackBox =
          BRUserInfo.get()
              ._new(BActivityThread.getUserId(), "sandbox", BRUserInfo.get().FLAG_PRIMARY());
      return blackBox;
    }
  }

  @ProxyMethod("getUsers")
  public static class getUsers extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      return new ArrayList<>();
    }
  }
}
