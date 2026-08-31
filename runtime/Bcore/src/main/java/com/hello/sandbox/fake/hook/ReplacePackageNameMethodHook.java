package com.hello.sandbox.fake.hook;

import com.hello.sandbox.SandBoxCore;

import java.lang.reflect.Method;


/**
 * @author virtual_space
 * @function
 **/
public class ReplacePackageNameMethodHook extends MethodHook {
    private int packageNameIndex;

    public ReplacePackageNameMethodHook(int Index) {
        this.packageNameIndex = Index;
    }

    public Object hook(Object proxy, Method method, Object[] args) throws Throwable {
        if (args != null) {
            int i = this.packageNameIndex;
            if (i < 0) {
                this.packageNameIndex = i + args.length;
            }
            int index = this.packageNameIndex;
            if (index >= 0 && index < args.length && args[index] instanceof String) {
                args[index] = SandBoxCore.getHostPkg();
            }
        }
        return method.invoke(proxy, args);
    }
}