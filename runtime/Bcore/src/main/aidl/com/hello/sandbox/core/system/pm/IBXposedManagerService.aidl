// IBXposedManagerService.aidl

package com.hello.sandbox.core.system.pm;

import java.util.List;
import com.hello.sandbox.entity.pm.InstalledModule;

interface IBXposedManagerService {
    boolean isXPEnable();
    void setXPEnable(boolean enable);
    boolean isModuleEnable(String packageName);
    void setModuleEnable(String packageName, boolean enable);
    List<InstalledModule> getInstalledModules();
    List<String> getModuleScope(String packageName);
    void setModuleScope(String packageName, in List<String> keys);
}