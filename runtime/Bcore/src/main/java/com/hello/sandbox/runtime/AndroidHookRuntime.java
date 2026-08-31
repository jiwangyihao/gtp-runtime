package com.hello.sandbox.runtime;

import android.os.SystemClock;
import android.app.Activity;
import android.util.Log;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.core.NativeCore;
import com.hello.sandbox.entity.pm.PackageInstallation;
import com.hello.sandbox.app.configuration.AppLifecycleCallback;
import io.github.community.gtp.hook.ActivePollBudget;
import io.github.community.gtp.hook.DefaultHookRuntime;
import io.github.community.gtp.hook.EngineAdapter;
import io.github.community.gtp.hook.EngineAdapterFactory;
import io.github.community.gtp.hook.EngineAdapterSpec;
import io.github.community.gtp.hook.EngineTargetIdentity;
import io.github.community.gtp.hook.HookRuntimeLease;
import io.github.community.gtp.hook.HookRuntimeResult;
import io.github.community.gtp.hook.HookRuntimeStatus;
import io.github.community.gtp.hook.LibraryKind;
import io.github.community.gtp.hook.LibraryReady;
import io.github.community.gtp.provider.GuestSessionRef;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.ArrayList;
import java.util.List;
import io.github.community.gtp.translation.TranslationRule;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import top.canyie.pine.Pine;
import top.canyie.pine.callback.MethodHook;

/** Android adapter for the substrate-neutral D2 Hook Runtime. */
public final class AndroidHookRuntime {
  public static final String TAG = "GtpHookRuntime";
  private static final String TARGET_PACKAGE = "jp.gree_ent.mushoku";
  private static final String PROFILE = "mushoku-v828343-d3";
  private static final String SIGNATURE = "1cba3db0e2ec409155182f6ad5017eca136286e34ce04b0706eb22431229713d";
  private static final String METADATA_MEMBER = "assets/bin/Data/Managed/Metadata/global-metadata.dat";
  private static final EngineAdapterSpec SPEC = new EngineAdapterSpec(
      TARGET_PACKAGE, 828343, "1.0.8", PROFILE, SIGNATURE,
      "880ead35b3e1989a9719fef751be4e26a02dda01526732593ca1eb32f5aa41c0",
      "dd6b7d33905ec6a3b18415d88bb7968442541132",
      "7bd6fe429f8b87c744367bef05c224681d59eee128abefbd2077ac50f2509ddf",
      "f2412b796017babe894fde3224e9eff6f0cdb2db",
      "dff1582fd495b54699be91c624731178c6d7b39a3423871d7ab0a21c936c4562");
  private static final DefaultHookRuntime RUNTIME =
      new DefaultHookRuntime(AndroidGuestSessionRuntime.registry(), new Factory());
  private static final AtomicBoolean WATCHING = new AtomicBoolean();
  private static HookRuntimeLease lease;
  private static MushokuIl2CppAdapter adapter;
  private static final AtomicBoolean ACTIVITY_RESUMED = new AtomicBoolean();
  private static final AtomicBoolean LIFECYCLE_REGISTERED = new AtomicBoolean();
  private static final AtomicBoolean TEXT_STATE_REPORTED = new AtomicBoolean();
  private static final AppLifecycleCallback LIFECYCLE_CALLBACK =
      new AppLifecycleCallback() {
        @Override public void onActivityResumed(Activity activity) {
          ACTIVITY_RESUMED.set(true);
        }

        @Override public void onActivityPaused(Activity activity) {
          ACTIVITY_RESUMED.set(false);
        }
      };

  private AndroidHookRuntime() {}

  /** Called after NativeCore.init and before the guest Application is created. */
  public static synchronized void startIfSupported() {
    GuestSessionRef session = AndroidGuestSessionRuntime.requireSession();
    if (!TARGET_PACKAGE.equals(session.packageName())) {
      Log.i(TAG, event("ADAPTER_SKIPPED", session, "reason=package"));
      return;
    }
    PackageInstallation installation = SandBoxCore.getBPackageManager()
        .getPackageInstallation(session.packageName(), session.virtualUserId());
    if (installation == null) {
      Log.e(TAG, event("ADAPTER_REJECTED", session, "reason=installation-missing"));
      return;
    }
    try {
      EngineTargetIdentity target = new EngineTargetIdentity(
          installation.packageName,
          installation.versionCode,
          installation.versionName,
          installation.signatureSha256,
          installation.gameProfileRef == null ? "" : installation.gameProfileRef,
          sha256ZipEntry(new File(installation.baseCodePath), METADATA_MEMBER));
      HookRuntimeResult opened = RUNTIME.open(session, target, SPEC);
      if (!opened.isSuccess()) {
        Log.e(TAG, event("ADAPTER_REJECTED", session,
            "reason=" + opened.failure()
                + " actualVersionCode=" + installation.versionCode
                + " actualVersionName=" + installation.versionName
                + " actualProfile=" + installation.gameProfileRef
                + " actualSignatures=" + installation.signatureSha256
                + " actualMetadata=" + target.metadataSha256()
                + " expectedProfile=" + SPEC.gameProfileRef()
                + " expectedMetadata=" + SPEC.metadataSha256()));
        return;
      }
      lease = opened.lease();
      File il2cppFile = new File(installation.nativeLibraryDir, "libil2cpp.so");
      String il2cppBuildId = NativeCore.readElfBuildId(il2cppFile.getAbsolutePath());
      String il2cppSha256 = sha256(il2cppFile);
      if (!SPEC.buildId(LibraryKind.IL2CPP).equalsIgnoreCase(il2cppBuildId)
          || !SPEC.sha256(LibraryKind.IL2CPP).equalsIgnoreCase(il2cppSha256)) {
        throw new IllegalStateException("IL2CPP artifact identity rejected before init");
      }
      int observer = NativeCore.installHookRuntimeObserver();
      if (observer != 0) throw new IllegalStateException("linker observer code=" + observer);
      String initObserver = NativeCore.installIl2CppInitObserver(il2cppFile.getAbsolutePath());
      if (initObserver == null || !initObserver.startsWith("status=prepared")) {
        throw new IllegalStateException(initObserver == null ? "init observer null" : initObserver);
      }
      Log.i(TAG, event("OBSERVER_READY", session, "profile=" + PROFILE));
      TEXT_STATE_REPORTED.set(false);
      registerLifecycleCallback();
      if (WATCHING.compareAndSet(false, true)) {
        Thread watcher = new Thread(() -> watch(session), "gtp-hook-runtime");
        watcher.setDaemon(true);
        watcher.start();
      }
    } catch (Throwable error) {
      Log.e(TAG, event("ADAPTER_REJECTED", session, "reason=" + error), error);
      stop();
    }
  }

  public static synchronized void stop() {
    unregisterLifecycleCallback();
    WATCHING.set(false);
    NativeCore.resetHookRuntimeObserver();
    NativeCore.uninstallIl2CppInitObserver();
    GuestSessionRef session = AndroidGuestSessionRuntime.currentSession();
    if (lease != null) {
      lease.close();
      lease = null;
    }
    adapter = null;
    if (session != null) RUNTIME.stop(session);
    Log.i(TAG, session == null ? "event=RUNTIME_STOPPED" : event("RUNTIME_STOPPED", session, ""));
  }

  private static void watch(GuestSessionRef session) {
    ActivePollBudget budget = new ActivePollBudget(4_800);
    boolean hooksInstalled = false;
    while (WATCHING.get() && !budget.exhausted()) {
      String[] events = NativeCore.drainHookRuntimeEvents();
      if (events != null) for (String encoded : events) consume(session, encoded);
      MushokuIl2CppAdapter currentAdapter;
      HookRuntimeLease currentLease;
      synchronized (AndroidHookRuntime.class) {
        currentAdapter = adapter;
        currentLease = lease;
      }
      if (currentLease == null) break;
      if (currentLease.state().status() == HookRuntimeStatus.READY
          && BActivityThread.getApplication() != null
          && NativeCore.isIl2CppInitialized()) {
        try {
          if (currentAdapter == null) throw new IllegalStateException("adapter missing");
          currentAdapter.installHooks();
          hooksInstalled = true;
        } catch (Throwable error) {
          Log.e(TAG, event("ADAPTER_COMPLETION_FAILED", session, "error=" + error), error);
          stop();
        }
        break;
      }
      budget.record(ACTIVITY_RESUMED.get());
      SystemClock.sleep(25L);
    }
    if (!hooksInstalled && WATCHING.get() && budget.exhausted()) {
      Log.e(TAG, event("ADAPTER_RUNTIME_TIMEOUT", session,
          "activePolls=4800 initState=" + NativeCore.readIl2CppInitState()));
      stop();
    }
    if (hooksInstalled && WATCHING.get()) {
      textEventLoop(session);
    }
    WATCHING.set(false);
    unregisterLifecycleCallback();
  }

  private static void textEventLoop(GuestSessionRef session) {
    while (WATCHING.get()) {
      String[] events = NativeCore.drainIl2CppTextEvents();
      if (events != null) {
        for (String encoded : events) {
          if (encoded == null) continue;
          String[] fields = encoded.split("\\t", -1);
          if (fields.length != 5) continue;
          String source = sanitize(fields[2]);
          String target = sanitize(fields[3]);
          String name = "1".equals(fields[1]) ? "TEXT_REPLACED" : "TEXT_OBSERVED";
          Log.i(TAG, event(name, session,
              "rule=" + fields[0] + " source=" + source + " target=" + target
                  + " tid=" + fields[4]));
          if (fields[0].startsWith("GenerateTextMesh:")
              && TEXT_STATE_REPORTED.compareAndSet(false, true)) {
            Log.i(TAG, event("TEXT_HOOK_STATE", session,
                NativeCore.readIl2CppTextHookState()));
          }
        }
      }
      SystemClock.sleep(50L);
    }
  }

  private static String sanitize(String value) {
    if (value == null) return "";
    String safe = value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    return safe.length() <= 160 ? safe : safe.substring(0, 160);
  }

  private static void registerLifecycleCallback() {
    if (LIFECYCLE_REGISTERED.compareAndSet(false, true)) {
      SandBoxCore.get().addAppLifecycleCallback(LIFECYCLE_CALLBACK);
    }
  }

  private static void unregisterLifecycleCallback() {
    ACTIVITY_RESUMED.set(false);
    if (LIFECYCLE_REGISTERED.compareAndSet(true, false)) {
      SandBoxCore.get().removeAppLifecycleCallback(LIFECYCLE_CALLBACK);
    }
  }

  private static void consume(GuestSessionRef session, String encoded) {
    try {
      String[] parts = encoded.split("\\t", 7);
      if (parts.length != 7) return;
      if (!"POST".equals(parts[1]) && !"EXISTING".equals(parts[1])) return;
      LibraryKind kind = "UNITY".equals(parts[0]) ? LibraryKind.UNITY : LibraryKind.IL2CPP;
      File library = new File(parts[6]);
      String buildId = NativeCore.readElfBuildId(library.getAbsolutePath());
      if (buildId == null || buildId.isEmpty()) throw new IllegalStateException("missing ELF build ID");
      LibraryReady ready = new LibraryReady(
          session, kind, library.getAbsolutePath(), buildId, sha256(library),
          Long.parseUnsignedLong(parts[2], 16), Long.parseLong(parts[5]));
      HookRuntimeResult result;
      synchronized (AndroidHookRuntime.class) {
        result = lease == null ? null : lease.onLibraryReady(ready);
      }
      Log.i(TAG, event("LIBRARY_READY", session,
          "library=" + kind + " status=" + (result == null ? "closed" : result.status())
              + " buildId=" + buildId));
    } catch (Throwable error) {
      Log.e(TAG, event("LIBRARY_EVENT_FAILED", session, "error=" + error), error);
    }
  }

  private static String sha256ZipEntry(File archive, String member) {
    if (!archive.isFile()) throw new IllegalStateException("missing base APK " + archive);
    try (ZipFile zip = new ZipFile(archive)) {
      ZipEntry entry = zip.getEntry(member);
      if (entry == null) throw new IllegalStateException("missing metadata member " + member);
      try (InputStream input = zip.getInputStream(entry)) { return sha256(input); }
    } catch (Exception error) {
      throw new IllegalStateException("cannot hash " + member + " in " + archive, error);
    }
  }

  private static String sha256(File file) {
    if (!file.isFile()) throw new IllegalStateException("missing library " + file);
    try (FileInputStream input = new FileInputStream(file)) { return sha256(input); }
    catch (Exception error) { throw new IllegalStateException("cannot hash " + file, error); }
  }

  private static String sha256(InputStream input) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[64 * 1024];
    int count;
    while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
    StringBuilder value = new StringBuilder(64);
    for (byte b : digest.digest()) value.append(String.format(Locale.ROOT, "%02x", b & 0xff));
    return value.toString();
  }

  private static String event(String name, GuestSessionRef session, String fields) {
    return "event=" + name + " session=" + session.sessionId()
        + " generation=" + session.processGeneration() + " package=" + session.packageName()
        + " process=" + session.processName() + (fields.isEmpty() ? "" : " " + fields);
  }

  private static final class Factory implements EngineAdapterFactory {
    @Override public EngineAdapter create(GuestSessionRef session, EngineAdapterSpec spec) {
      MushokuIl2CppAdapter created = new MushokuIl2CppAdapter(session);
      synchronized (AndroidHookRuntime.class) { adapter = created; }
      return created;
    }
  }

  private static final class MushokuIl2CppAdapter implements EngineAdapter {
    private final GuestSessionRef session;
    private final AtomicLong javaCalls = new AtomicLong();
    private MethodHook.Unhook javaUnhook;
    private boolean nativeInstalled;
    private boolean textInstalled;
    private String il2cppPath;
    private final AtomicBoolean inspectionComplete = new AtomicBoolean();

    MushokuIl2CppAdapter(GuestSessionRef session) { this.session = session; }

    @Override public void onReady(EngineAdapterSpec spec, LibraryReady unity, LibraryReady il2cpp)
        throws Exception {
      il2cppPath = il2cpp.path();
      Log.i(TAG, event("ADAPTER_TARGET_VERIFIED", session,
          "metadataVersion=31 selector=TMPro.TMP_Text.OnEnable/m_text+set_text"));
    }

    void installHooks() throws Exception {
      NativeCore.captureIl2CppAdapter(il2cppPath);
      String inspection = NativeCore.inspectIl2CppAdapter(
          il2cppPath, "Unity.TextMeshPro.dll", "TMPro", "TMP_Text", "set_text", 1);
      if (inspection == null || !inspection.startsWith("status=ok")) {
        throw new IllegalStateException(inspection == null ? "inspection null" : inspection);
      }
      String nativeResult = NativeCore.readIl2CppProbeState();
      nativeInstalled = nativeResult != null && nativeResult.startsWith("status=installed");
      if (!nativeInstalled) throw new IllegalStateException("native probe " + nativeResult);
      long calls = stateField(nativeResult, "calls");
      long exits = stateField(nativeResult, "exits");
      long maxDepth = stateField(nativeResult, "maxDepth");
      long currentDepth = stateField(nativeResult, "currentDepth");
      if (calls < 1 || calls != exits || maxDepth != 1 || currentDepth != 0) {
        throw new IllegalStateException("native probe rejected " + nativeResult);
      }
      installTextHook();
      installJavaProbe();
      inspectionComplete.set(true);
      Log.i(TAG, event("ADAPTER_READY", session,
          "metadataVersion=31 selector=TMPro.TMP_Text.set_text initState="
              + NativeCore.readIl2CppInitState() + " nativeProbe=" + nativeResult
              + " textHook=" + NativeCore.readIl2CppTextHookState()
              + " inspection=" + inspection));
    }

    private void installTextHook() throws Exception {
      MushokuRulePack pack = MushokuRulePack.load(SandBoxCore.getContext());
      List<TranslationRule> rules = pack.rules();
      List<String> sources = new ArrayList<>(rules.size());
      List<String> targets = new ArrayList<>(rules.size());
      List<String> ids = new ArrayList<>(rules.size());
      for (TranslationRule rule : rules) {
        sources.add(rule.source());
        targets.add(rule.target());
        ids.add(rule.id());
      }
      NativeCore.configureIl2CppTextRules(
          sources.toArray(new String[0]), targets.toArray(new String[0]),
          ids.toArray(new String[0]));
      String result = NativeCore.installIl2CppTextHook(
          il2cppPath, "Unity.TextMeshPro.dll", "TMPro", "TMP_Text", "set_text", 1);
      textInstalled = result != null && result.startsWith("status=installed")
          && result.contains("onEnablePointer=") && result.contains("field=m_text");
      if (!textInstalled) throw new IllegalStateException("text hook " + result);
      Log.i(TAG, event("TEXT_HOOK_READY", session,
          "rules=" + rules.size() + " license=" + pack.license() + " result=" + result));
    }

    private void installJavaProbe() throws Exception {
      if (BActivityThread.getApplication() == null) {
        throw new IllegalStateException("guest Application is not ready");
      }
      ClassLoader loader = BActivityThread.getApplication().getClassLoader();
      Class<?> activity = Class.forName("com.unity3d.player.UnityPlayerActivity", false, loader);
      Method onResume = activity.getDeclaredMethod("onResume");
      javaUnhook = Pine.hook(onResume, new MethodHook() {
        @Override public void beforeCall(Pine.CallFrame callFrame) {
          long count = javaCalls.incrementAndGet();
          Log.i(TAG, event("JAVA_HOOK_ENTER", session,
              "method=UnityPlayerActivity.onResume count=" + count
                  + " thread=" + Thread.currentThread().getId()
                  + " tid=" + android.os.Process.myTid()));
        }
        @Override public void afterCall(Pine.CallFrame callFrame) {
          Log.i(TAG, event("JAVA_HOOK_EXIT", session,
              "method=UnityPlayerActivity.onResume count=" + javaCalls.get()
                  + " thread=" + Thread.currentThread().getId()
                  + " tid=" + android.os.Process.myTid()));
        }
      });
    }

    private static long stateField(String state, String name) {
      if (state == null) return -1;
      int start = state.indexOf(name + "=");
      if (start < 0) return -1;
      start += name.length() + 1;
      int end = state.indexOf(' ', start);
      try {
        return Long.parseLong(end < 0 ? state.substring(start) : state.substring(start, end));
      } catch (NumberFormatException ignored) {
        return -1;
      }
    }

    private void uninstallJavaProbe() {
      if (javaUnhook != null) { javaUnhook.unhook(); javaUnhook = null; }
    }

    @Override public void onStop() {
      uninstallJavaProbe();
      NativeCore.uninstallIl2CppInitObserver();
      if (textInstalled) {
        String textState = NativeCore.readIl2CppTextHookState();
        NativeCore.uninstallIl2CppTextHook();
        textInstalled = false;
        Log.i(TAG, event("TEXT_HOOK_STOPPED", session,
            textState == null ? "state=null" : textState));
      }
      if (nativeInstalled) {
        String state = NativeCore.readIl2CppProbeState();
        NativeCore.uninstallIl2CppProbe();
        nativeInstalled = false;
        Log.i(TAG, event("NATIVE_HOOK_STOPPED", session, state == null ? "state=null" : state));
      }
      Log.i(TAG, event("ADAPTER_STOPPED", session, "javaCalls=" + javaCalls.get()));
    }
  }
}
