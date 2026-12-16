package io.github.community.gtp.runtime;

import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.engine.GtpEngineNative;
import io.github.community.gtp.hook.ActivePollBudget;
import io.github.community.gtp.hook.DefaultHookRuntime;
import io.github.community.gtp.hook.ElfLibraryInspector;
import io.github.community.gtp.hook.EngineAdapter;
import io.github.community.gtp.hook.EngineAdapterFactory;
import io.github.community.gtp.hook.EngineAdapterSpec;
import io.github.community.gtp.hook.EngineTargetIdentity;
import io.github.community.gtp.hook.GameAdapterProfile;
import io.github.community.gtp.hook.HookRuntimeLease;
import io.github.community.gtp.hook.HookRuntimeResult;
import io.github.community.gtp.hook.HookRuntimeStatus;
import io.github.community.gtp.hook.InstalledEngineArtifacts;
import io.github.community.gtp.hook.LibraryKind;
import io.github.community.gtp.hook.LibraryReady;
import io.github.community.gtp.hook.SupportedEngineCatalog;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.translation.TranslationRule;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Substrate-neutral Unity IL2CPP translation runtime shared by Non-Root Bcore virtual container
 * sessions and Root/LSPosed standard Xposed direct sessions.
 */
public final class GtpTranslationRuntime {
  public static final String TAG = "GtpHookRuntime";

  private static final AtomicBoolean ACTIVITY_RESUMED = new AtomicBoolean();
  private static final AtomicLong LIFECYCLE_RESUMES = new AtomicLong();
  private static final AtomicBoolean TEXT_STATE_REPORTED = new AtomicBoolean();

  private static volatile GtpRuntimeHostBridge activeBridge;
  private static DefaultHookRuntime runtime;
  private static HookRuntimeLease lease;
  private static UnityIl2CppAdapter adapter;
  private static TargetInstallationInfo activeInstallation;
  private static List<TranslationPackData> selectedPacks = Collections.emptyList();

  private static final GtpRuntimeHostBridge.ActivityLifecycleSink LIFECYCLE_SINK =
      new GtpRuntimeHostBridge.ActivityLifecycleSink() {
        @Override public void onActivityResumed(Activity activity) {
          ACTIVITY_RESUMED.set(true);
          GuestUiTranslation.onActivityResumed(activity);
          GtpRuntimeHostBridge bridge = activeBridge;
          GuestSessionRef session = bridge == null ? null : bridge.currentSession();
          if (session != null) {
            long count = LIFECYCLE_RESUMES.incrementAndGet();
            Log.i(TAG, event("LIFECYCLE_RESUMED", session,
                "mode=" + bridge.modeTag()
                    + " activity=" + activity.getClass().getName()
                    + " count=" + count + " thread=" + Thread.currentThread().getId()
                    + " tid=" + android.os.Process.myTid()));
          }
        }

        @Override public void onActivityPaused(Activity activity) {
          ACTIVITY_RESUMED.set(false);
          GuestUiTranslation.onActivityPaused(activity);
        }
      };

  private GtpTranslationRuntime() {}

  public static synchronized void start(GtpRuntimeHostBridge bridge) {
    if (bridge == null) throw new IllegalArgumentException("bridge must not be null");
    GuestSessionRef session = bridge.currentSession();
    if (session == null) {
      Log.e(TAG, "event=ADAPTER_REJECTED mode=" + bridge.modeTag() + " reason=session-missing");
      return;
    }
    if (activeBridge != null) {
      if (session.equals(activeBridge.currentSession())) return;
      stop();
    }
    try {
      TargetInstallationInfo installation = bridge.targetInstallation();
      if (installation == null) {
        Log.e(TAG, event("ADAPTER_REJECTED", session,
            "mode=" + bridge.modeTag() + " reason=installation-missing"));
        return;
      }
      GameAdapterProfile game = bridge.startupProfile();
      if (game == null) {
        Log.i(TAG, event("ADAPTER_SKIPPED", session,
            "mode=" + bridge.modeTag() + " reason=no-selected-translation-pack"));
        return;
      }
      GtpEngineNative.load(bridge.moduleApkPath());

      String profile = game.gameProfileRef();
      if (SupportedEngineCatalog.find(profile) == null) {
        throw new IllegalArgumentException("unsupported engine " + profile);
      }

      InstalledEngineArtifacts artifacts = InstalledEngineArtifacts.read(new File(installation.baseCodePath),
          installation.splits(), installation.nativeDirectory());

      String unityBuildId = resolveBuildId(artifacts.unityPath, artifacts.unityBuildId);
      String il2cppBuildId = resolveBuildId(artifacts.il2cppPath, artifacts.il2cppBuildId);

      EngineTargetIdentity target = new EngineTargetIdentity(
          installation.packageName, installation.versionCode, installation.versionName,
          installation.signatureSha256, profile, artifacts.metadataSha256);
      EngineAdapterSpec spec = game.bind(
          target, artifacts.metadataVersion,
          unityBuildId, artifacts.unitySha256,
          il2cppBuildId, artifacts.il2cppSha256);

      activeBridge = bridge;
      activeInstallation = installation;
      runtime = new DefaultHookRuntime(bridge.sessionRegistry(), new Factory());

      HookRuntimeResult opened = runtime.open(session, target, spec);
      if (!opened.isSuccess()) {
        Log.e(TAG, event("ADAPTER_REJECTED", session,
            "mode=" + bridge.modeTag()
                + " reason=" + opened.failure()
                + " actualVersionCode=" + installation.versionCode
                + " actualVersionName=" + installation.versionName
                + " actualEngine=" + profile
                + " actualSignatures=" + installation.signatureSha256
                + " actualMetadata=" + target.metadataSha256()
                + " expectedProfile=" + spec.gameProfileRef()
                + " expectedMetadata=" + spec.metadataSha256()));
        clearState();
        return;
      }
      lease = opened.lease();
      String initObserver = GtpEngineNative.installIl2CppInitObserver(artifacts.il2cppPath);
      if (initObserver == null || !initObserver.startsWith("status=prepared")) {
        throw new IllegalStateException(initObserver == null ? "init observer null" : initObserver);
      }
      int observer = GtpEngineNative.installHookRuntimeObserver();
      if (observer != 0) throw new IllegalStateException("linker observer code=" + observer);

      Log.i(TAG, event("OBSERVER_READY", session,
          "mode=" + bridge.modeTag() + " profile=" + profile
              + " il2cppPath=" + artifacts.il2cppPath));
      TEXT_STATE_REPORTED.set(false);
      LIFECYCLE_RESUMES.set(0);
      bridge.registerActivityLifecycle(LIFECYCLE_SINK);
      Thread watcher = new Thread(() -> watch(bridge, session), "gtp-hook-runtime");
      watcher.setDaemon(true);
      watcher.start();
    } catch (Throwable error) {
      Log.e(TAG, event("ADAPTER_REJECTED", session,
          "mode=" + bridge.modeTag() + " reason=" + error), error);
      stop();
    }
  }

  public static synchronized void stop() {
    GuestUiTranslation.stop();
    ACTIVITY_RESUMED.set(false);
    GtpRuntimeHostBridge bridge = activeBridge;
    if (bridge != null) {
      try {
        bridge.unregisterActivityLifecycle();
      } catch (Throwable ignored) {
      }
    }
    activeBridge = null;
    if (GtpEngineNative.isLoaded()) {
      GtpEngineNative.resetHookRuntimeObserver();
      GtpEngineNative.uninstallIl2CppInitObserver();
    }
    GuestSessionRef session = bridge == null ? null : bridge.currentSession();
    if (lease != null) {
      lease.close();
      lease = null;
    }
    if (runtime != null && session != null) {
      runtime.stop(session);
    }
    clearState();
    Log.i(TAG, session == null ? "event=RUNTIME_STOPPED" : event("RUNTIME_STOPPED", session, ""));
  }

  private static void clearState() {
    adapter = null;
    activeInstallation = null;
    selectedPacks = Collections.emptyList();
    runtime = null;
    activeBridge = null;
  }

  private static String resolveBuildId(String path, String parsedBuildId) {
    if (parsedBuildId != null && !parsedBuildId.isEmpty()) return parsedBuildId;
    if (!ElfLibraryInspector.isApkEmbeddedPath(path)) {
      String nativeId = GtpEngineNative.readElfBuildId(path);
      if (nativeId != null && !nativeId.isEmpty()) return nativeId;
    }
    return parsedBuildId;
  }

  private static void watch(GtpRuntimeHostBridge bridge, GuestSessionRef session) {
    ActivePollBudget budget = new ActivePollBudget(4_800);
    try {
      List<TranslationPackData> verified = bridge.loadSelectedPacks();
      if (verified == null || verified.isEmpty()) throw new IllegalStateException("assignment has no verified packs");
      synchronized (GtpTranslationRuntime.class) {
        if (activeBridge != bridge) return;
        selectedPacks = verified;
      }
      while (activeBridge == bridge && !budget.exhausted()) {
        String[] events;
        synchronized (GtpTranslationRuntime.class) {
          if (activeBridge != bridge) return;
          events = GtpEngineNative.drainHookRuntimeEvents();
        }
        if (events != null) for (String encoded : events) consume(bridge, session, encoded);
        boolean ready;
        synchronized (GtpTranslationRuntime.class) {
          if (activeBridge != bridge) return;
          ready = lease.state().status() == HookRuntimeStatus.READY && bridge.isApplicationCreated()
              && GtpEngineNative.isIl2CppInitialized();
          if (ready) adapter.installHooks(bridge);
        }
        if (ready) { textEventLoop(bridge, session); return; }
        budget.record(ACTIVITY_RESUMED.get());
        SystemClock.sleep(25L);
      }
      synchronized (GtpTranslationRuntime.class) {
        if (activeBridge != bridge) return;
        Log.e(TAG, event("ADAPTER_RUNTIME_TIMEOUT", session, "mode=" + bridge.modeTag()
            + " activePolls=4800 initState=" + GtpEngineNative.readIl2CppInitState()));
        stop();
      }
    } catch (Throwable error) {
      synchronized (GtpTranslationRuntime.class) {
        if (activeBridge != bridge) return;
        Log.e(TAG, event("ADAPTER_COMPLETION_FAILED", session,
            "mode=" + bridge.modeTag() + " error=" + error), error);
        stop();
      }
    }
  }

  private static void textEventLoop(GtpRuntimeHostBridge bridge, GuestSessionRef session) {
    while (activeBridge == bridge) {
      String[] events;
      synchronized (GtpTranslationRuntime.class) {
        if (activeBridge != bridge) return;
        events = GtpEngineNative.drainIl2CppTextEvents();
      }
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
          if ("1".equals(fields[1]) && TEXT_STATE_REPORTED.compareAndSet(false, true)) {
            Log.i(TAG, event("TEXT_HOOK_STATE", session,
                GtpEngineNative.readIl2CppTextHookState()));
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

  private static void consume(GtpRuntimeHostBridge bridge, GuestSessionRef session, String encoded) {
    try {
      String[] parts = encoded.split("\\t", 7);
      if (parts.length != 7) return;
      if (!"POST".equals(parts[1]) && !"EXISTING".equals(parts[1])) return;
      LibraryKind kind = "UNITY".equals(parts[0]) ? LibraryKind.UNITY : LibraryKind.IL2CPP;
      String libraryPath = parts[6];
      ElfLibraryInspector.Inspection inspection = ElfLibraryInspector.inspect(libraryPath);
      String buildId = resolveBuildId(libraryPath, inspection.buildId);
      if (buildId == null || buildId.isEmpty()) {
        throw new IllegalStateException("missing ELF build ID for " + libraryPath);
      }
      LibraryReady ready = new LibraryReady(
          session, kind, libraryPath, buildId, inspection.sha256,
          Long.parseUnsignedLong(parts[2], 16), Long.parseLong(parts[5]));
      HookRuntimeResult result;
      synchronized (GtpTranslationRuntime.class) {
        if (activeBridge != bridge) return;
        result = lease.onLibraryReady(ready);
      }
      Log.i(TAG, event("LIBRARY_READY", session,
          "library=" + kind + " status=" + result.status()
              + " buildId=" + buildId));
    } catch (Throwable error) {
      Log.e(TAG, event("LIBRARY_EVENT_FAILED", session, "error=" + error), error);
    }
  }

  public static String event(String name, GuestSessionRef session, String fields) {
    return "event=" + name + " session=" + session.sessionId()
        + " generation=" + session.processGeneration() + " package=" + session.packageName()
        + " process=" + session.processName() + (fields.isEmpty() ? "" : " " + fields);
  }

  private static final class Factory implements EngineAdapterFactory {
    @Override public EngineAdapter create(GuestSessionRef session, EngineAdapterSpec spec) {
      if (!"unity-il2cpp-tmp".equals(spec.gameProfileRef())) {
        throw new IllegalArgumentException("unsupported engine " + spec.gameProfileRef());
      }
      UnityIl2CppAdapter created = new UnityIl2CppAdapter(session);
      synchronized (GtpTranslationRuntime.class) {
        adapter = created;
      }
      return created;
    }
  }

  private static final class UnityIl2CppAdapter implements EngineAdapter {
    private final GuestSessionRef session;
    private boolean nativeInstalled;
    private boolean textInstalled;
    private String il2cppPath;

    UnityIl2CppAdapter(GuestSessionRef session) {
      this.session = session;
    }

    @Override public void onReady(EngineAdapterSpec spec, LibraryReady unity, LibraryReady il2cpp) {
      il2cppPath = il2cpp.path();
      Log.i(TAG, event("ADAPTER_TARGET_VERIFIED", session,
          "metadataVersion=31 selector=TMPro.TMP_Text.m_text+set_text+ParseInputText lifecycle=TMP-only-MaskableGraphic.OnEnable"));
    }

    void installHooks(GtpRuntimeHostBridge bridge) throws Exception {
      GtpEngineNative.captureIl2CppAdapter(il2cppPath);
      String inspection = GtpEngineNative.inspectIl2CppAdapter(
          il2cppPath, "Unity.TextMeshPro.dll", "TMPro", "TMP_Text", "set_text", 1);
      if (inspection == null || !inspection.startsWith("status=ok")) {
        throw new IllegalStateException(inspection == null ? "inspection null" : inspection);
      }
      String nativeResult = GtpEngineNative.readIl2CppProbeState();
      nativeInstalled = nativeResult != null && nativeResult.startsWith("status=installed");
      if (!nativeInstalled) throw new IllegalStateException("native probe " + nativeResult);
      long calls = stateField(nativeResult, "calls");
      long exits = stateField(nativeResult, "exits");
      long maxDepth = stateField(nativeResult, "maxDepth");
      long currentDepth = stateField(nativeResult, "currentDepth");
      if (calls < 1 || calls != exits || maxDepth != 1 || currentDepth != 0) {
        throw new IllegalStateException("native probe rejected " + nativeResult);
      }
      installTextHook(bridge);
      Log.i(TAG, event("ADAPTER_READY", session,
          "mode=" + bridge.modeTag()
              + " metadataVersion=31 selector=TMPro.TMP_Text.set_text initState="
              + GtpEngineNative.readIl2CppInitState() + " nativeProbe=" + nativeResult
              + " textHook=" + GtpEngineNative.readIl2CppTextHookState()
              + " inspection=" + inspection));
    }

    private void installTextHook(GtpRuntimeHostBridge bridge) throws Exception {
      TargetInstallationInfo installation;
      List<TranslationPackData> packs;
      synchronized (GtpTranslationRuntime.class) {
        installation = activeInstallation;
        packs = selectedPacks;
      }
      TranslationPackRules pack = TranslationPackRules.load(installation, packs);
      List<TranslationRule> rules = pack.rules();
      boolean observationOnly = rules.isEmpty() && pack.textAssets().isEmpty()
          && pack.contextRules().isEmpty() && pack.imageOverlays().size() == 0;
      if (observationOnly) {
        Log.i(TAG, event("TEXT_RULES_OBSERVATION_ONLY", session,
            "mode=" + bridge.modeTag() + " reason=selected-packs-have-no-native-rules"));
      }
      List<String> sources = new ArrayList<>(rules.size());
      List<String> targets = new ArrayList<>(rules.size());
      List<String> ids = new ArrayList<>(rules.size());
      for (TranslationRule rule : rules) {
        sources.add(rule.source());
        targets.add(rule.target());
        ids.add(CommunityProtocol.sha256(rule.id().getBytes(StandardCharsets.UTF_8)));
      }
      GtpEngineNative.configureIl2CppTextRules(
          sources.toArray(new String[0]), targets.toArray(new String[0]),
          ids.toArray(new String[0]));

      sources.clear(); targets.clear(); ids.clear();
      boolean[] cellFallback = new boolean[pack.textAssets().size()];
      for (TranslationPackRules.TextAssetRule rule : pack.textAssets()) {
        cellFallback[sources.size()] = rule.cellFallback;
        sources.add(rule.source);
        targets.add(rule.target);
        ids.add(rule.id);
      }
      List<String> entrySources = new ArrayList<>(pack.textAssetEntries().size());
      List<String> entryTargets = new ArrayList<>(pack.textAssetEntries().size());
      for (TranslationRule rule : pack.textAssetEntries()) {
        entrySources.add(rule.source());
        entryTargets.add(rule.target());
      }
      List<TranslationPackRules.TextAssetTerm> terms = pack.textAssetTerms();
      String[] termSources = new String[terms.size()];
      String[] termTargets = new String[terms.size()];
      int[] termTiers = new int[terms.size()];
      boolean[] termWhole = new boolean[terms.size()];
      for (int i = 0; i < terms.size(); i++) {
        TranslationPackRules.TextAssetTerm term = terms.get(i);
        termSources[i] = term.source;
        termTargets[i] = term.target;
        termTiers[i] = term.tier;
        termWhole[i] = term.whole;
      }
      GtpEngineNative.configureIl2CppTextAssets(
          sources.toArray(new String[0]), targets.toArray(new String[0]),
          ids.toArray(new String[0]), cellFallback,
          entrySources.toArray(new String[0]), entryTargets.toArray(new String[0]),
          termSources, termTargets, termTiers, termWhole);

      sources.clear(); targets.clear(); ids.clear();
      List<String[]> ancestors = new ArrayList<>(pack.contextRules().size());
      for (TranslationPackRules.ContextRule rule : pack.contextRules()) {
        sources.add(rule.source); targets.add(rule.target); ids.add(rule.id);
        ancestors.add(rule.ancestor);
      }
      GtpEngineNative.configureIl2CppContextRules(
          sources.toArray(new String[0]), targets.toArray(new String[0]),
          ids.toArray(new String[0]), ancestors.toArray(new String[0][]));

      pack.imageOverlays().configureNative();
      pack.engineHooks().configureNative();

      String result = GtpEngineNative.installIl2CppTextHook(
          il2cppPath, "Unity.TextMeshPro.dll", "TMPro", "TMP_Text", "set_text", 1);
      textInstalled = result != null && result.startsWith("status=installed")
          && result.contains("onEnablePointer=") && result.contains("field=m_text");
      if (!textInstalled) throw new IllegalStateException("text hook " + result);
      GuestUiTranslation.start(pack, bridge.hostAssetProvider());
      Log.i(TAG, event("TEXT_HOOK_READY", session,
          "mode=" + bridge.modeTag()
              + " runMode=" + (observationOnly ? "observation-only" : "translation")
              + " rules=" + rules.size() + " textAssets=" + pack.textAssets().size()
              + " textAssetEntries=" + pack.textAssetEntries().size()
              + " textAssetTerms=" + pack.textAssetTerms().size()
              + " imageRegions=" + pack.imageOverlays().size()
              + " contextRules=" + pack.contextRules().size()
              + " declTableHooks=" + pack.engineHooks().tableHookCount()
              + " declImageOwners=" + pack.engineHooks().imageOwnerCount()
              + " declComposers=" + pack.engineHooks().composerCount()
              + " license=" + pack.license() + " result=" + result));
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

    @Override public void onStop() {
      if (GtpEngineNative.isLoaded()) {
        GtpEngineNative.uninstallIl2CppInitObserver();
        if (textInstalled) {
          String textState = GtpEngineNative.readIl2CppTextHookState();
          GtpEngineNative.uninstallIl2CppTextHook();
          textInstalled = false;
          Log.i(TAG, event("TEXT_HOOK_STOPPED", session,
              textState == null ? "state=null" : textState));
        }
        if (nativeInstalled) {
          String state = GtpEngineNative.readIl2CppProbeState();
          GtpEngineNative.uninstallIl2CppProbe();
          nativeInstalled = false;
          Log.i(TAG, event("NATIVE_HOOK_STOPPED", session, state == null ? "state=null" : state));
        }
      }
      Log.i(TAG, event("ADAPTER_STOPPED", session,
          "lifecycleResumes=" + LIFECYCLE_RESUMES.get()));
    }
  }
}
