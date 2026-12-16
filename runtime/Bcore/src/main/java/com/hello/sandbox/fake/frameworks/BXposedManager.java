package com.hello.sandbox.fake.frameworks;

import android.os.RemoteException;
import java.util.Collections;
import java.util.List;
import com.hello.sandbox.core.system.ServiceManager;
import com.hello.sandbox.core.system.pm.IBXposedManagerService;
import com.hello.sandbox.entity.pm.InstalledModule;

/** Created by Milk on 5/2/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BXposedManager extends BlackManager<IBXposedManagerService> {
  private static final BXposedManager sXposedManager = new BXposedManager();

  public static BXposedManager get() {
    return sXposedManager;
  }

  @Override
  protected String getServiceName() {
    return ServiceManager.XPOSED_MANAGER;
  }

  public boolean isXPEnable() {
    try {
      return getService().isXPEnable();
    } catch (RemoteException e) {
      e.printStackTrace();
    }
    return false;
  }

  public void setXPEnable(boolean enable) {
    try {
      getService().setXPEnable(enable);
    } catch (RemoteException e) {
      throw new IllegalStateException("保存全局模块开关失败", e);
    }
  }

  public boolean isModuleEnable(String packageName) {
    try {
      return getService().isModuleEnable(packageName);
    } catch (RemoteException e) {
      e.printStackTrace();
    }
    return false;
  }

  public void setModuleEnable(String packageName, boolean enable) {
    try {
      getService().setModuleEnable(packageName, enable);
    } catch (RemoteException e) {
      throw new IllegalStateException("保存模块启用状态失败", e);
    }
  }

  public List<InstalledModule> getInstalledModules() {
    try {
      return getService().getInstalledModules();
    } catch (RemoteException e) {
      throw new IllegalStateException("读取模块安装记录失败", e);
    }
  }

  public List<String> getModuleScope(String packageName) {
    try { return getService().getModuleScope(packageName); }
    catch (RemoteException e) { throw new IllegalStateException("读取模块作用域失败", e); }
  }

  public void setModuleScope(String packageName, List<String> keys) {
    try { getService().setModuleScope(packageName, keys); }
    catch (RemoteException e) { throw new IllegalStateException("保存模块作用域失败", e); }
  }
}
