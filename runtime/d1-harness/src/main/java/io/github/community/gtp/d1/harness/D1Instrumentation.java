package io.github.community.gtp.d1.harness;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class D1Instrumentation extends Instrumentation {
    private static final String TAG = "GtpD1Harness";
    private Bundle arguments = Bundle.EMPTY;
    private ClassLoader targetLoader;
    private final StringBuilder observations = new StringBuilder();

    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments == null ? Bundle.EMPTY : arguments;
        super.onCreate(arguments);
        start();
    }

    private void emit(String value) {
        observations.append(value).append('\n');
        Log.i(TAG, value);
        System.out.println(value);
    }

    @Override public void onStart() {
        String op = arguments.getString("op", "snapshot");
        Bundle result = new Bundle();
        try {
            Context target = getTargetContext();
            targetLoader = target.getClassLoader();
            callStatic("com.hello.sandbox.app.VirtualContainerBootstrap", "ensureStarted",
                    new Class<?>[]{Context.class}, target);
            Object core = callStatic("com.hello.sandbox.SandBoxCore", "get", new Class<?>[0]);
            emit("BEGIN op=" + op + " host=" + target.getPackageName());
            switch (op) {
                case "create-user": {
                    int user = intArg("user", 1);
                    emit("CREATE_USER user=" + user + " result="
                            + call(core, "createUser", new Class<?>[]{int.class}, user));
                    break;
                }
                case "install-system": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    Object install = call(core, "installPackageAsUser", new Class<?>[]{String.class, int.class}, pkg, user);
                    emitInstall("INSTALL_SYSTEM user=" + user + " pkg=" + pkg, install);
                    emitSnapshot(core);
                    break;
                }
                case "install-file": {
                    int user = intArg("user", 0);
                    String path = arguments.getString("path");
                    Object install = installFromFile(core, user, path);
                    emitInstall("INSTALL_FILE user=" + user + " path=" + path, install);
                    emitSnapshot(core);
                    break;
                }
                case "installation": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    emitInstallation(core, pkg, user);
                    break;
                }
                case "uninstall": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    call(core, "uninstallPackageAsUser", new Class<?>[]{String.class, int.class}, pkg, user);
                    emit("UNINSTALL user=" + user + " pkg=" + pkg);
                    emitSnapshot(core);
                    break;
                }
                case "hook-state": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    boolean enabled = Boolean.parseBoolean(arguments.getString("enabled", "false"));
                    call(core, "setOfficialHookEnabled",
                            new Class<?>[]{String.class, int.class, boolean.class}, pkg, user, enabled);
                    emit("HOOK_STATE user=" + user + " pkg=" + pkg + " enabled=" + enabled);
                    emitInstallation(core, pkg, user);
                    break;
                }
                case "install-gms": {
                    int user = intArg("user", 0);
                    Object install = call(core, "installGms", new Class<?>[]{int.class}, user);
                    emitInstall("INSTALL_GMS user=" + user, install);
                    emitSnapshot(core);
                    break;
                }
                case "provider": {
                    int user = intArg("user", 0);
                    String authority = arguments.getString("authority");
                    Object packageManager = callStatic(
                            "com.hello.sandbox.SandBoxCore", "getBPackageManager", new Class<?>[0]);
                    ProviderInfo provider = (ProviderInfo) call(
                            packageManager,
                            "resolveContentProvider",
                            new Class<?>[]{String.class, int.class, int.class},
                            authority,
                            0,
                            user);
                    if (provider == null) {
                        emit("PROVIDER_ACQUIRE user=" + user + " authority=" + authority
                                + " result=unresolved");
                        break;
                    }
                    Object activityManager = callStatic(
                            "com.hello.sandbox.SandBoxCore", "getBActivityManager", new Class<?>[0]);
                    IBinder binder = (IBinder) call(
                            activityManager,
                            "acquireContentProviderClient",
                            new Class<?>[]{ProviderInfo.class},
                            provider);
                    emit("PROVIDER_ACQUIRE user=" + user + " authority=" + authority
                            + " package=" + provider.packageName
                            + " process=" + provider.processName
                            + " binder=" + (binder != null)
                            + " alive=" + (binder != null && binder.isBinderAlive()));
                    break;
                }
                case "launch": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    Object launched = call(core, "launchApk", new Class<?>[]{String.class, int.class}, pkg, user);
                    emit("LAUNCH user=" + user + " pkg=" + pkg + " result=" + launched);
                    int waitMs = intArg("wait-ms", 15000);
                    emit("WAIT_GUEST milliseconds=" + waitMs);
                    Thread.sleep(waitMs);
                    break;
                }
                case "start-service": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    String cls = arguments.getString("cls");
                    Intent intent = new Intent().setComponent(new ComponentName(pkg, cls));
                    Object activityManager = callStatic(
                            "com.hello.sandbox.SandBoxCore", "getBActivityManager", new Class<?>[0]);
                    Object component = call(
                            activityManager,
                            "startService",
                            new Class<?>[]{Intent.class, String.class, boolean.class, int.class},
                            intent,
                            null,
                            false,
                            user);
                    emit("START_SERVICE user=" + user + " component=" + pkg + "/" + cls
                            + " result=" + component);
                    Thread.sleep(intArg("wait-ms", 5000));
                    break;
                }
                case "clear": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    call(core, "clearPackage", new Class<?>[]{String.class, int.class}, pkg, user);
                    emit("CLEAR user=" + user + " pkg=" + pkg);
                    break;
                }
                case "stop": {
                    int user = intArg("user", 0);
                    String pkg = arguments.getString("pkg");
                    call(core, "stopPackage", new Class<?>[]{String.class, int.class}, pkg, user);
                    emit("STOP user=" + user + " pkg=" + pkg);
                    break;
                }
                case "snapshot":
                default:
                    emitSnapshot(core);
                    break;
            }
            emit("END op=" + op + " status=ok");
            result.putString("stream", observations + "D1_OK op=" + op + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            Throwable root = error;
            while (root.getCause() != null) root = root.getCause();
            emit("END op=" + op + " status=error type=" + root.getClass().getName()
                    + " message=" + root.getMessage());
            Log.e(TAG, "HARNESS_ERROR", error);
            result.putString("stream", observations + "D1_ERROR op=" + op + " type="
                    + root.getClass().getName() + " message=" + root.getMessage() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private int intArg(String key, int fallback) {
        String value = arguments.getString(key);
        return value == null ? fallback : Integer.parseInt(value);
    }

    private void emitInstall(String prefix, Object install) throws Exception {
        if (install == null) {
            emit(prefix + " result=null");
            return;
        }
        emit(prefix + " success=" + field(install, "success") + " resultPkg="
                + field(install, "packageName") + " msg=" + field(install, "msg"));
    }
    private Object installFromFile(Object core, int user, String path) throws Exception {
        Class<?> optionType = Class.forName(
                "com.hello.sandbox.entity.pm.InstallOption", true, targetLoader);
        Class<?> requestType = Class.forName(
                "com.hello.sandbox.entity.pm.PackageInstallRequest", true, targetLoader);
        Object option = callStatic(
                "com.hello.sandbox.entity.pm.InstallOption", "installByStorage", new Class<?>[0]);
        Object request = requestType
                .getConstructor(int.class, String.class, optionType)
                .newInstance(user, path, option);

        String splitArgument = arguments.getString("splits");
        ArrayList<String> splits = new ArrayList<>();
        if (splitArgument != null && !splitArgument.trim().isEmpty()) {
            for (String split : splitArgument.split(";")) {
                if (!split.trim().isEmpty()) splits.add(split.trim());
            }
        }
        call(request, "setSplitCodePaths", new Class<?>[]{java.util.Collection.class}, splits);
        call(request, "setInstallSource",
                new Class<?>[]{String.class, String.class, String.class},
                arguments.getString("initiating"),
                arguments.getString("originating"),
                arguments.getString("installing"));
        call(request, "setGameProfileRef", new Class<?>[]{String.class}, arguments.getString("profile"));
        return call(core, "installPackage", new Class<?>[]{requestType}, request);
    }

    private void emitInstallation(Object core, String packageName, int userId) throws Exception {
        Object installation = call(core, "getPackageInstallation",
                new Class<?>[]{String.class, int.class}, packageName, userId);
        if (installation == null) {
            emit("INSTALLATION user=" + userId + " pkg=" + packageName + " result=null");
            return;
        }
        emit("INSTALLATION user=" + field(installation, "userId")
                + " pkg=" + field(installation, "packageName")
                + " versionCode=" + field(installation, "versionCode")
                + " versionName=" + field(installation, "versionName")
                + " signatures=" + field(installation, "signatureSha256")
                + " base=" + field(installation, "baseCodePath")
                + " splitNames=" + field(installation, "splitNames")
                + " splits=" + field(installation, "splitCodePaths")
                + " initiating=" + field(installation, "initiatingPackageName")
                + " originating=" + field(installation, "originatingPackageName")
                + " installing=" + field(installation, "installingPackageName")
                + " vuid=" + field(installation, "virtualUid")
                + " data=" + field(installation, "dataDir")
                + " native=" + field(installation, "nativeLibraryDir")
                + " resource=" + field(installation, "resourcePath")
                + " profile=" + field(installation, "gameProfileRef")
                + " flags=" + field(installation, "installFlags")
                + " officialHook=" + field(installation, "officialHookEnabled"));
    }

    private void emitSnapshot(Object core) throws Exception {
        List<?> users = (List<?>) call(core, "getUsers", new Class<?>[0]);
        emit("USERS count=" + users.size() + " values=" + users);
        for (Object user : users) {
            int id = ((Number) field(user, "id")).intValue();
            List<?> apps = (List<?>) call(core, "getInstalledApplications", new Class<?>[]{int.class, int.class}, 0, id);
            List<?> packages = (List<?>) call(core, "getInstalledPackages", new Class<?>[]{int.class, int.class}, 0, id);
            StringBuilder appNames = new StringBuilder();
            for (Object app : apps) appNames.append(((ApplicationInfo) app).packageName).append(',');
            StringBuilder packageNames = new StringBuilder();
            for (Object pkg : packages) packageNames.append(((PackageInfo) pkg).packageName).append(',');
            emit("USER_STATE user=" + id + " apps=" + appNames + " packages=" + packageNames);
            for (Object pkg : packages) {
                emitInstallation(core, ((PackageInfo) pkg).packageName, id);
            }
        }
    }

    private Object callStatic(String className, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = Class.forName(className, true,
                targetLoader == null ? getTargetContext().getClassLoader() : targetLoader);
        return type.getMethod(name, types).invoke(null, args);
    }

    private Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        return target.getClass().getMethod(name, types).invoke(target, args);
    }

    private Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getField(name);
        return field.get(target);
    }
}
