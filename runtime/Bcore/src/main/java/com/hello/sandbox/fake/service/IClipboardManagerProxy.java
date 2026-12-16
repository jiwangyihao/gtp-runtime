package com.hello.sandbox.fake.service;

import android.content.Context;
import android.util.Log;
import black.android.content.BRIClipboardStub;
import black.android.os.BRServiceManager;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.fake.hook.BinderInvocationStub;
import java.lang.reflect.Method;

public class IClipboardManagerProxy extends BinderInvocationStub {

  private static final String TAG = "IClipboardManagerProxy";

  public IClipboardManagerProxy() {
    super(BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE));
  }

  @Override
  protected Object getWho() {
    return BRIClipboardStub.get()
        .asInterface(BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE));
  }

  @Override
  public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
    int argIndex = getPackNameIndex(args);
    if (argIndex != -1) {
      args[argIndex] = SandBoxCore.getHostPkg();
    }
    // IClipboard's first int is userId; a following int is deviceId and must be preserved.
    // The OS owns the clipboard in the carrier's real Android user.
    if (args != null) for (int i = 0; i < args.length; i++) {
      if (args[i] instanceof Integer) {
        args[i] = SandBoxCore.getHostUserId();
        break;
      }
    }
    return super.invoke(proxy, method, args);
  }

  private int getPackNameIndex(Object[] args) {
    if (args == null) {
      return -1;
    }
    for (int i = 0; i < args.length; i++) {
      if (args[i] instanceof String) {
        Log.d(TAG, "args[" + i + "] " + args[i]);
        return i;
      }
    }
    return -1;
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {
    replaceSystemService(Context.CLIPBOARD_SERVICE);
  }

  @Override
  public boolean isBadEnv() {
    return false;
  }
}
