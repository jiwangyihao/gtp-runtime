package com.hello.sandbox.app;

import android.app.Activity;
import android.app.ActivityThread.ActivityClientRecord;
import android.app.Application;
import android.app.Instrumentation;
import android.app.Service;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.ConditionVariable;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.RemoteException;
import android.os.StrictMode;
import android.text.TextUtils;
import android.util.Log;
import android.webkit.WebView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import black.android.app.ActivityThreadAppBindDataContext;
import black.android.app.BRActivity;
import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityThread;
import black.android.app.BRActivityThreadActivityClientRecord;
import black.android.app.BRActivityThreadAppBindData;
import black.android.app.BRActivityThreadNMR1;
import black.android.app.BRActivityThreadQ;
import black.android.app.BRActivityThreadR;
import black.android.app.BRContextImpl;
import black.android.app.BRLoadedApk;
import black.android.app.BRService;
import black.android.content.BRBroadcastReceiver;
import black.android.content.BRContentProviderClient;
import black.android.graphics.BRCompatibility;
import black.android.security.net.config.BRNetworkSecurityConfigProvider;
import black.com.android.internal.content.BRReferrerIntent;
import black.dalvik.system.BRBaseDexClassLoader;
import black.dalvik.system.BRVMRuntime;
import com.hello.sandbox.BuildConfig;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.configuration.AppLifecycleCallback;
import com.hello.sandbox.app.dispatcher.AppServiceDispatcher;
import com.hello.sandbox.core.CrashHandler;
import com.hello.sandbox.core.IBActivityThread;
import com.hello.sandbox.core.IOCore;
import com.hello.sandbox.core.NativeCore;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.env.VirtualRuntime;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.entity.AppConfig;
import com.hello.sandbox.entity.am.ReceiverData;
import com.hello.sandbox.runtime.AndroidHookRuntime;
import com.hello.sandbox.entity.pm.InstalledModule;
import com.hello.sandbox.fake.delegate.AppInstrumentation;
import com.hello.sandbox.fake.delegate.ContentProviderDelegate;
import com.hello.sandbox.fake.frameworks.BXposedManager;
import com.hello.sandbox.fake.hook.HookManager;
import com.hello.sandbox.fake.service.HCallbackProxy;
import com.hello.sandbox.utils.Reflector;
import com.hello.sandbox.utils.Slog;
import com.hello.sandbox.utils.compat.ActivityManagerCompat;
import com.hello.sandbox.utils.compat.BuildCompat;
import com.hello.sandbox.utils.compat.ContextCompat;
import com.hello.sandbox.utils.compat.StrictModeCompat;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.Security;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Created by Milk on 3/31/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BActivityThread extends IBActivityThread.Stub {
  public static final String TAG = "BActivityThread";

  private static BActivityThread sBActivityThread;
  private AppBindData mBoundApplication;
  private Application mInitialApplication;
  private AppConfig mAppConfig;
  private final List<ProviderInfo> mProviders = new ArrayList<>();
  private final Handler mH = SandBoxCore.get().getHandler();
  private static final Object mConfigLock = new Object();

  public static boolean isThreadInit() {
    return sBActivityThread != null;
  }

  public static BActivityThread currentActivityThread() {
    if (sBActivityThread == null) {
      synchronized (BActivityThread.class) {
        if (sBActivityThread == null) {
          sBActivityThread = new BActivityThread();
        }
      }
    }
    return sBActivityThread;
  }

  public static AppConfig getAppConfig() {
    synchronized (mConfigLock) {
      return currentActivityThread().mAppConfig;
    }
  }

  public static List<ProviderInfo> getProviders() {
    return currentActivityThread().mProviders;
  }

  public static String getAppProcessName() {
    if (getAppConfig() != null) {
      return getAppConfig().processName;
    } else if (currentActivityThread().mBoundApplication != null) {
      return currentActivityThread().mBoundApplication.processName;
    } else {
      return null;
    }
  }

  public static String getAppPackageName() {
    if (getAppConfig() != null) {
      return getAppConfig().packageName;
    } else if (currentActivityThread().mInitialApplication != null) {
      return currentActivityThread().mInitialApplication.getPackageName();
    } else {
      return null;
    }
  }

  public static Application getApplication() {
    return currentActivityThread().mInitialApplication;
  }

  public static int getAppPid() {
    return getAppConfig() == null ? -1 : getAppConfig().bpid;
  }

  public static int getBUid() {
    return getAppConfig() == null ? BUserHandle.AID_APP_START : getAppConfig().buid;
  }

  public static int getBAppId() {
    return BUserHandle.getAppId(getBUid());
  }

  public static int getCallingBUid() {
    return getAppConfig() == null ? SandBoxCore.getHostUid() : getAppConfig().callingBUid;
  }

  public static int getUid() {
    return getAppConfig() == null ? -1 : getAppConfig().uid;
  }

  public static int getUserId() {
    return getAppConfig() == null ? 0 : getAppConfig().userId;
  }

  public void initProcess(AppConfig appConfig) {
    synchronized (mConfigLock) {
      if (this.mAppConfig != null && !this.mAppConfig.packageName.equals(appConfig.packageName)) {
        // 该进程已被attach
        throw new RuntimeException(
            "reject init process: "
                + appConfig.processName
                + ", this process is : "
                + this.mAppConfig.processName);
      }
      this.mAppConfig = appConfig;
      IBinder iBinder = asBinder();
      try {
        iBinder.linkToDeath(
            new DeathRecipient() {
              @Override
              public void binderDied() {
                synchronized (mConfigLock) {
                  try {
                    iBinder.linkToDeath(this, 0);
                  } catch (RemoteException ignored) {
                  }
                  mAppConfig = null;
                }
              }
            },
            0);
      } catch (RemoteException e) {
        e.printStackTrace();
      }
    }
  }

  public boolean isInit() {
    return mBoundApplication != null;
  }

  public Service createService(ServiceInfo serviceInfo, IBinder token) {
    if (!BActivityThread.currentActivityThread().isInit()) {
      BActivityThread.currentActivityThread()
          .bindApplication(serviceInfo.packageName, serviceInfo.processName);
    }
    ClassLoader classLoader = BRLoadedApk.get(mBoundApplication.info).getClassLoader();
    Service service;
    try {
      service = (Service) classLoader.loadClass(serviceInfo.name).newInstance();
    } catch (Exception e) {
      e.printStackTrace();
      Slog.e(TAG, "Unable to instantiate service " + serviceInfo.name + ": " + e.toString());
      return null;
    }

    try {
      Context context =
          SandBoxCore.getContext()
              .createPackageContext(
                  serviceInfo.packageName,
                  Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
      BRContextImpl.get(context).setOuterContext(service);
      BRService.get(service)
          .attach(
              context,
              SandBoxCore.mainThread(),
              serviceInfo.name,
              token,
              mInitialApplication,
              BRActivityManagerNative.get().getDefault());
      ContextCompat.fix(context);
      service.onCreate();
      return service;
    } catch (Exception e) {
      throw new RuntimeException(
          "Unable to create service " + serviceInfo.name + ": " + e.toString(), e);
    }
  }

  public JobService createJobService(ServiceInfo serviceInfo) {
    if (!BActivityThread.currentActivityThread().isInit()) {
      BActivityThread.currentActivityThread()
          .bindApplication(serviceInfo.packageName, serviceInfo.processName);
    }
    ClassLoader classLoader = BRLoadedApk.get(mBoundApplication.info).getClassLoader();
    JobService service;
    try {
      service = (JobService) classLoader.loadClass(serviceInfo.name).newInstance();
    } catch (Exception e) {
      e.printStackTrace();
      Slog.e(TAG, "Unable to create JobService " + serviceInfo.name + ": " + e.toString());
      return null;
    }

    try {
      Context context =
          SandBoxCore.getContext()
              .createPackageContext(
                  serviceInfo.packageName,
                  Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
      BRContextImpl.get(context).setOuterContext(service);
      BRService.get(service)
          .attach(
              context,
              SandBoxCore.mainThread(),
              serviceInfo.name,
              BActivityThread.currentActivityThread().getActivityThread(),
              mInitialApplication,
              BRActivityManagerNative.get().getDefault());
      ContextCompat.fix(context);
      service.onCreate();
      service.onBind(null);
      return service;
    } catch (Exception e) {
      throw new RuntimeException(
          "Unable to create JobService " + serviceInfo.name + ": " + e.toString(), e);
    }
  }

  public void bindApplication(final String packageName, final String processName) {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      final ConditionVariable conditionVariable = new ConditionVariable();
      SandBoxCore.get()
          .getHandler()
          .post(
              () -> {
                handleBindApplication(packageName, processName);
                conditionVariable.open();
              });
      conditionVariable.block();
    } else {
      handleBindApplication(packageName, processName);
    }
  }

  public synchronized void handleBindApplication(String packageName, String processName) {
    if (isInit()) return;
    try {
      CrashHandler.create();
    } catch (Throwable ignored) {
    }

    PackageInfo packageInfo =
        SandBoxCore.getBPackageManager()
            .getPackageInfo(packageName, PackageManager.GET_PROVIDERS, BActivityThread.getUserId());
    ApplicationInfo applicationInfo = packageInfo.applicationInfo;
    if (packageInfo.providers == null) {
      packageInfo.providers = new ProviderInfo[] {};
    }
    mProviders.addAll(Arrays.asList(packageInfo.providers));
    Slog.d(TAG, "handleBindApplication mProviders=" + mProviders);

    Object boundApplication = BRActivityThread.get(SandBoxCore.mainThread()).mBoundApplication();

    AndroidHookRuntime.recoverLegacyResumeArtImage(packageName, processName);
    Context packageContext = createPackageContext(applicationInfo);
    Object loadedApk = BRContextImpl.get(packageContext).mPackageInfo();
    BRLoadedApk.get(loadedApk)._set_mSecurityViolation(false);
    // fix applicationInfo
    BRLoadedApk.get(loadedApk)._set_mApplicationInfo(applicationInfo);

    int targetSdkVersion = applicationInfo.targetSdkVersion;
    if (targetSdkVersion < Build.VERSION_CODES.GINGERBREAD) {
      StrictMode.ThreadPolicy newPolicy =
          new StrictMode.ThreadPolicy.Builder(StrictMode.getThreadPolicy()).permitNetwork().build();
      StrictMode.setThreadPolicy(newPolicy);
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      if (targetSdkVersion < Build.VERSION_CODES.N) {
        StrictModeCompat.disableDeathOnFileUriExposure();
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      WebView.setDataDirectorySuffix(getUserId() + ":" + packageName + ":" + processName);
    }

    VirtualRuntime.setupRuntime(processName, applicationInfo);

    BRVMRuntime.get(BRVMRuntime.get().getRuntime())
        .setTargetSdkVersion(applicationInfo.targetSdkVersion);
    if (BuildCompat.isS()) {
      BRCompatibility.get().setTargetSdkVersion(applicationInfo.targetSdkVersion);
    }

    NativeCore.init(Build.VERSION.SDK_INT);
    assert packageContext != null;
    IOCore.get().enableRedirect(packageContext);
    // 翻译开关、已选择的翻译包、包声明的身份和受支持引擎在同一入口核验。
    AndroidHookRuntime.startIfSupported();

    AppBindData bindData = new AppBindData();
    bindData.appInfo = applicationInfo;
    bindData.processName = processName;
    bindData.info = loadedApk;
    bindData.providers = mProviders;

    ActivityThreadAppBindDataContext activityThreadAppBindData =
        BRActivityThreadAppBindData.get(boundApplication);
    activityThreadAppBindData._set_instrumentationName(
        new ComponentName(bindData.appInfo.packageName, Instrumentation.class.getName()));
    activityThreadAppBindData._set_appInfo(bindData.appInfo);
    activityThreadAppBindData._set_info(bindData.info);
    activityThreadAppBindData._set_processName(bindData.processName);
    activityThreadAppBindData._set_providers(bindData.providers);

    mBoundApplication = bindData;

    Application application;
    try {
      onBeforeCreateApplication(packageName, processName, packageContext);
      if (BuildCompat.isT()){
        BEnvironment.getAllDex(packageName).forEach(new Consumer<String>() {
          @Override
          public void accept(String s) {
            new File(s).setReadOnly();
          }
        });
      }
      ContextCompat.fix(packageContext);
      // Each guest process uses its APK's trust anchors, pins and cleartext policy.
      // Do not merge the carrier Application's policy into the guest Application.
      Security.removeProvider("AndroidNSSP");
      BRNetworkSecurityConfigProvider.getWithException().install(packageContext);
      fixSharedLibraryLoaders(packageContext.getClassLoader());
      // Module registration belongs to this guest bind, not nested newApplication calls.
      loadXposed(packageContext);
      application = BRLoadedApk.getWithException(loadedApk).makeApplication(false, null);
      mInitialApplication = application;
      BRActivityThread.get(SandBoxCore.mainThread())._set_mInitialApplication(mInitialApplication);
      ContextCompat.fix(
          (Context) BRActivityThread.get(SandBoxCore.mainThread()).getSystemContext());
      ContextCompat.fix(mInitialApplication);
      if (TextUtils.equals(packageName, "com.p1.mobile.putong")) {
        fixTantanYidun(mInitialApplication, bindData.providers);
      }
      installProviders(mInitialApplication, bindData.processName, bindData.providers);
      try {
        fixAiLiaoPhoto(mInitialApplication);
      } catch (Throwable e) {
        e.printStackTrace();
      }
      onBeforeApplicationOnCreate(packageName, processName, application);
      AppInstrumentation.get().callApplicationOnCreate(application);
      onAfterApplicationOnCreate(packageName, processName, application);
      NativeCore.init_seccomp();
      HookManager.get().checkEnv(HCallbackProxy.class);
      if (TextUtils.equals(packageName, "com.immomo.momo")) {
        AppInstrumentation.get().fixInstrumentationAfterApplicationOnCreate();
        mInitialApplication.registerActivityLifecycleCallbacks(
            new AppLifecycleCallback() {
              @Override
              public void onActivityPreCreated(
                  @NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                super.onActivityPreCreated(activity, savedInstanceState);
                AppInstrumentation.get().fixInstrumentationAfterApplicationOnCreate();
              }
            });
      }
      if (TextUtils.equals(packageName, "com.p1.mobile.putong")) {
        AppInstrumentation.get().fixInstrumentationAfterApplicationOnCreate();
      }
      if (BuildConfig.DEBUG) {
        Log.d(
            TAG,
            "Instrumentation class name "
                + AppInstrumentation.get().getCurrInstrumentation().getClass().getName());
      }
    } catch (Exception e) {
      e.printStackTrace();
      throw new RuntimeException("Unable to makeApplication", e);
    }
  }

  // com.mosheng.provider
  private void fixAiLiaoPhoto(Application application) throws Throwable {
    if (application.getPackageName().equals("com.mosheng")) {
      ClassLoader loader = AppInstrumentation.get().getDelegateAppClassLoader();
      Class fileProviderClass = loader.loadClass("androidx.core.content.FileProvider");
      Method parsePathStrategyMethod =
          fileProviderClass.getDeclaredMethod("getPathStrategy", Context.class, String.class);
      parsePathStrategyMethod.setAccessible(true);
      Object pathStrategy =
          parsePathStrategyMethod.invoke(null, application, "com.mosheng.provider");
      Field fieldAuthority = pathStrategy.getClass().getDeclaredField("mAuthority");
      fieldAuthority.setAccessible(true);
      fieldAuthority.set(pathStrategy, "files." + SandBoxCore.getHostPkg());
    }
  }

  private static void fixTantanYidun(Application application, List<ProviderInfo> provider) {
    // androidx.lifecycle.ProcessLifecycleOwnerInitializer
    // 这个provider之后初始化一次，但是在易盾加固后所有provider会在onCreate里重新调用一次
    // 所以如果是易盾加固包，这里就没必要先install了
    if (application.getClass().getName().equals("com.netease.nis.wrapper.MyApplication")) {
      Slog.d(TAG, "fixTantanYidun");
      provider.clear();
    }
  }

  public static Context createPackageContext(ApplicationInfo info) {
    try {
      return SandBoxCore.getContext()
          .createPackageContext(
              info.packageName, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
    } catch (Exception e) {
      e.printStackTrace();
    }
    return null;
  }

  private void installProviders(Context context, String processName, List<ProviderInfo> provider) {
    long origId = Binder.clearCallingIdentity();
    try {
      for (ProviderInfo providerInfo : provider) {
        try {
          if (processName.equals(providerInfo.processName) || providerInfo.multiprocess) {
            Slog.d(TAG, "installProviders:" + providerInfo);
            installProvider(SandBoxCore.mainThread(), context, providerInfo, null);
          }
        } catch (Throwable ignored) {
          ignored.printStackTrace();
        }
      }
    } finally {
      Binder.restoreCallingIdentity(origId);
      ContentProviderDelegate.init();
    }
  }

  public Object getPackageInfo() {
    return mBoundApplication.info;
  }

  public static void installProvider(
      Object mainThread, Context context, ProviderInfo providerInfo, Object holder)
      throws Throwable {
    Method installProvider =
        Reflector.findMethodByFirstName(mainThread.getClass(), "installProvider");
    if (installProvider != null) {
      installProvider.setAccessible(true);
      installProvider.invoke(mainThread, context, holder, providerInfo, false, true, true);
    }
  }

  private void fixSharedLibraryLoaders(ClassLoader cl) {
    try {
      Object classLoaders =
          BRBaseDexClassLoader.get(ContextCompat.class.getClassLoader()).sharedLibraryLoaders();
      BRBaseDexClassLoader.get(cl)._set_sharedLibraryLoaders(classLoaders);
    } catch (Exception e) {
      e.printStackTrace();
    }
  }
  private void loadXposed(Context context) {
    String vPackageName = getAppPackageName();
    String vProcessName = getAppProcessName();
    if (!TextUtils.isEmpty(vPackageName)
        && !TextUtils.isEmpty(vProcessName)
        && BXposedManager.get().isXPEnable()) {
      assert vPackageName != null;
      assert vProcessName != null;

      boolean isFirstApplication = vPackageName.equals(vProcessName);

      List<InstalledModule> installedModules = BXposedManager.get().getInstalledModules();
      List<InstalledModule> scopedModules = new ArrayList<>();
      for (InstalledModule installedModule : installedModules) {
        if (installedModule.enable && io.github.community.gtp.community.CommunityProtocol.scopeAllows(
            installedModule.scope, getUserId(), vPackageName)) {
          scopedModules.add(installedModule);
        }
      }
      if (!scopedModules.isEmpty()) {
        int loadedModules = 0;
        for (InstalledModule installedModule : scopedModules) {
          try {
            ApplicationInfo moduleApp = installedModule.getApplication();
            if (moduleApp == null) throw new IllegalStateException("模块安装记录缺失");
            File apk = new File(moduleApp.sourceDir);
            String identity = moduleIdentity(installedModule.packageName, apk);
            Log.i("GtpModuleLoader", "event=MODULE_LOAD " + identity
                + " guest=" + vPackageName + " user=" + getUserId()
                + " generation=" + getAppConfig().processGeneration);
            int callbacks = BcoreXposedLoader.loadModule(apk, moduleApp.nativeLibraryDir);
            loadedModules++;
            Log.i("GtpModuleLoader", "event=MODULE_LOAD_RESULT " + identity
                + " callbacks=" + callbacks);
          } catch (Throwable e) {
            e.printStackTrace();
          }
        }
        if (loadedModules > 0) {
          try {
            BcoreXposedLoader.onPackageLoad(
                vPackageName,
                vProcessName,
                context.getApplicationInfo(),
                isFirstApplication,
                context.getClassLoader());
          } catch (Throwable ignored) {
          }
        }
      }
    }
    if (SandBoxCore.get().isHideXposed()) {
      NativeCore.hideXposed();
    }
  }

  /** 在执行模块代码前记录宿主读取到的 APK 与当前签名证书，不把来源名称当作信任证明。 */
  private static String moduleIdentity(String packageName, File apk) throws Exception {
    PackageInfo info = SandBoxCore.getPackageManager().getPackageArchiveInfo(
        apk.getAbsolutePath(), PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
    if (info == null || !packageName.equals(info.packageName))
      throw new IllegalStateException("模块 APK 包名与安装记录不一致");
    android.content.pm.Signature[] signatures = info.signingInfo == null
        ? info.signatures : info.signingInfo.getApkContentsSigners();
    if (signatures == null || signatures.length == 0)
      throw new IllegalStateException("模块 APK 缺少签名证书");
    List<String> certs = new ArrayList<>(signatures.length);
    for (android.content.pm.Signature signature : signatures)
      certs.add(io.github.community.gtp.community.CommunityProtocol.sha256(signature.toByteArray()));
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[65536];
    try (FileInputStream input = new FileInputStream(apk)) {
      int count;
      while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
    }
    StringBuilder sha = new StringBuilder(64);
    for (byte value : digest.digest()) sha.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
    return "modulePackage=" + packageName + " apkSha256=" + sha + " signingCertSha256=" + certs;
  }

  @Override
  public IBinder getActivityThread() {
    return BRActivityThread.get(SandBoxCore.mainThread()).getApplicationThread();
  }

  @Override
  public void bindApplication() {
    if (!isInit()) {
      bindApplication(getAppPackageName(), getAppProcessName());
    }
  }

  @Override
  public void stopService(Intent intent) {
    AppServiceDispatcher.get().stopService(intent);
  }

  @Override
  public void restartJobService(String selfId) throws RemoteException {}

  @Override
  public IBinder acquireContentProviderClient(ProviderInfo providerInfo) throws RemoteException {
    if (!isInit()) {
      bindApplication(
          BActivityThread.getAppConfig().packageName, BActivityThread.getAppConfig().processName);
    }
    String[] split = providerInfo.authority.split(";");
    for (String auth : split) {
      ContentProviderClient contentProviderClient =
          mInitialApplication.getContentResolver().acquireContentProviderClient(auth);
      IInterface iInterface = BRContentProviderClient.get(contentProviderClient).mContentProvider();
      if (iInterface == null) continue;
      return iInterface.asBinder();
    }
    return null;
  }

  @Override
  public IBinder peekService(Intent intent) {
    return AppServiceDispatcher.get().peekService(intent);
  }

  @Override
  public void finishActivity(final IBinder token) {
    mH.post(
        () -> {
          Map<IBinder, Object> activities =
              BRActivityThread.get(SandBoxCore.mainThread()).mActivities();
          if (activities.isEmpty()) return;
          Object clientRecord = activities.get(token);
          if (clientRecord == null) return;
          Activity activity = getActivityByToken(token);

          while (activity.getParent() != null) {
            activity = activity.getParent();
          }

          int resultCode = BRActivity.get(activity).mResultCode();
          Intent resultData = BRActivity.get(activity).mResultData();
          ActivityManagerCompat.finishActivity(token, resultCode, resultData);
          BRActivity.get(activity)._set_mFinished(true);
        });
  }

  @Override
  public void handleNewIntent(final IBinder token, final Intent intent) {
    mH.post(
        () -> {
          Intent newIntent;
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            newIntent = BRReferrerIntent.get()._new(intent, SandBoxCore.getHostPkg());
          } else {
            newIntent = intent;
          }
          Object mainThread = SandBoxCore.mainThread();
          if (BRActivityThread.get(SandBoxCore.mainThread())._check_performNewIntents(null, null)
              != null) {
            BRActivityThread.get(mainThread)
                .performNewIntents(token, Collections.singletonList(newIntent));
          } else if (BRActivityThreadNMR1.get(mainThread)
                  ._check_performNewIntents(null, null, false)
              != null) {
            BRActivityThreadNMR1.get(mainThread)
                .performNewIntents(token, Collections.singletonList(newIntent), true);
          } else if (BRActivityThreadQ.get(mainThread)._check_handleNewIntent(null, null) != null) {
            BRActivityThreadQ.get(mainThread)
                .handleNewIntent(token, Collections.singletonList(newIntent));
          } else if (BRActivityThreadR.get(mainThread)._check_handleNewIntent(null, null) != null) {
            BRActivityThreadR.get(mainThread)
                .handleNewIntent(
                    (ActivityClientRecord)
                        BRActivityThread.get(SandBoxCore.mainThread()).getActivityClient(token),
                    Collections.singletonList(newIntent));
          }
        });
  }

  @Override
  public void scheduleReceiver(ReceiverData data) throws RemoteException {
    if (!isInit()) {
      bindApplication();
    }
    mH.post(
        () -> {
          BroadcastReceiver mReceiver = null;
          Intent intent = data.intent;
          ActivityInfo activityInfo = data.activityInfo;
          BroadcastReceiver.PendingResult pendingResult = data.data.build();
          com.hello.sandbox.entity.am.BroadcastCompletionTokens.register(
              data.data.mToken, data.data.mBToken);

          try {
            Context baseContext = mInitialApplication.getBaseContext();
            ClassLoader classLoader = baseContext.getClassLoader();
            intent.setExtrasClassLoader(classLoader);

            mReceiver = (BroadcastReceiver) classLoader.loadClass(activityInfo.name).newInstance();
            BRBroadcastReceiver.get(mReceiver).setPendingResult(pendingResult);
            mReceiver.onReceive(baseContext, intent);
            BroadcastReceiver.PendingResult finish =
                BRBroadcastReceiver.get(mReceiver).getPendingResult();
            if (finish != null) {
              finish.finish();
            }
          } catch (Throwable throwable) {
            throwable.printStackTrace();
            Slog.e(TAG, "Error receiving broadcast " + intent + " in " + mReceiver);
          }
        });
  }

  public static Activity getActivityByToken(IBinder token) {
    Map<IBinder, Object> iBinderObjectMap =
        BRActivityThread.get(SandBoxCore.mainThread()).mActivities();
    return BRActivityThreadActivityClientRecord.get(iBinderObjectMap.get(token)).activity();
  }

  private void onBeforeCreateApplication(String packageName, String processName, Context context) {
    for (AppLifecycleCallback appLifecycleCallback : SandBoxCore.get().getAppLifecycleCallbacks()) {
      appLifecycleCallback.beforeCreateApplication(
          packageName, processName, context, BActivityThread.getUserId());
    }
  }

  private void onBeforeApplicationOnCreate(
      String packageName, String processName, Application application) {
    for (AppLifecycleCallback appLifecycleCallback : SandBoxCore.get().getAppLifecycleCallbacks()) {
      appLifecycleCallback.beforeApplicationOnCreate(
          packageName, processName, application, BActivityThread.getUserId());
    }
  }

  private void onAfterApplicationOnCreate(
      String packageName, String processName, Application application) {
    for (AppLifecycleCallback appLifecycleCallback : SandBoxCore.get().getAppLifecycleCallbacks()) {
      appLifecycleCallback.afterApplicationOnCreate(
          packageName, processName, application, BActivityThread.getUserId());
    }
  }

  public static class AppBindData {
    String processName;
    ApplicationInfo appInfo;
    List<ProviderInfo> providers;
    Object info;
  }
}
