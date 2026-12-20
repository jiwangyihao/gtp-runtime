// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import com.hello.sandbox.app.VirtualContainerBootstrap
import io.github.community.gtp.host.ContainerProcesses
import io.github.community.gtp.runtime.InstallationQueryStore
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.Permission
import java.util.function.Supplier
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** Compiles and executes the production Kotlin Repository and ViewModel, not a Java helper. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class GtpHostInstallationQueryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val pkg = "sample.kotlin.query"
    private val signatures = listOf("e".repeat(64))
    private fun row(user: Int): Path = InstallationQueryStore.root(temporary.root).resolve("$user/$pkg.json")
    private fun leasePath(bytes: ByteArray): Path {
        val generation = JSONObject(String(bytes, 65, bytes.size - 65, Charsets.UTF_8)).getString("generation")
        return row(0).resolveSibling("$pkg.json.$generation.lease")
    }
    private fun install(user: Int, version: Long) {
        InstallationQueryStore.begin(temporary.root, user, pkg).use {
            it.commit(InstallationQueryStore.Facts(version, "v$version", user * 100000 + 10001, true, signatures))
        }
    }
    private fun model(context: Context) = GtpHostViewModel.forInstallationQuery(context)
    private fun assertState(model: GtpHostViewModel.InstallationQuery, user: String?, expected: String): JSONObject {
        val result = model.queryInstallation(user, pkg)
        assertEquals(result, model.result.value)
        return JSONObject(result).also { assertEquals(expected, it.getString("status")) }
    }

    @Test fun factoryAndInvalidTuplesNeverReadContextOrEnterNormalConstruction() {
        val guarded = ColdContext(temporary.root)
        val model = model(guarded)
        assertNull(model.result.value)
        assertEquals(0, guarded.rootReads)
        for (id in listOf(null, "", "2", "-1", "01", "21474", "2147483647", "0/../2")) {
            assertState(model, id, "rejected")
        }
        assertEquals("rejected", JSONObject(model.queryInstallation("0", "../sample.game")).getString("status"))
        assertEquals(0, guarded.rootReads)
        assertTrue(guarded.forbidden.isEmpty())
        assertArrayEquals(emptyArray<String>(), temporary.root.list())
        // The normal constructor is intentionally distinct and still uses its regular initialization.
        assertThrows(AssertionError::class.java) { GtpHostViewModel(guarded, throwingSettings()) }
        assertEquals(listOf("applicationContext"), guarded.forbidden)
    }

    @Test fun realRepositoryColdMethodIsTupleScopedAndRejectsBeforeRootSupplier() {
        val neverResolve = Supplier<File> { throw AssertionError("directory resolution before validation") }
        assertEquals("rejected", GtpHostRepository.queryInstallation(neverResolve, "2", pkg).getString("status"))
        assertEquals("rejected", GtpHostRepository.queryInstallation(neverResolve, "0", "../bad.package").getString("status"))
        install(0, 7); install(1, 13)
        val root = Supplier { temporary.root }
        assertEquals(7, GtpHostRepository.queryInstallation(root, "0", pkg).getJSONObject("record").getInt("versionCode"))
        assertEquals(13, GtpHostRepository.queryInstallation(root, "1", pkg).getJSONObject("record").getInt("versionCode"))
    }

    @Test fun productionViewModelPublishesAllFiveOutcomesAndDoesNotRetainAnOldSuccess() {
        val guarded = ColdContext(temporary.root)
        val model = model(guarded)
        assertState(model, "0", "unknown")
        InstallationQueryStore.begin(temporary.root, 0, pkg).use {
            assertState(model, "0", "busy")
            it.commit(InstallationQueryStore.Facts(21, "v21", 10001, true, signatures))
            assertFalse(assertState(model, "0", "busy").has("record"))
        }
        val installed = assertState(model, "0", "installed")
        assertEquals(21, installed.getJSONObject("record").getInt("versionCode"))
        assertState(model, "2", "rejected")
        InstallationQueryStore.begin(temporary.root, 0, pkg).use {
            it.commit(null)
            assertFalse(assertState(model, "0", "busy").has("record"))
        }
        assertState(model, "0", "not_installed")
        Files.delete(row(0))
        val missing = assertState(model, "0", "unknown")
        assertEquals("isolated_record_missing", missing.getString("reason"))
        assertFalse(missing.has("record"))
        Files.write(row(0), byteArrayOf(1, 2, 3))
        assertState(model, "0", "unknown")
        assertFalse(JSONObject(model.result.value!!).has("record"))
        assertTrue(guarded.forbidden.isEmpty())
        println("KOTLIN_HOST_FIVE_OUTCOMES installed/rejected/not_installed/busy/unknown observed")
    }

    @Test fun interruptedAndDeniedQueriesStayUnknownWithoutRefreshRecoveryOrWrites() {
        val guarded = ColdContext(temporary.root)
        val model = model(guarded)
        install(0, 1)
        InstallationQueryStore.begin(temporary.root, 0, pkg).close()
        val before = Files.readAllBytes(row(0))
        assertEquals("interrupted_transaction", assertState(model, "0", "unknown").getString("reason"))
        guarded.denyRoot = true
        assertEquals("isolated_record_unreadable", assertState(model, "0", "unknown").getString("reason"))
        guarded.denyRoot = false
        Files.write(row(0), byteArrayOf(9, 8, 7))
        val corrupt = Files.readAllBytes(row(0))
        assertState(model, "0", "unknown")
        assertArrayEquals(corrupt, Files.readAllBytes(row(0)))
        assertTrue(before.isNotEmpty())
        assertTrue(guarded.forbidden.isEmpty())
        install(0, 23)
        assertEquals(23, assertState(model, "0", "installed").getJSONObject("record").getInt("versionCode"))
    }

    @Suppress("removal")
    @Test fun realKotlinCallerIsReadOnlyAndCannotAccessSharedStateOrOtherUsers() {
        org.junit.Assume.assumeTrue("allow" == System.getProperty("java.security.manager"))
        install(0, 11); install(1, 19)
        val poison = InstallationQueryStore.root(temporary.root).resolve("2/$pkg.json")
        Files.createDirectories(poison.parent); Files.write(poison, byteArrayOf(42))
        val forbiddenFiles = listOf("shared_prefs/gtp_host_ui_v1.xml", "shared_prefs/pref_app.xml", "sandbox/system/user.conf",
            "sandbox/data/app/$pkg/package.conf", "files/gtp/community.json", "sandbox/data/user/2/$pkg/fixture.marker")
        forbiddenFiles.forEach { name ->
            val file = temporary.root.toPath().resolve(name)
            Files.createDirectories(file.parent); Files.write(file, byteArrayOf(1, 4, 9))
        }
        val snapshots = (forbiddenFiles.map { temporary.root.toPath().resolve(it) } + listOf(row(0), row(1), poison))
            .associateWith { Files.readAllBytes(it) }
        val guarded = ColdContext(temporary.root)
        val model = model(guarded)
        val base = temporary.root.absolutePath
        val allowed = setOf("$base/files", InstallationQueryStore.root(temporary.root).toString(), row(0).parent.toString(),
            row(0).parent.resolve(InstallationQueryStore.USER_EPOCH).toString(), row(0).toString(),
            leasePath(snapshots.getValue(row(0))).toString())
        val reads = mutableListOf<String>()
        val violations = mutableListOf<String>()
        val previous = System.getSecurityManager()
        val attached: Boolean = ReflectionHelpers.getStaticField(VirtualContainerBootstrap::class.java, "attached")
        val started: Boolean = ReflectionHelpers.getStaticField(VirtualContainerBootstrap::class.java, "started")
        System.setSecurityManager(object : SecurityManager() {
            override fun checkPermission(permission: Permission) {}
            override fun checkRead(file: String) {
                if (file.startsWith(base)) {
                    reads += file
                    if (file !in allowed) { violations += "read:$file"; throw SecurityException(file) }
                }
            }
            override fun checkWrite(file: String) { if (file.startsWith(base)) { violations += "write:$file"; throw SecurityException(file) } }
            override fun checkDelete(file: String) { if (file.startsWith(base)) { violations += "delete:$file"; throw SecurityException(file) } }
        })
        try {
            assertEquals(11, assertState(model, "0", "installed").getJSONObject("record").getInt("versionCode"))
            assertState(model, "2", "rejected")
        } finally { System.setSecurityManager(previous) }
        assertEquals(attached, ReflectionHelpers.getStaticField<Boolean>(VirtualContainerBootstrap::class.java, "attached"))
        assertEquals(started, ReflectionHelpers.getStaticField<Boolean>(VirtualContainerBootstrap::class.java, "started"))
        assertTrue(violations.toString(), violations.isEmpty())
        assertTrue(reads.contains(row(0).toString()))
        assertTrue(guarded.forbidden.isEmpty())
        snapshots.forEach { (file, bytes) -> assertArrayEquals(bytes, Files.readAllBytes(file)) }
        println("KOTLIN_COLD_READ_GUARD allowed=$reads violations=$violations bootstrapAttached=$attached bootstrapStarted=$started")
    }

    @Test fun coldFactoryDoesNotConsultSavedModeConsentOrMigrationInputs() {
        val real = RuntimeEnvironment.getApplication()
        for (mode in GtpRuntimeMode.entries) for (accepted in listOf(false, true)) {
            real.getSharedPreferences("gtp_host_ui_v1", Context.MODE_PRIVATE).edit()
                .putString("runtimeMode", mode.name).putInt("selectedUserId", 2).putString("style", "MIUIX")
                .remove("installerxDisplayMigrated").commit()
            real.getSharedPreferences("pref_app", Context.MODE_PRIVATE).edit()
                .putBoolean("has_show_privacy_policy_dlg", !accepted).commit()
            val modeBefore = real.getSharedPreferences("gtp_host_ui_v1", Context.MODE_PRIVATE).all.toMap()
            val consentBefore = real.getSharedPreferences("pref_app", Context.MODE_PRIVATE).all.toMap()
            val guarded = ColdContext(temporary.root)
            assertState(model(guarded), "1", "unknown")
            assertTrue(guarded.forbidden.isEmpty())
            assertEquals(modeBefore, real.getSharedPreferences("gtp_host_ui_v1", Context.MODE_PRIVATE).all)
            assertEquals(consentBefore, real.getSharedPreferences("pref_app", Context.MODE_PRIVATE).all)
        }
    }

    @Test fun coldProcessClassificationAndIndependentResultsAreStable() {
        val host = "top.jwyihao.gtp.runtime"
        val process = host + GtpHostViewModel.INSTALLATION_QUERY_PROCESS_SUFFIX

        assertFalse(ContainerProcesses.needsEarlyAttach(host, process, ":black", 50))
        assertTrue(ContainerProcesses.needsEarlyAttach(host, "$host:black", ":black", 50))
        val one = model(ColdContext(temporary.root)); val two = model(ColdContext(temporary.root))
        assertState(one, "0", "unknown")
        assertNull(two.result.value)
    }
    @Test(timeout = 15000) fun haltedWriterIsBusyWhileAliveThenReadOnlyUnknownAndRecoverable() {
        val model = model(ColdContext(temporary.root))
        val child = process("write")
        try {
            assertEquals("WRITER_ACTIVE", child.inputStream.bufferedReader().readLine())
            val lease = leasePath(Files.readAllBytes(row(0)))
            val files = listOf(row(0), row(0).parent.resolve(InstallationQueryStore.USER_EPOCH), lease)
            val before = files.associateWith { Files.readAllBytes(it) }
            val times = files.associateWith { Files.getLastModifiedTime(it) }
            assertState(model, "0", "busy")
            child.outputStream.write(1); child.outputStream.flush()
            assertTrue(child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0, child.exitValue())
            assertEquals("interrupted_transaction", assertState(model, "0", "unknown").getString("reason"))
            before.forEach { (file, bytes) -> assertArrayEquals(bytes, Files.readAllBytes(file)) }
            times.forEach { (file, time) -> assertEquals(time, Files.getLastModifiedTime(file)) }
            assertTrue(Files.exists(lease)) // Readers did not recover, delete or rewrite anything.
            install(0, 31)
            assertEquals(31, assertState(model, "0", "installed").getJSONObject("record").getInt("versionCode"))
            assertFalse(Files.exists(lease)) // Only the next normal exact-tuple mutation reclaimed it.
            println("HALTED_WRITER live=busy exit=0 withoutClose=true afterExit=unknown readWrites=0 recovery=installed")
        } finally { if (child.isAlive) { child.destroyForcibly(); child.waitFor() } }
    }

    @Test(timeout = 15000) fun sameJvmQueriesDoNotReleaseWriterOwnershipObservedByAnotherJvm() {
        val model = model(ColdContext(temporary.root))
        InstallationQueryStore.begin(temporary.root, 0, pkg).use { writer ->
            repeat(4) { assertState(model, "0", "busy") }
            val alias = Files.createSymbolicLink(temporary.root.toPath().resolve("alias"), temporary.root.toPath())
            for (root in listOf(File(temporary.root, "."), alias.toFile())) {
                val result = assertState(model(ColdContext(root)), "0", "busy")
                assertEquals("transaction_in_progress", result.getString("reason"))
                assertFalse(result.has("record"))
            }
            val observer = process("read")
            try {
                val output = observer.inputStream.bufferedReader().readLine()
                assertTrue(output.startsWith("QUERY_RESULT "))
                val remote = JSONObject(output.removePrefix("QUERY_RESULT "))
                assertEquals("busy", remote.getString("status"))
                assertEquals("transaction_in_progress", remote.getString("reason"))
                assertTrue(observer.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(0, observer.exitValue())
                writer.commit(InstallationQueryStore.Facts(33, "v33", 10001, true, signatures))
                println("SAME_JVM_LEASE original=4 aliases=2 independentJvm=busy descriptorCloseReleasedWriter=false")
            } finally { if (observer.isAlive) { observer.destroyForcibly(); observer.waitFor() } }
        }
        assertState(model, "0", "installed")
    }

    @Suppress("removal") @Test(timeout = 15000) fun concurrentDeadLeaseProbesAreNotLivenessAndCannotBlockNewMutation() {
        org.junit.Assume.assumeTrue("allow" == System.getProperty("java.security.manager"))
        val child = process("write")
        try {
            assertEquals("WRITER_ACTIVE", child.inputStream.bufferedReader().readLine())
            child.outputStream.write(1); child.outputStream.flush()
            assertTrue(child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
        } finally { if (child.isAlive) { child.destroyForcibly(); child.waitFor() } }
        val lease = leasePath(Files.readAllBytes(row(0))).toString()
        val entered = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val intercepted = java.util.concurrent.atomic.AtomicBoolean()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val previous = System.getSecurityManager()
        System.setSecurityManager(object : SecurityManager() {
            override fun checkPermission(permission: Permission) {}
            override fun checkRead(file: String) {
                if (lease == file && intercepted.compareAndSet(false, true)) {
                    entered.countDown()
                    check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
            }
        })
        try {
            val first = executor.submit<String> { model(ColdContext(temporary.root)).queryInstallation("0", pkg) }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertState(model(ColdContext(temporary.root)), "0", "unknown")
            install(0, 35) // Must complete while the older read probe is still held at its IO boundary.
            resume.countDown()
            val oldResult = JSONObject(first.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("record_changed", oldResult.getString("reason"))
            assertEquals(35, assertState(model(ColdContext(temporary.root)), "0", "installed").getJSONObject("record").getInt("versionCode"))
            println("DEAD_LEASE_INTERLEAVING concurrentReader=unknown writerCompletedBeforeProbeResumed=true oldReader=record_changed")
        } finally {
            resume.countDown(); System.setSecurityManager(previous); executor.shutdownNow()
        }
    }

    @Suppress("removal") @Test fun activeOldGenerationMustReopenCurrentRecordBeforeReturningBusy() {
        org.junit.Assume.assumeTrue("allow" == System.getProperty("java.security.manager"))
        install(0, 37)
        val replacement = Files.readAllBytes(row(0))
        InstallationQueryStore.begin(temporary.root, 0, pkg).use {
            val previous = System.getSecurityManager()
            var opens = 0
            System.setSecurityManager(object : SecurityManager() {
                override fun checkPermission(permission: Permission) {}
                override fun checkRead(file: String) {
                    if (file == row(0).toString() && ++opens == 2) Files.write(row(0), replacement)
                }
            })
            val result = try { model(ColdContext(temporary.root)).queryInstallation("0", pkg) }
            finally { System.setSecurityManager(previous) }
            assertEquals("record_changed", JSONObject(result).getString("reason"))
            assertEquals(37, assertState(model(ColdContext(temporary.root)), "0", "installed").getJSONObject("record").getInt("versionCode"))
        }
        assertState(model(ColdContext(temporary.root)), "0", "installed")
    }

    private fun process(mode: String): Process = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").absolutePath, "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1",
        "-cp", System.getProperty("java.class.path"), "io.github.community.gtp.runtime.InstallationQueryWriterProcess",
        mode, temporary.root.absolutePath, "0", pkg,
    ).redirectError(ProcessBuilder.Redirect.INHERIT).start()

    private fun throwingSettings(): com.rosan.installer.domain.settings.repository.AppSettingsRepository =
        java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader,
            arrayOf(com.rosan.installer.domain.settings.repository.AppSettingsRepository::class.java)) { _, _, _ ->
            throw AssertionError("settings access in normal-constructor contrast")
        } as com.rosan.installer.domain.settings.repository.AppSettingsRepository

    private class ColdContext(private val root: File) : ContextWrapper(RuntimeEnvironment.getApplication()) {
        var rootReads = 0
        var denyRoot = false
        val forbidden = mutableListOf<String>()
        private fun fail(name: String): Nothing { forbidden += name; throw AssertionError("cold path touched $name") }
        override fun getApplicationInfo(): ApplicationInfo {
            rootReads++
            if (denyRoot) throw SecurityException("fixture private directory denied")
            return ApplicationInfo().apply { dataDir = root.absolutePath }
        }
        override fun getApplicationContext(): Context = fail("applicationContext")
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = fail("preferences:$name")
        override fun getFilesDir(): File = fail("filesDir")
        override fun getCacheDir(): File = fail("cacheDir")
        override fun getPackageManager(): PackageManager = fail("packageManager")
        override fun getContentResolver(): ContentResolver = fail("contentResolver")
        override fun getAssets(): AssetManager = fail("assets")
        override fun startActivity(intent: Intent): Unit = fail("startActivity")
        override fun startService(intent: Intent): android.content.ComponentName = fail("startService")
    }
}
