package com.hello.sandbox.fake.service;

import android.content.Context;
import black.android.net.BRIConnectivityManagerStub;
import black.android.os.BRServiceManager;
import com.hello.sandbox.fake.hook.BinderInvocationStub;
import com.hello.sandbox.fake.hook.MethodHook;
import com.hello.sandbox.fake.hook.ProxyMethod;
import com.hello.sandbox.fake.hook.ScanClass;
import com.hello.sandbox.utils.MethodParameterUtils;
import java.lang.reflect.Method;
/** Created by Milk on 4/12/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
@ScanClass(VpnCommonProxy.class)
public class IConnectivityManagerProxy extends BinderInvocationStub {
  public static final String TAG = "IConnectivityManagerProxy";

  public IConnectivityManagerProxy() {
    super(BRServiceManager.get().getService(Context.CONNECTIVITY_SERVICE));
  }

  @Override
  protected Object getWho() {
    return BRIConnectivityManagerStub.get()
        .asInterface(BRServiceManager.get().getService(Context.CONNECTIVITY_SERVICE));
  }

  @Override
  protected void inject(Object baseInvocation, Object proxyInvocation) {
    replaceSystemService(Context.CONNECTIVITY_SERVICE);
  }

  @Override
  public boolean isBadEnv() {
    return false;
  }

  @ProxyMethod("getNetworkCapabilities")
  public static class GetNetworkCapabilities extends MethodHook {
    @Override
    protected Object hook(Object who, Method method, Object[] args) throws Throwable {
      MethodParameterUtils.replaceFirstAppPkg(args);
      return method.invoke(who, args);
    }
  }
}
