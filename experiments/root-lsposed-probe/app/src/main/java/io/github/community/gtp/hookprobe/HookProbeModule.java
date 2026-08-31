package io.github.community.gtp.hookprobe;

import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;


import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

/**
 * Read-only LSPosed probe for H0/H1. It never changes target arguments, return values,
 * package identity, license state, or game memory.
 */
public final class HookProbeModule extends XposedModule {
    private static final String TAG = "GtpHookProbe";
    private static final String TARGET_PACKAGE = "jp.gree_ent.mushoku";
    private static final String TARGET_ACTIVITY_CLASS = "com.unity3d.player.UnityPlayerActivity";
    private static final String PROBE_VERSION = "0.3.0";
    private static final String SHADOWHOOK_VERSION = "1.1.1";
    private static final long POLL_INTERVAL_MS = 100L;
    private static final long POLL_TIMEOUT_MS = 30_000L;
    private static final AtomicBoolean watcherStarted = new AtomicBoolean();
    private static final AtomicBoolean nativeObserverInstalled = new AtomicBoolean();
    private static final AtomicLong eventSequence = new AtomicLong();
    private static volatile boolean nativeObserverReady;
    private static volatile long moduleLoadedElapsedMs;
    private static volatile String runId = "uninitialized";

    private final AtomicBoolean lifecycleHooksAttempted = new AtomicBoolean();
    private final Object mappingLock = new Object();
    private final LifecycleResumeState lifecycleState = new LifecycleResumeState();
    private final ScheduledExecutorService lifecycleExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "gtp-resume-reconfirm");
        thread.setDaemon(true);
        return thread;
    });
    private volatile Class<?> lifecycleTargetClass;
    private volatile List<HookHandle> lifecycleHookHandles = List.of();
    private volatile Map<String, LibraryMapping> baselineMappings = Map.of();
    private final Set<Long> submittedResumeOrdinals = ConcurrentHashMap.newKeySet();


    private static final int RECONFIRM_MAX_ATTEMPTS = 5;
    private static final long RECONFIRM_RETRY_DELAY_MS = 100L;


    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        moduleLoadedElapsedMs = SystemClock.elapsedRealtime();
        runId = Long.toHexString(SystemClock.elapsedRealtimeNanos()) + "-" + Process.myPid();
        logEvent("MODULE_LOADED", Map.of(
                "process", param.getProcessName(),
                "uid", Integer.toString(Process.myUid()),
                "framework", getFrameworkName(),
                "frameworkVersion", Long.toString(getFrameworkVersionCode()),
                "api", Integer.toString(getApiVersion())));
        if (!TARGET_PACKAGE.equals(param.getProcessName())) {
            logEvent("SCOPE_VIOLATION", Map.of(
                    "package", "module",
                    "process", param.getProcessName()));
            return;
        }
        installNativeObserver();
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        String process = currentProcessName();
        if (!TARGET_PACKAGE.equals(process)) {
            logEvent("SCOPE_VIOLATION", Map.of(
                    "package", param.getPackageName(),
                    "process", process));
            return;
        }
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            logEvent("PACKAGE_CONTEXT_IGNORED", Map.of(
                    "package", param.getPackageName(),
                    "process", process));
            return;
        }
        logEvent("PACKAGE_LOADED", Map.of(
                "package", param.getPackageName(),
                "uid", Integer.toString(Process.myUid())));
        installNativeObserver();
        startLibraryWatcher();
        installLifecycleHooks(param);
    }

    /**
     * Resolves and hooks the target Activity's inherited or declared lifecycle methods at
     * runtime. A missing class or method is an explicit structured failure, never an
     * assumption that the manifest class exposes the callback.
     */
    private void installLifecycleHooks(PackageLoadedParam param) {
        if (!lifecycleHooksAttempted.compareAndSet(false, true)) {
            return;
        }
        ClassLoader classLoader = param.getDefaultClassLoader();
        if (classLoader == null) {
            logEvent("LIFECYCLE_HOOK_RESOLUTION_FAILED", Map.of(
                    "targetClass", TARGET_ACTIVITY_CLASS,
                    "reason", "null_classloader"));
            return;
        }

        Class<?> targetClass;
        try {
            targetClass = Class.forName(TARGET_ACTIVITY_CLASS, false, classLoader);
        } catch (Throwable failure) {
            logEvent("LIFECYCLE_HOOK_RESOLUTION_FAILED", Map.of(
                    "targetClass", TARGET_ACTIVITY_CLASS,
                    "classLoader", classLoader.getClass().getName(),
                    "reason", "class_not_found",
                    "error", failure.getClass().getName()));
            return;
        }

        Method pauseMethod;
        Method resumeMethod;
        try {
            pauseMethod = findLifecycleMethod(targetClass, "onPause");
            resumeMethod = findLifecycleMethod(targetClass, "onResume");
        } catch (Throwable failure) {
            logEvent("LIFECYCLE_HOOK_RESOLUTION_FAILED", Map.of(
                    "targetClass", targetClass.getName(),
                    "classLoader", classLoader.getClass().getName(),
                    "reason", "method_lookup_failed",
                    "error", failure.getClass().getName()));
            return;
        }
        if (pauseMethod == null || resumeMethod == null) {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("targetClass", targetClass.getName());
            fields.put("classLoader", classLoader.getClass().getName());
            fields.put("pauseFound", Boolean.toString(pauseMethod != null));
            fields.put("resumeFound", Boolean.toString(resumeMethod != null));
            fields.put("reason", "method_not_found");
            logEvent("LIFECYCLE_HOOK_RESOLUTION_FAILED", fields);
            return;
        }

        logEvent("LIFECYCLE_METHODS_RESOLVED", Map.of(
                "targetClass", targetClass.getName(),
                "classLoader", classLoader.getClass().getName(),
                "pauseDeclaringClass", pauseMethod.getDeclaringClass().getName(),
                "resumeDeclaringClass", resumeMethod.getDeclaringClass().getName()));

        HookHandle pauseHandle = null;
        HookHandle resumeHandle = null;
        try {
            pauseHandle = hook(pauseMethod).intercept(chain ->
                    proceedLifecycle(chain, "onPause", false));
            resumeHandle = hook(resumeMethod).intercept(chain ->
                    proceedLifecycle(chain, "onResume", true));
            lifecycleTargetClass = targetClass;
            lifecycleHookHandles = List.of(pauseHandle, resumeHandle);
            logEvent("LIFECYCLE_HOOK_INSTALLED", Map.of(
                    "targetClass", targetClass.getName(),
                    "pauseDeclaringClass", pauseMethod.getDeclaringClass().getName(),
                    "resumeDeclaringClass", resumeMethod.getDeclaringClass().getName(),
                    "classLoader", classLoader.getClass().getName()));
        } catch (Throwable failure) {
            if (resumeHandle != null) {
                try {
                    resumeHandle.unhook();
                } catch (Throwable ignored) {
                    // Preserve the original installation failure in the structured event.
                }
            }
            if (pauseHandle != null) {
                try {
                    pauseHandle.unhook();
                } catch (Throwable ignored) {
                    // Preserve the original installation failure in the structured event.
                }
            }
            logEvent("LIFECYCLE_HOOK_INSTALL_FAILED", Map.of(
                    "targetClass", targetClass.getName(),
                    "pauseMethod", pauseMethod.toGenericString(),
                    "resumeMethod", resumeMethod.toGenericString(),
                    "error", failure.getClass().getName()));
        }
    }

    private static Method findLifecycleMethod(Class<?> targetClass, String name) {
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name);
                if (method.getParameterCount() == 0 && !Modifier.isStatic(method.getModifiers())) {
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // Continue through the framework superclass chain for inherited callbacks.
            }
        }
        return null;
    }

    private Object proceedLifecycle(XposedInterface.Chain chain, String method, boolean resume)
            throws Throwable {
        Object activity = chain.getThisObject();
        if (!isTargetActivity(activity)) {
            return chain.proceed();
        }
        Object result;
        try {
            result = chain.proceed();
        } catch (Throwable failure) {
            logEvent("LIFECYCLE_CALLBACK_FAILED", Map.of(
                    "activityClass", activity.getClass().getName(),
                    "method", method,
                    "error", failure.getClass().getName()));
            throw failure;
        }
        if (resume) {
            observeResume(activity, method);
        } else {
            observePause(activity, method);
        }
        return result;
    }

    private boolean isTargetActivity(Object activity) {
        Class<?> targetClass = lifecycleTargetClass;
        return activity != null && targetClass != null && targetClass.isInstance(activity);
    }

    private void observePause(Object activity, String method) {
        LifecycleResumeState.Transition transition = lifecycleState.onPause();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("activityClass", activity.getClass().getName());
        fields.put("method", method);
        fields.put("transition", transition.event().name());
        switch (transition.event()) {
            case PAUSE -> logEvent("PAUSE", fields);
            case PAUSE_DUPLICATE -> logEvent("PAUSE_DUPLICATE", fields);
            case PAUSE_BEFORE_INITIAL_RESUME -> logEvent("PAUSE_BEFORE_INITIAL_RESUME", fields);
            default -> logEvent("LIFECYCLE_STATE_UNEXPECTED", fields);
        }
    }

    private void observeResume(Object activity, String method) {
        LifecycleResumeState.Transition transition = lifecycleState.onResume();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("activityClass", activity.getClass().getName());
        fields.put("method", method);
        fields.put("transition", transition.event().name());
        switch (transition.event()) {
            case INITIAL_RESUME -> logEvent("INITIAL_RESUME", fields);
            case RESUME -> {
                fields.put("resumeOrdinal", Long.toString(transition.ordinal()));
                long resumeSequence = logEvent("RESUME", fields);
                scheduleLibraryReconfirmation(transition.ordinal(), resumeSequence);
            }
            case RESUME_WITHOUT_PAUSE -> logEvent("RESUME_IGNORED_NO_PAUSE", fields);

            default -> logEvent("LIFECYCLE_STATE_UNEXPECTED", fields);
        }
    }

    /**
     * Schedules mapping verification away from the Activity callback thread. It does not
     * drain, reset, or reinterpret linker events and never emits linker load events.
     */
    private void scheduleLibraryReconfirmation(long resumeOrdinal, long resumeSequence) {
        if (!claimResumeOrdinal(resumeOrdinal)) {
            logEvent("RESUME_RECONFIRM_DUPLICATE_SUPPRESSED", Map.of(
                    "resumeOrdinal", Long.toString(resumeOrdinal),
                    "resumeSequence", Long.toString(resumeSequence)));
            return;
        }
        Map<String, LibraryMapping> baselineSnapshot = snapshotBaselineMappings();
        scheduleLibraryReconfirmation(
                resumeOrdinal, resumeSequence, 1, 0L, baselineSnapshot);
    }

    private boolean claimResumeOrdinal(long resumeOrdinal) {
        return submittedResumeOrdinals.add(resumeOrdinal);
    }

    private void scheduleLibraryReconfirmation(
            long resumeOrdinal, long resumeSequence, int attempt, long delayMs,
            Map<String, LibraryMapping> baselineSnapshot) {
        try {
            lifecycleExecutor.schedule(
                    () -> reconfirmLibraries(
                            resumeOrdinal, resumeSequence, attempt, baselineSnapshot),
                    delayMs,
                    TimeUnit.MILLISECONDS);
        } catch (RuntimeException failure) {
            logEvent("READY_RECONFIRM_FAILED", Map.of(
                    "resumeOrdinal", Long.toString(resumeOrdinal),
                    "resumeSequence", Long.toString(resumeSequence),
                    "attempt", Integer.toString(attempt),
                    "reason", "executor_rejected",
                    "error", failure.getClass().getName()));
        }
    }

    private void reconfirmLibraries(
            long resumeOrdinal,
            long resumeSequence,
            int attempt,
            Map<String, LibraryMapping> baselineSnapshot) {
        Map<String, LibraryMapping> freshMappings = readTargetMappings();
        ReconfirmationBaseline.Evaluation<LibraryMapping> evaluation =
                ReconfirmationBaseline.<LibraryMapping>evaluate(
                        baselineSnapshot,
                        freshMappings,
                        this::snapshotBaselineMappings);
        Map<String, LibraryMapping> effectiveBaseline = evaluation.baseline();
        if (evaluation.outcome() == ReconfirmationBaseline.Outcome.DEFERRED_BASELINE) {
            if (attempt < RECONFIRM_MAX_ATTEMPTS) {
                logEvent("READY_RECONFIRM_DEFERRED", Map.of(
                        "resumeOrdinal", Long.toString(resumeOrdinal),
                        "resumeSequence", Long.toString(resumeSequence),
                        "attempt", Integer.toString(attempt),
                        "nextAttempt", Integer.toString(attempt + 1),
                        "reason", "baseline_not_ready"));
                scheduleLibraryReconfirmation(
                        resumeOrdinal,
                        resumeSequence,
                        attempt + 1,
                        RECONFIRM_RETRY_DELAY_MS,
                        effectiveBaseline);
            } else {
                logEvent("READY_RECONFIRM_FAILED", Map.of(
                        "resumeOrdinal", Long.toString(resumeOrdinal),
                        "resumeSequence", Long.toString(resumeSequence),
                        "attempt", Integer.toString(attempt),
                        "reason", "baseline_not_ready"));
            }
            return;
        }

        boolean complete = ReconfirmationBaseline.isComplete(freshMappings);
        boolean stable = evaluation.outcome() == ReconfirmationBaseline.Outcome.READY_RECONFIRMED;
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("resumeOrdinal", Long.toString(resumeOrdinal));
        fields.put("resumeSequence", Long.toString(resumeSequence));
        fields.put("attempt", Integer.toString(attempt));
        for (String library : ReconfirmationBaseline.REQUIRED_LIBRARIES) {
            LibraryMapping expected = effectiveBaseline.get(library);
            LibraryMapping actual = freshMappings.get(library);
            boolean mappingStable = actual != null && Objects.equals(expected, actual);
            String prefix = library.equals(ReconfirmationBaseline.UNITY_LIBRARY)
                    ? "unity" : "il2cpp";
            fields.put(prefix + "MappingPresent", Boolean.toString(actual != null));
            fields.put(prefix + "MappingStable", Boolean.toString(mappingStable));
            fields.put(prefix + "Base", actual == null ? "missing" : actual.baseAddress());
            fields.put(prefix + "Path", actual == null ? "missing" : actual.path());
            fields.put(prefix + "BaselineBase", expected == null ? "missing" : expected.baseAddress());
            fields.put(prefix + "BaselinePath", expected == null ? "missing" : expected.path());
        }
        fields.put("mappingComplete", Boolean.toString(complete));
        fields.put("mappingStable", Boolean.toString(stable));
        if (stable) {
            logEvent("READY_RECONFIRMED", fields);
        } else if (attempt < RECONFIRM_MAX_ATTEMPTS) {
            fields.put("nextAttempt", Integer.toString(attempt + 1));
            fields.put("reason", "mapping_missing_or_changed");
            logEvent("READY_RECONFIRM_DEFERRED", fields);
            scheduleLibraryReconfirmation(
                    resumeOrdinal,
                    resumeSequence,
                    attempt + 1,
                    RECONFIRM_RETRY_DELAY_MS,
                    effectiveBaseline);
        } else {
            fields.put("reason", "mapping_missing_or_changed");
            logEvent("READY_RECONFIRM_FAILED", fields);
        }
    }


    private void installNativeObserver() {
        if (!nativeObserverInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            int result = NativeLinkerProbe.install();
            nativeObserverReady = result == 0;
            if (nativeObserverReady) {
                logEvent("NATIVE_LINKER_OBSERVER_READY", Map.of(
                        "shadowhook", NativeLinkerProbe.version(),
                        "expectedShadowhook", SHADOWHOOK_VERSION));
            } else {
                nativeObserverInstalled.set(false);
                logEvent("NATIVE_LINKER_OBSERVER_ERROR", Map.of(
                        "result", Integer.toString(result)));
            }
        } catch (Throwable failure) {
            nativeObserverInstalled.set(false);
            nativeObserverReady = false;
            logEvent("NATIVE_LINKER_OBSERVER_ERROR", Map.of(
                    "error", failure.getClass().getName()));
        }
    }

    private int drainNativeEvents() {
        if (!nativeObserverReady) {
            return 0;
        }
        int observations = 0;
        try {
            for (String encoded : NativeLinkerProbe.drainEvents()) {
                String[] fields = encoded.split("\\t", 7);
                if (fields.length != 7) {
                    logEvent("NATIVE_LINKER_EVENT_INVALID", Map.of(
                            "fieldCount", Integer.toString(fields.length)));
                    continue;
                }
                String library = fields[0];
                String phase = fields[1];
                observations |= linkerObservationBit(library, phase);
                Map<String, String> eventFields = new LinkedHashMap<>();
                eventFields.put("library", library);
                eventFields.put("base", fields[2]);
                eventFields.put("nativeSequence", fields[5]);
                eventFields.put("path", fields[6]);
                if ("existing".equals(phase)) {
                    eventFields.put("snapshotThread", fields[3]);
                    eventFields.put("snapshotMonotonicNs", fields[4]);
                    logEvent("LINKER_EXISTING_SNAPSHOT", eventFields);
                } else {
                    eventFields.put("phase", phase);
                    eventFields.put("callbackThread", fields[3]);
                    eventFields.put("callbackMonotonicNs", fields[4]);
                    logEvent("LINKER_LOAD_PHASE", eventFields);
                }
            }
        } catch (Throwable failure) {
            nativeObserverReady = false;
            logEvent("NATIVE_LINKER_DRAIN_ERROR", Map.of(
                    "error", failure.getClass().getName()));
        }
        return observations;
    }

    private static int linkerObservationBit(String library, String phase) {
        return switch (library + ":" + phase) {
            case "libunity.so:pre" -> 0x01;
            case "libunity.so:post" -> 0x02;
            case "libil2cpp.so:pre" -> 0x04;
            case "libil2cpp.so:post" -> 0x08;
            case "libunity.so:existing" -> 0x10;
            case "libil2cpp.so:existing" -> 0x20;
            default -> 0;
        };
    }

    private static boolean linkerObservationSettled(int observations) {
        boolean unityCallbackStarted = (observations & 0x03) != 0;
        boolean il2cppCallbackStarted = (observations & 0x0C) != 0;
        boolean unitySettled = (observations & 0x03) == 0x03
                || (!unityCallbackStarted && (observations & 0x10) != 0);
        boolean il2cppSettled = (observations & 0x0C) == 0x0C
                || (!il2cppCallbackStarted && (observations & 0x20) != 0);
        return unitySettled && il2cppSettled;
    }

    private static long sinceModuleMs() {
        return Math.max(0L, SystemClock.elapsedRealtime() - moduleLoadedElapsedMs);
    }

    private void startLibraryWatcher() {
        if (!watcherStarted.compareAndSet(false, true)) {
            logEvent("WATCHER_DUPLICATE_SUPPRESSED", Map.of("process", currentProcessName()));
            return;
        }
        Thread watcher = new Thread(this::watchLibraries, "gtp-hook-probe");
        watcher.setDaemon(true);
        watcher.start();
    }

    private void watchLibraries() {
        long deadline = SystemClock.elapsedRealtime() + POLL_TIMEOUT_MS;
        boolean unityReady = false;
        boolean il2cppReady = false;
        int linkerObservations = 0;
        while (SystemClock.elapsedRealtime() < deadline
                && !(unityReady && il2cppReady && linkerObservationSettled(linkerObservations))) {
            linkerObservations |= drainNativeEvents();
            Map<String, LibraryMapping> mappings = readTargetMappings();
            if (!unityReady && mappings.containsKey("libunity.so")) {
                unityReady = true;
                logLibraryReady("libunity.so", mappings.get("libunity.so"));
            }
            if (!il2cppReady && mappings.containsKey("libil2cpp.so")) {
                il2cppReady = true;
                logLibraryReady("libil2cpp.so", mappings.get("libil2cpp.so"));
            }
            if (!(unityReady && il2cppReady && linkerObservationSettled(linkerObservations))) {
                SystemClock.sleep(POLL_INTERVAL_MS);
            }
        }
        linkerObservations |= drainNativeEvents();
        boolean completeCallbacks = (linkerObservations & 0x0F) == 0x0F;
        boolean existingSnapshot = (linkerObservations & 0x30) != 0;
        String timing = completeCallbacks ? "complete"
                : existingSnapshot ? "missed_existing_elf"
                : "incomplete";
        logEvent("WATCHER_FINISHED", Map.of(
                "unity", Boolean.toString(unityReady),
                "il2cpp", Boolean.toString(il2cppReady),
                "linkerUnityPre", Boolean.toString((linkerObservations & 0x1) != 0),
                "linkerUnityPost", Boolean.toString((linkerObservations & 0x2) != 0),
                "linkerIl2cppPre", Boolean.toString((linkerObservations & 0x4) != 0),
                "linkerIl2cppPost", Boolean.toString((linkerObservations & 0x8) != 0),
                "linkerUnityExisting", Boolean.toString((linkerObservations & 0x10) != 0),
                "linkerIl2cppExisting", Boolean.toString((linkerObservations & 0x20) != 0),
                "linkerTiming", timing,
                "nativeObserver", Boolean.toString(nativeObserverReady)));
    }

    private void logLibraryReady(String library, LibraryMapping mapping) {
        rememberInitialMapping(library, mapping);
        logEvent("LIBRARY_READY", Map.of(
                "library", library,
                "observerThread", Long.toString(Thread.currentThread().getId()),
                "base", mapping.baseAddress(),
                "sinceModuleMs", Long.toString(sinceModuleMs()),
                "path", mapping.path()));
    }

    private void rememberInitialMapping(String library, LibraryMapping mapping) {
        synchronized (mappingLock) {
            if (baselineMappings.containsKey(library)) {
                return;
            }
            Map<String, LibraryMapping> updated = new LinkedHashMap<>(baselineMappings);
            updated.put(library, mapping);
            baselineMappings = Map.copyOf(updated);
        }
    }
    private Map<String, LibraryMapping> snapshotBaselineMappings() {
        synchronized (mappingLock) {
            return Map.copyOf(baselineMappings);
        }
    }

    private Map<String, LibraryMapping> readTargetMappings() {
        Map<String, LibraryMapping> result = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/maps"))) {
            for (String line; (line = reader.readLine()) != null; ) {
                if (!line.contains("libunity.so") && !line.contains("libil2cpp.so")) {
                    continue;
                }
                String[] fields = line.trim().split("\\s+", 6);
                if (fields.length < 6) {
                    continue;
                }
                String path = fields[5];
                String name = path.substring(path.lastIndexOf('/') + 1);
                String base = fields[0].split("-", 2)[0];
                result.putIfAbsent(name, new LibraryMapping(base, path));
            }
        } catch (IOException failure) {
            log(Log.ERROR, TAG, "event=MAPS_READ_ERROR process=" + currentProcessName(), failure);
        }
        return result;
    }

    private long logEvent(String event, Map<String, String> fields) {
        Map<String, String> enriched = new LinkedHashMap<>();
        enriched.put("runId", runId);
        long sequence = eventSequence.incrementAndGet();
        enriched.put("sequence", Long.toString(sequence));
        enriched.put("pid", Integer.toString(Process.myPid()));
        enriched.put("process", currentProcessName());
        enriched.put("source", "root-lsposed-probe");
        enriched.put("version", PROBE_VERSION);
        enriched.putAll(fields);
        StringBuilder message = new StringBuilder("event=").append(event);
        enriched.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> message.append(' ')
                        .append(entry.getKey())
                        .append('=')
                        .append(sanitize(entry.getValue())));
        log(Log.INFO, TAG, message.toString());
        return sequence;
    }

    private static String currentProcessName() {
        String processName = android.app.Application.getProcessName();
        return processName == null ? "unknown" : processName;
    }

    private static String sanitize(String value) {
        return value == null ? "null" : value.replace(' ', '_').replace('\n', '_').replace('\r', '_');
    }

    private record LibraryMapping(String baseAddress, String path) {}
}
