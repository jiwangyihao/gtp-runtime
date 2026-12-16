package com.hello.sandbox.fake.service;

import android.app.UiModeManager;
import android.content.Context;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.entity.AppConfig;
import com.hello.sandbox.fake.hook.ClassInvocationStub;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Routes window appearance queries and callbacks to the Android user hosting the window. */
public final class IUiModeManagerProxy extends ClassInvocationStub {
  private Object globals;
  private Object globalsLock;
  private Field service;
  private Method getState;
  private Method getOverrideState;
  private Method getContrast;
  private Method addCallback;
  private Method removeCallback;

  @Override
  protected Object getWho() {
    // UiModeManager caches one service for the process, including managers already in use.
    SandBoxCore.getContext().getSystemService(Context.UI_MODE_SERVICE);
    try {
      Field holder = UiModeManager.class.getDeclaredField("sGlobals");
      holder.setAccessible(true);
      globals = holder.get(null);
      if (globals == null) throw new IllegalStateException("UiModeManager service unavailable");
      Class<?> type = globals.getClass();
      Field lock = type.getDeclaredField("mGlobalsLock");
      lock.setAccessible(true);
      globalsLock = lock.get(globals);
      service = type.getDeclaredField("mService");
      service.setAccessible(true);
      Class<?> api = service.getType();
      getState = api.getMethod("getForceInvertState", int.class);
      getOverrideState = api.getMethod("getForceInvertOverrideState", int.class, String.class);
      getContrast = api.getMethod("getContrast", int.class);
      Class<?> callback = Class.forName("android.app.IUiModeManagerCallback", false, api.getClassLoader());
      addCallback = api.getMethod("addCallback", callback, int.class);
      removeCallback = api.getMethod("removeCallback", callback, int.class);
      if (getState.getReturnType() != int.class || getOverrideState.getReturnType() != int.class
          || getContrast.getReturnType() != float.class || addCallback.getReturnType() != void.class
          || removeCallback.getReturnType() != void.class) {
        throw new IllegalStateException("Unsupported UiModeManager appearance signatures");
      }
      synchronized (globalsLock) {
        return service.get(globals);
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("Cannot resolve UiModeManager appearance methods", e);
    }
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {
    synchronized (globalsLock) {
      try {
        service.set(globals, proxyInvocation);
      } catch (IllegalAccessException e) {
        throw new IllegalStateException("Cannot rebind UiModeManager service", e);
      }
    }
  }

  @Override
  public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
    int index = -1;
    if (method.equals(getState) || method.equals(getOverrideState) || method.equals(getContrast)) {
      index = 0;
    } else if (method.equals(addCallback) || method.equals(removeCallback)) {
      // Registration, initial state reads and removal must address the same user.
      index = 1;
    }
    if (index >= 0) {
      AppConfig guest = BActivityThread.getAppConfig();
      int hostUserId = SandBoxCore.getHostUserId();
      if (guest != null && guest.userId != hostUserId && (int) args[index] == guest.userId) {
        args[index] = hostUserId;
      }
    }
    // The real service still checks permissions and supplies the display state.
    return super.invoke(proxy, method, args);
  }

  @Override
  public boolean isBadEnv() {
    return false;
  }
}
