package io.github.community.gtp.d1.harness;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Signature-authorized acceptance runner; no production compile-time dependencies. */
public final class CommunityInstrumentation extends Instrumentation {
    private static final String CATALOG = "com.hello.sandbox.community.CommunityCatalog";
    private static final String STORE = "io.github.community.gtp.runtime.GtpPackStore";
    private static final String CORE = "com.hello.sandbox.SandBoxCore";
    private static final String XPOSED = "com.hello.sandbox.fake.frameworks.BXposedManager";
    private static final String XP_SERVICE = "com.hello.sandbox.core.system.pm.IBXposedManagerService";
    private static final String PROBE = "io.github.community.gtp.scope.probe";
    private static final String TARGET = "io.github.community.gtp.cg1.target";
    private static final String PEER = "io.github.community.gtp.d1.peer";
    private static final Class<?>[] NONE = new Class<?>[0];
    private static final int REQUEST_LIMIT = 4 * 1024 * 1024;
    private static final int ARTIFACT_LIMIT = 256 * 1024 * 1024;
    private Bundle arguments = Bundle.EMPTY;
    private ClassLoader targetLoader;
    private final JSONArray invocations = new JSONArray();

    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments == null ? Bundle.EMPTY : arguments;
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        JSONObject evidence = new JSONObject();
        JSONObject receipt = new JSONObject();
        int resultCode = Activity.RESULT_CANCELED;
        String operation = "unresolved";
        try {
            targetLoader = getTargetContext().getClassLoader();
            String path = arguments.getString("request");
            if (path == null || path.isEmpty()) throw new IllegalArgumentException("Missing request file argument");
            JSONObject request = new JSONObject(new String(readFile(fixtureFile(path), REQUEST_LIMIT), StandardCharsets.UTF_8));
            String requestedOperation = text(request, "op");
            if (!supported(requestedOperation)) throw new IllegalArgumentException("Unsupported operation");
            operation = requestedOperation;
            evidence.put("op", operation).put("apiInvocations", invocations).put("assertionsPerformed", false);
            execute(operation, request, evidence);
            evidence.put("status", "ok");
            resultCode = Activity.RESULT_OK;
        } catch (Throwable error) {
            try {
                Throwable root = rootCause(error);
                evidence.put("op", operation).put("apiInvocations", invocations).put("status", "failed")
                        .put("error", new JSONObject().put("class", root.getClass().getName())
                                .put("message", root.getMessage() == null ? JSONObject.NULL : root.getMessage()));
            } catch (Exception ignored) {
                // Receipt construction below still reports failure without logging request contents.
            }
        }
        try {
            File directory = getTargetContext().getExternalFilesDir(null);
            if (directory == null) throw new IOException("Target external files directory unavailable");
            File results = new File(directory, "community-acceptance-results");
            if (!results.isDirectory() && !results.mkdirs()) throw new IOException("Cannot create harness results directory");
            File destination = File.createTempFile("result-", ".json", results);
            byte[] bytes = evidence.toString(2).getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream output = new FileOutputStream(destination)) {
                output.write(bytes);
                output.getFD().sync();
            }
            receipt.put("status", evidence.optString("status", "failed")).put("op", operation)
                    .put("resultPath", destination.getAbsolutePath()).put("sha256", sha256(bytes))
                    .put("bytes", bytes.length).put("assertionsPerformed", false);
            if (evidence.has("error")) {
                receipt.put("errorClass", evidence.getJSONObject("error").getString("class"))
                        .put("errorMessage", "See resultPath; exception text is not logged");
            }
        } catch (Throwable error) {
            resultCode = Activity.RESULT_CANCELED;
            try {
                receipt = new JSONObject().put("status", "failed").put("op", operation)
                        .put("errorClass", rootCause(error).getClass().getName())
                        .put("errorMessage", "Cannot persist harness evidence; operation may already have executed");
                if (evidence.has("error")) receipt.put("operationErrorClass", evidence.getJSONObject("error").getString("class"));
            } catch (Exception ignored) {
                // JSONObject stores only fixed keys and scalar values in this fallback.
            }
        }
        String line = "GTP_ACCEPTANCE_RESULT=" + receipt.toString();
        Log.i("GtpCommunityHarness", line);
        System.out.println(line);
        Bundle result = new Bundle();
        result.putString("stream", line + "\n");
        finish(resultCode, result);
    }

    private static boolean supported(String op) {
        switch (op) {
            case "snapshot": case "export": case "preview": case "restore":
            case "add-source": case "refresh-source": case "set-source-enabled": case "remove-source":
            case "install": case "remove-artifact": case "supply-source-url": case "import-artifact":
            case "module-state": case "set-module-master": case "set-module-enabled": case "set-module-scope":
            case "create-test-user": case "delete-test-user":
                return true;
            default:
                return false;
        }
    }

    private void execute(String op, JSONObject request, JSONObject result) throws Exception {
        int user = request.has("user") ? integer(request, "user") : 0;
        if (user < 0) throw new IllegalArgumentException("user must be nonnegative");
        callStatic("com.hello.sandbox.app.VirtualContainerBootstrap", "ensureStarted",
                new Class<?>[]{Context.class}, getTargetContext());
        if (op.equals("create-test-user") || op.equals("delete-test-user")) {
            testOnly(request);
            if (user <= 0) throw new IllegalArgumentException("Test user must be positive");
            manageTestUser(op, request, user, result);
            return;
        }
        if (op.equals("module-state") || op.startsWith("set-module-")) {
            testOnly(request);
            if (user <= 0) throw new IllegalArgumentException("Module operations require a positive fixture user");
            Object manager = callStatic(XPOSED, "get", NONE);
            Object service = call(manager, "getService", NONE);
            if (service == null) throw new IllegalStateException("Xposed service unavailable");
            if (op.equals("set-module-master")) {
                serviceCall(service, XP_SERVICE, "setXPEnable", new Class<?>[]{boolean.class}, bool(request, "enabled"));
            } else if (op.equals("set-module-enabled")) {
                String pkg = probePackage(request);
                serviceCall(service, XP_SERVICE, "setModuleEnable", new Class<?>[]{String.class, boolean.class}, pkg, bool(request, "enabled"));
            } else if (op.equals("set-module-scope")) {
                String pkg = probePackage(request);
                JSONArray rows = request.getJSONArray("scopes");
                List<String> scopes = new ArrayList<>();
                for (int i = 0; i < rows.length(); i++) {
                    Object item = rows.get(i);
                    if (!(item instanceof String)) throw new IllegalArgumentException("Scope must be a string");
                    String key = (String) item;
                    if (!key.equals(user + ":" + TARGET) && !key.equals(user + ":" + PEER))
                        throw new IllegalArgumentException("Scope must target this positive fixture user and an allowed fixture package");
                    scopes.add(key);
                }
                Object catalog = catalog();
                call(catalog, "setModuleScope", new Class<?>[]{String.class, List.class}, pkg, scopes);
            }
            result.put("moduleState", moduleState(service));
            return;
        }
        Object catalog = catalog();
        Object store = callStatic(STORE, "get", new Class<?>[]{Context.class}, getTargetContext());
        switch (op) {
            case "snapshot":
                result.put("snapshot", snapshot(catalog, user));
                return;
            case "export":
                result.put("export", export(catalog));
                return;
            case "preview":
                result.put("preview", call(store, "previewConfiguration", new Class<?>[]{String.class}, request.getJSONObject("configuration").toString()));
                return;
            case "restore":
                call(store, "importConfiguration", new Class<?>[]{String.class}, request.getJSONObject("configuration").toString());
                // Preserve the candidate's actual output, including missing pins/scopes; Main asserts it.
                result.put("export", export(catalog));
                break;
            case "add-source": {
                Set<String> before = sourceIds(snapshot(catalog, user));
                call(store, "addSource", new Class<?>[]{String.class}, text(request, "url"));
                JSONObject after = snapshot(catalog, user);
                Set<String> added = sourceIds(after);
                added.removeAll(before);
                result.put("snapshot", after).put("addedSourceIds", new JSONArray(added));
                if (added.size() != 1) throw new IllegalStateException("addSource did not yield exactly one new source ID");
                result.put("sourceId", added.iterator().next());
                return;
            }
            case "refresh-source":
                call(store, "refreshSource", new Class<?>[]{String.class}, text(request, "id"));
                break;
            case "set-source-enabled":
                call(store, "setSourceEnabled", new Class<?>[]{String.class, boolean.class}, text(request, "id"), bool(request, "enabled"));
                break;
            case "remove-source":
                call(store, "removeSource", new Class<?>[]{String.class}, text(request, "id"));
                break;
            case "supply-source-url":
                call(store, "supplySourceUrl", new Class<?>[]{String.class, String.class}, text(request, "id"), text(request, "url"));
                break;
            case "install":
                result.put("installedKey", returnedKey(call(catalog, "install", new Class<?>[]{String.class}, text(request, "key"))));
                break;
            case "remove-artifact":
                call(catalog, "removeArtifact", new Class<?>[]{String.class}, text(request, "key"));
                break;
            case "import-artifact": {
                byte[] bytes = readFile(fixtureFile(text(request, "path")), ARTIFACT_LIMIT);
                result.put("artifactSha256", sha256(bytes)).put("artifactBytes", bytes.length);
                result.put("installedKey", returnedKey(call(catalog, "importArtifact", new Class<?>[]{byte[].class, String.class, String.class},
                        bytes, text(request, "displayName"), text(request, "origin"))));
                break;
            }
            default:
                throw new IllegalArgumentException("Unsupported operation");
        }
        result.put("snapshot", snapshot(catalog, user));
    }

    private Object catalog() throws Exception {
        return callStatic(CATALOG, "get", new Class<?>[]{Context.class}, getTargetContext());
    }

    private JSONObject snapshot(Object catalog, int user) throws Exception {
        return (JSONObject) call(catalog, "snapshot", new Class<?>[]{int.class}, user);
    }

    private JSONObject export(Object catalog) throws Exception {
        Object value = call(catalog, "exportConfiguration", NONE);
        if (!(value instanceof String)) throw new IllegalStateException("exportConfiguration returned non-string");
        return new JSONObject((String) value);
    }

    private JSONObject moduleState(Object service) throws Exception {
        JSONObject state = new JSONObject().put("masterEnabled", serviceCall(service, XP_SERVICE, "isXPEnable", NONE));
        Object installed = serviceCall(service, XP_SERVICE, "getInstalledModules", NONE);
        if (!(installed instanceof List)) throw new IllegalStateException("Missing module list");
        JSONArray modules = new JSONArray();
        for (Object module : (List<?>) installed) {
            String pkg = (String) module.getClass().getField("packageName").get(module);
            Object scopes = serviceCall(service, XP_SERVICE, "getModuleScope", new Class<?>[]{String.class}, pkg);
            if (!(scopes instanceof List)) throw new IllegalStateException("Missing module scopes");
            modules.put(new JSONObject().put("package", pkg)
                    .put("enabled", module.getClass().getField("enable").getBoolean(module))
                    .put("enabledReadback", serviceCall(service, XP_SERVICE, "isModuleEnable", new Class<?>[]{String.class}, pkg))
                    .put("scopes", new JSONArray((List<?>) scopes)));
        }
        return state.put("modules", modules);
    }

    private void manageTestUser(String op, JSONObject request, int user, JSONObject result) throws Exception {
        String userInterface = "com.hello.sandbox.core.system.user.IBUserManagerService";
        Object manager = callStatic("com.hello.sandbox.fake.frameworks.BUserManager", "get", NONE);
        Object users = call(manager, "getService", NONE);
        if (users == null) throw new IllegalStateException("User service unavailable");
        Object core = callStatic(CORE, "get", NONE);
        android.content.SharedPreferences registry = getTargetContext().getSharedPreferences(
                "community-acceptance-created-users", Context.MODE_PRIVATE);
        String registryKey = "created-user-" + user;
        boolean exists = (Boolean) serviceCall(users, userInterface, "exists", new Class<?>[]{int.class}, user);
        result.put("user", user).put("existedBefore", exists);
        if (op.equals("create-test-user")) {
            if (exists) throw new SecurityException("Refusing to adopt an existing user");
            if (!registry.edit().remove(registryKey).commit()) throw new IOException("Cannot persist harness creation registry");
            Object created = call(core, "createUser", new Class<?>[]{int.class}, user);
            if (created == null || created.getClass().getField("id").getInt(created) != user)
                throw new IllegalStateException("createUser returned no matching user");
            if (!(Boolean) serviceCall(users, userInterface, "exists", new Class<?>[]{int.class}, user))
                throw new IllegalStateException("Created user absent on service readback");
            long generation = created.getClass().getField("createTime").getLong(created);
            if (generation <= 0) throw new SecurityException("Created user has no deletion generation");
            if (!registry.edit().putLong(registryKey, generation).commit())
                throw new IOException("User created but generation record could not be saved; deletion forbidden");
            result.put("created", true).put("runnerCreated", true).put("generation", generation);
            return;
        }
        Object recorded = registry.getAll().get(registryKey);
        if (!(recorded instanceof Long) || (Long) recorded <= 0)
            throw new SecurityException("User has no generation-bound runner creation record");
        long generation = (Long) recorded;
        Object snapshot = serviceCall(users, userInterface,
                exists ? "getUserInfo" : "getPendingUserDeletion", new Class<?>[]{int.class}, user);
        if (snapshot == null || snapshot.getClass().getField("createTime").getLong(snapshot) != generation)
            throw new SecurityException("Runner creation generation is stale");
        JSONArray expectedRows = request.getJSONArray("expectedPackages");
        if (expectedRows.length() == 0) throw new SecurityException("expectedPackages must be nonempty");
        Set<String> expected = new HashSet<>();
        for (int i = 0; i < expectedRows.length(); i++) {
            Object item = expectedRows.get(i);
            if (!(item instanceof String) || (!TARGET.equals(item) && !PEER.equals(item)))
                throw new SecurityException("Only fixture packages may be expected");
            expected.add((String) item);
        }
        Object packageManager = callStatic(CORE, "getBPackageManager", NONE);
        Object packages = call(packageManager, "getService", NONE);
        if (packages == null) throw new IllegalStateException("Package service unavailable");
        Object installed = serviceCall(packages, "com.hello.sandbox.core.system.pm.IBPackageManagerService",
                "getInstalledPackages", new Class<?>[]{int.class, int.class}, 0, user);
        if (!(installed instanceof List)) throw new IllegalStateException("Package enumeration unavailable");
        JSONArray actual = new JSONArray();
        for (Object item : (List<?>) installed) {
            if (!(item instanceof PackageInfo)) throw new IllegalStateException("Unexpected package enumeration element");
            String pkg = ((PackageInfo) item).packageName;
            if ((!TARGET.equals(pkg) && !PEER.equals(pkg)) || !expected.contains(pkg))
                throw new SecurityException("User contains a non-fixture or unexpected package; deletion refused");
            actual.put(pkg);
        }
        result.put("packagesBefore", actual);
        // Keep the captured generation on failure: it can only retry this deletion, never a reused ID.
        call(core, "deleteUser", new Class<?>[]{int.class, long.class}, user, generation);
        boolean remains = (Boolean) serviceCall(users, userInterface, "exists", new Class<?>[]{int.class}, user);
        result.put("existsAfter", remains).put("generation", generation);
        if (remains || serviceCall(users, userInterface, "getPendingUserDeletion",
                new Class<?>[]{int.class}, user) != null)
            throw new IllegalStateException("User deletion has not completed");
        if (!registry.edit().remove(registryKey).commit()) throw new IOException("Cannot retire runner creation record");
        result.put("deleted", true);
    }

    private static String returnedKey(Object value) {
        if (!(value instanceof String) || ((String) value).isEmpty())
            throw new IllegalStateException("Artifact API returned an empty or non-string install key");
        return (String) value;
    }

    private static Set<String> sourceIds(JSONObject snapshot) throws Exception {
        Set<String> ids = new HashSet<>();
        JSONArray rows = snapshot.getJSONArray("sources");
        for (int i = 0; i < rows.length(); i++) ids.add(rows.getJSONObject(i).getString("id"));
        return ids;
    }

    private static void testOnly(JSONObject request) throws Exception {
        if (!bool(request, "acknowledgeTestOnly")) throw new IllegalArgumentException("Explicit test-only acknowledgement required");
    }

    private static String probePackage(JSONObject request) throws Exception {
        String pkg = text(request, "package");
        if (!PROBE.equals(pkg)) throw new IllegalArgumentException("Only this round's scope probe may be changed");
        return pkg;
    }

    private static String text(JSONObject request, String key) throws Exception {
        Object value = request.get(key);
        if (!(value instanceof String) || ((String) value).isEmpty()) throw new IllegalArgumentException("Required nonempty string field: " + key);
        return (String) value;
    }

    private static boolean bool(JSONObject request, String key) throws Exception {
        Object value = request.get(key);
        if (!(value instanceof Boolean)) throw new IllegalArgumentException("Required boolean field: " + key);
        return (Boolean) value;
    }

    private static int integer(JSONObject request, String key) throws Exception {
        Object value = request.get(key);
        if (!(value instanceof Integer)) throw new IllegalArgumentException("Required integer field: " + key);
        return (Integer) value;
    }

    private File fixtureFile(String path) throws Exception {
        File file = new File(path).getCanonicalFile();
        File external = getTargetContext().getExternalFilesDir(null);
        File temporaryFixtures = new File("/data/local/tmp/gtp-community-fixtures").getCanonicalFile();
        if (!within(file, temporaryFixtures) && (external == null || !within(file, external.getCanonicalFile())))
            throw new SecurityException("Input must be in the target external files directory or dedicated gtp-community-fixtures directory");
        if (!file.isFile()) throw new IOException("Input is not a readable regular fixture file");
        return file;
    }

    private static boolean within(File file, File directory) {
        return file.getPath().startsWith(directory.getPath() + File.separator);
    }

    private static byte[] readFile(File file, int limit) throws Exception {
        if (file.length() > limit) throw new IllegalArgumentException("Fixture exceeds byte limit: " + limit);
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() > limit - count) throw new IllegalArgumentException("Fixture exceeds byte limit: " + limit);
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        char[] hex = "0123456789abcdef".toCharArray();
        char[] output = new char[digest.length * 2];
        for (int i = 0; i < digest.length; i++) {
            output[i * 2] = hex[(digest[i] & 255) >>> 4];
            output[i * 2 + 1] = hex[digest[i] & 15];
        }
        return new String(output);
    }

    private Object callStatic(String className, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = Class.forName(className, true, targetLoader);
        return invoke(type.getMethod(name, types), null, args);
    }

    private Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        return invoke(target.getClass().getMethod(name, types), target, args);
    }

    private Object serviceCall(Object target, String interfaceName, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = Class.forName(interfaceName, true, targetLoader);
        return invoke(type.getMethod(name, types), target, args);
    }

    private Object invoke(Method method, Object target, Object... args) throws Exception {
        JSONObject entry = new JSONObject().put("api", method.getDeclaringClass().getName() + "." + method.getName())
                .put("completed", false);
        invocations.put(entry);
        try {
            Object value = method.invoke(target, args);
            entry.put("completed", true);
            return value;
        } catch (InvocationTargetException error) {
            Throwable cause = error.getTargetException();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw error;
        }
    }

    private static Throwable rootCause(Throwable error) {
        Set<Throwable> seen = new HashSet<>();
        while (seen.add(error)) {
            Throwable next = error instanceof InvocationTargetException
                    ? ((InvocationTargetException) error).getTargetException() : error.getCause();
            if (next == null || seen.contains(next)) return error;
            error = next;
        }
        return error;
    }
}
