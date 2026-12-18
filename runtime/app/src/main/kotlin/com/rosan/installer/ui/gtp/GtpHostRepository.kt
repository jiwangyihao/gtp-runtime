// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ApkAssets
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.hello.sandbox.SandBoxCore
import com.hello.sandbox.community.CommunityCatalog
import com.hello.sandbox.entity.pm.InstallOption
import com.hello.sandbox.entity.pm.PackageInstallRequest
import com.hello.sandbox.entity.pm.PackageInstallation
import com.hello.sandbox.fake.frameworks.BUserManager
import com.hello.sandbox.fake.frameworks.BXposedManager
import com.hello.sandbox.app.VirtualContainerBootstrap
import io.github.community.gtp.runtime.TargetInstallationInfo
import io.github.community.gtp.runtime.GtpPackStore
import io.github.community.gtp.runtime.InstallationQueryStore
import io.github.community.gtp.community.CommunityProtocol
import io.github.community.gtp.xposed.GtpXposedStatus
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.function.Supplier
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

internal class GtpHostRepository(private val context: Context) {
    private val hostPreferences = context.getSharedPreferences("gtp_host_ui_v1", Context.MODE_PRIVATE)
    private val consentPreferences = context.getSharedPreferences("pref_app", Context.MODE_PRIVATE)
    val packs: GtpPackStore = GtpPackStore.get(context)
    private val icons = LruCache<String, Bitmap>(96)

    private fun ensureVirtualMode() {
        check(runtimeMode() == GtpRuntimeMode.VIRTUAL_CONTAINER) { "此操作仅适用于免 Root 虚拟环境模式" }
        VirtualContainerBootstrap.ensureStarted(context)
    }
    private val virtualCatalog: CommunityCatalog get() { ensureVirtualMode(); return CommunityCatalog.get(context) }
    private val pm get() = checkNotNull(SandBoxCore.getBPackageManager().service) { "虚拟 PackageManager 服务未连接" }
    private val am get() = checkNotNull(SandBoxCore.getBActivityManager().service) { "虚拟 ActivityManager 服务未连接" }
    private val users get() = checkNotNull(BUserManager.get().service) { "虚拟用户服务未连接" }
    private val modules get() = checkNotNull(BXposedManager.get().service) { "模块服务未连接" }

    fun consentAccepted(): Boolean = !consentPreferences.getBoolean("has_show_privacy_policy_dlg", true)
    fun acceptConsent() {
        check(consentPreferences.edit().putBoolean("has_show_privacy_policy_dlg", false).commit()) { "无法保存使用同意状态" }
    }
    fun requireConsent() = check(consentAccepted()) { "请先阅读并同意使用说明" }

    fun onlinePreferences() = GtpOnlineState(
        sourceId = hostPreferences.getString("onlineSourceId", null).orEmpty(),
        mirrorPrefix = hostPreferences.getString("onlineMirrorPrefix", null).orEmpty(),
    )

    fun chooseOnlineSource(sourceId: String, customUrl: String, mirrorPrefix: String): GtpOnlineState {
        val prefix = GtpPackStore.validateMirrorPrefix(mirrorPrefix)
        val url = customUrl.trim().takeIf { it.isNotEmpty() }?.let { CommunityProtocol.https(it) }
        fun findSource() = packs.snapshot().getJSONArray("sources").objects().firstOrNull {
            if (url == null) it.getString("id") == sourceId else it.optString("url") == url
        }
        var source = findSource()
        if (source == null && url != null) {
            if (prefix.isNotEmpty()) require(CommunityProtocol.exportableUrl(url)) { "带凭据的地址不可使用镜像" }
            packs.addSource(url)
            source = findSource()
        }
        val selected = requireNotNull(source) { "请先选择或添加来源" }
        if (url == GtpPackStore.OFFICIAL_INDEX && !selected.optBoolean("enabled")) {
            packs.setSourceEnabled(selected.getString("id"), true)
        } else check(selected.optBoolean("enabled") && !selected.optBoolean("requiresUrl")) { "请先在来源页启用该来源" }
        if (prefix.isNotEmpty()) require(CommunityProtocol.exportableUrl(selected.getString("url"))) { "带凭据的地址不可使用镜像" }
        val id = selected.getString("id")
        check(hostPreferences.edit().putString("onlineSourceId", id).putString("onlineMirrorPrefix", prefix).commit()) {
            "无法保存译包来源"
        }
        return GtpOnlineState(sourceId = id, mirrorPrefix = prefix)
    }

    fun runtimeMode(): GtpRuntimeMode {
        val saved = hostPreferences.getString("runtimeMode", null)
        if (saved != null) {
            runCatching { return GtpRuntimeMode.valueOf(saved) }
        }
        return if (GtpXposedStatus.isActive()) GtpRuntimeMode.DIRECT_XPOSED else GtpRuntimeMode.VIRTUAL_CONTAINER
    }
    fun setRuntimeMode(mode: GtpRuntimeMode) {
        check(hostPreferences.edit().putString("runtimeMode", mode.name).commit()) { "无法保存运行模式" }
        packs.syncXposedConfig()
    }
    fun selectedUser(): Int = hostPreferences.getInt("selectedUserId", 0)
    fun selectUser(user: Int) {
        ensureVirtualMode()
        require(user >= 0 && users.exists(user)) { "虚拟空间不存在" }
        check(hostPreferences.edit().putInt("selectedUserId", user).commit()) { "无法保存空间选择" }
    }
    fun createUser() {
        ensureVirtualMode()
        var id = 1
        while (users.exists(id)) {
            check(id < Int.MAX_VALUE) { "没有可用的虚拟空间编号" }
            id++
        }
        check(users.createUser(id)?.id == id) { "创建虚拟空间失败" }
        selectUser(id)
    }
    fun bootstrap() { ensureVirtualMode(); GtpMicrogBootstrap(context).ensureInstalled() }

    private data class ArtifactImport(val bytes: ByteArray, val displayName: String, val origin: String)
    private var pendingArtifactImport: ArtifactImport? = null

    fun snapshot(): GtpHostState {
        val mode = runtimeMode()
        val virtual = mode == GtpRuntimeMode.VIRTUAL_CONTAINER
        if (virtual) ensureVirtualMode()
        val allUsers = if (!virtual) emptyList() else checkNotNull(users.users) { "用户服务返回了空响应" }.filter { it.id >= 0 }.map { it.id }.sorted()
        val user = selectedUser().takeIf { it in allUsers } ?: allUsers.firstOrNull() ?: 0
        val community = if (virtual) virtualCatalog.snapshot(user) else packs.snapshot()
        val assignments = community.getJSONArray("assignments").objects()
        val directAssignments = community.optJSONArray("directAssignments")?.objects().orEmpty()
        val installedArtifacts = community.getJSONArray("installed").objects()
        val installedByKey = installedArtifacts.associateBy { it.getString("key") }
        val xposedActive = GtpXposedStatus.isActive()
        val xposedFrameworkVersion = GtpXposedStatus.frameworkVersion()
        val directGames = if (virtual) emptyList() else buildDirectGames(directAssignments, installedArtifacts, installedByKey)
        val games = ArrayList<GtpGame>()
        // 模块装在 Xposed 专用空间，但虚拟 PM 的空间安装列表里也会出现它们；它们不是游戏。
        val moduleStates = if (!virtual) emptyMap() else checkNotNull(modules.installedModules) { "模块列表返回了空响应" }.associateBy { it.packageName }
        for (id in allUsers) {
            val installed = checkNotNull(pm.getInstalledPackages(PackageManager.GET_META_DATA, id)) { "安装列表返回了空响应" }
            for (info in installed) {
                if (isManagedPackage(info.packageName) || info.packageName in moduleStates) continue
                val record = checkNotNull(pm.getPackageInstallation(info.packageName, id)) { "安装记录缺失：$id:${info.packageName}" }
                val app = checkNotNull(info.applicationInfo) { "应用信息缺失：${info.packageName}" }
                val assignment = assignments.firstOrNull { it.getInt("userId") == id && it.getString("packageName") == info.packageName }
                val packKeys = assignment?.optJSONArray("packKeys")?.strings().orEmpty()
                games += GtpGame(
                    userId = id, packageName = info.packageName,
                    label = app.loadLabel(context.packageManager).toString(),
                    versionName = record.versionName.orEmpty(), versionCode = record.versionCode,
                    icon = icon(app, record.baseCodePath + ":" + record.versionCode),
                    running = running(id, info.packageName),
                    supported = packKeys.isNotEmpty() && packKeys.all { key -> installedByKey[key]?.let { matchesTranslationTarget(it, record) } == true },
                    officialTranslation = record.officialHookEnabled,
                    basePath = record.baseCodePath.orEmpty(), splitPaths = record.splitCodePaths.toList(),
                    splitNames = record.splitNames.toList(), signatures = record.signatureSha256.toList(),
                    virtualUid = record.virtualUid, dataDir = record.dataDir.orEmpty(),
                    installer = record.installingPackageName.orEmpty(), origin = record.installationOrigin.orEmpty(),
                    packKeys = packKeys,
                )
            }
        }
        val scopes = community.optJSONObject("moduleScopes") ?: JSONObject()
        val pending = community.optJSONObject("pendingModuleScopes") ?: JSONObject()
        fun catalogArtifact(row: JSONObject, missing: Boolean = false): GtpArtifact {
            val modulePackage = row.optString("modulePackage")
            return artifact(row, missing, moduleStates[modulePackage]?.enable == true,
                scopes.optJSONArray(modulePackage)?.strings().orEmpty(),
                pending.optJSONArray(modulePackage)?.strings())
        }
        val microg = if (!virtual) "直连模式不使用容器 microG" else listOf("com.google.android.gms", "com.android.vending").map { packageName ->
            pm.getPackageInstallation(packageName, user)?.let { "$packageName ${it.versionName}" } ?: "$packageName 未安装"
        }.joinToString("\n") + "\n仅为安装状态，不代表账号、许可或 Integrity 通过"
        return GtpHostState(
            loading = false, consentAccepted = consentAccepted(),
            runtimeMode = mode, xposedActive = xposedActive, xposedFrameworkVersion = xposedFrameworkVersion,
            userId = user, users = allUsers,
            games = games.sortedWith(compareBy<GtpGame> { it.userId }.thenBy { it.label }),
            directGames = directGames,
            sources = community.getJSONArray("sources").objects().map {
                GtpSource(it.getString("id"), it.getString("name"), it.optString("url"), it.optBoolean("enabled"),
                    it.optInt("entryCount"), it.optLong("lastSuccess"), it.optString("lastError"), it.optBoolean("requiresUrl"))
            },
            installed = installedArtifacts.map { catalogArtifact(it) },
            available = community.getJSONArray("available").objects().map { catalogArtifact(it) },
            missing = community.getJSONArray("missingPins").objects().map { catalogArtifact(it, true) },
            modulesEnabled = virtual && modules.isXPEnable, microgStatus = microg,
        )
    }

    private fun artifact(row: JSONObject, missing: Boolean = false, moduleEnabled: Boolean = false,
        scope: List<String> = emptyList(), pendingScope: List<String>? = null): GtpArtifact = GtpArtifact(
        key = row.getString("key"), id = row.getString("id"), type = row.getString("type"),
        name = row.optString("name", row.getString("id")), version = row.getString("version"),
        sourceId = row.getString("sourceId"), sourceName = row.optString("sourceName", row.getString("sourceId")),
        sha256 = row.getString("sha256"), authors = row.optJSONArray("authors")?.strings().orEmpty(),
        license = row.optString("license", "未声明"), description = row.optString("description"),
        homepage = row.optString("homepage"), targets = row.optJSONArray("targetPackages")?.strings().orEmpty(),
        targetVersion = row.optJSONObject("targetConstraints")?.optString("versionName").orEmpty(),
        byteLength = row.optJSONObject("manifest")?.optJSONObject("artifact")?.optLong("byteLength") ?: 0L,
        targetConstraints = row.optJSONObject("targetConstraints")?.toString(2)
            ?: row.optJSONObject("manifest")?.optJSONArray("targets")?.toString(2).orEmpty(),
        engine = row.optString("engine"),
        webOrigins = row.optJSONArray("webOrigins")?.objects()?.map {
            GtpWebOrigin(it.getString("origin"), it.getString("pathPrefix"))
        }.orEmpty(),
        recommendedModules = row.optJSONArray("recommendedModules")?.objects()?.map {
            GtpRecommendedModule(it.getString("package"), it.optJSONArray("provides")?.strings().orEmpty())
        }.orEmpty(),
        engineHooks = parseEngineHooks(row.optJSONObject("engineHooks")),
        ruleCount = row.optInt("ruleCount"),
        installed = !missing && row.optBoolean("installed"), missing = missing,
        updateAvailable = row.optBoolean("updateAvailable"), modulePackage = row.optString("modulePackage"),
        validationError = row.optString("validationError"),
        moduleEnabled = moduleEnabled, scope = scope, pendingScope = pendingScope,
    )

    private fun parseEngineHooks(obj: JSONObject?): GtpEngineHooksSummary {
        if (obj == null || obj.length() == 0) return GtpEngineHooksSummary()
        val tableHooks = obj.optJSONArray("tableHooks")?.objects()?.map { row ->
            val id = row.optString("id")
            val asm = row.optString("assembly")
            val ns = row.optString("namespace")
            val cls = row.optString("class")
            val method = row.optString("method")
            val fq = if (ns.isEmpty()) "$cls.$method" else "$ns.$cls.$method"
            if (id.isEmpty()) "$asm :: $fq" else "$id ($asm :: $fq)"
        }.orEmpty()
        val imageOwners = obj.optJSONArray("imageOwners")?.objects()?.map { row ->
            val id = row.optString("id")
            val asm = row.optString("assembly")
            val ns = row.optString("namespace")
            val cls = row.optString("class")
            val methods = row.optJSONArray("hookMethods")?.length() ?: 0
            val fq = if (ns.isEmpty()) cls else "$ns.$cls"
            if (id.isEmpty()) "$asm :: $fq ($methods 方法)" else "$id ($asm :: $fq, $methods 方法)"
        }.orEmpty()
        val textComposers = obj.optJSONArray("textComposers")?.objects()?.map { row ->
            val id = row.optString("id")
            val kind = row.optString("kind")
            if (id.isEmpty()) kind else "$id ($kind)"
        }.orEmpty()
        return GtpEngineHooksSummary(tableHooks, imageOwners, textComposers)
    }

    private fun buildDirectGames(
        directAssignments: List<JSONObject>,
        installedArtifacts: List<JSONObject>,
        installedByKey: Map<String, JSONObject>,
    ): List<GtpDirectGame> {
        val assignmentByPkg = directAssignments.associateBy { it.getString("packageName") }
        val candidatePackages = LinkedHashSet<String>()
        candidatePackages.addAll(assignmentByPkg.keys)
        for (art in installedArtifacts) {
            if (art.optString("type") == "translation-pack") {
                art.optJSONArray("targetPackages")?.strings()?.forEach { candidatePackages.add(it) }
            }
        }
        val result = ArrayList<GtpDirectGame>()
        for (pkg in candidatePackages) {
            if (pkg == context.packageName || isManagedPackage(pkg)) continue
            val info = try {
                context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            }
            val app = info.applicationInfo ?: continue
            val installInfo = runCatching { TargetInstallationInfo.fromAndroidPackageInfo(info, pkg) }.getOrNull()
                ?: continue
            val assignment = assignmentByPkg[pkg]
            val enabled = assignment?.optBoolean("enabled", false) ?: false
            val packKeys = assignment?.optJSONArray("packKeys")?.strings().orEmpty()
            val supported = packKeys.isNotEmpty() && packKeys.all { key ->
                installedByKey[key]?.let { matchesDirectTarget(it, installInfo) } == true
            }
            val hasMatchingPack = installedArtifacts.any { matchesDirectTarget(it, installInfo) }
            result += GtpDirectGame(
                packageName = pkg,
                label = app.loadLabel(context.packageManager).toString(),
                versionName = installInfo.versionName,
                versionCode = installInfo.versionCode,
                icon = icon(app, installInfo.baseCodePath + ":" + installInfo.versionCode),
                enabled = enabled,
                supported = supported,
                basePath = installInfo.baseCodePath,
                splitPaths = installInfo.splitCodePaths,
                signatures = installInfo.signatureSha256,
                packKeys = packKeys,
                hasMatchingInstalledPack = hasMatchingPack,
            )
        }
        return result.sortedWith(
            compareByDescending<GtpDirectGame> { it.enabled && it.packKeys.isNotEmpty() }
                .thenByDescending { it.packKeys.isNotEmpty() }
                .thenByDescending { it.hasMatchingInstalledPack }
                .thenBy { it.label }
        )
    }

    private fun matchesDirectTarget(artifact: JSONObject, targetInfo: TargetInstallationInfo): Boolean {
        if (artifact.optString("type") != "translation-pack") return false
        if (artifact.optString("validationError").isNotEmpty()) return false
        val target = artifact.optJSONObject("targetConstraints") ?: return false
        if (target.optString("packageName") != targetInfo.packageName) return false
        val signatures = target.optJSONArray("signatureSha256")?.strings().orEmpty()
        if (targetInfo.signatureSha256.none { it in signatures }) return false
        if (target.has("versionCode") && target.getLong("versionCode") != targetInfo.versionCode.toLong()) return false
        if (target.has("versionName") && target.getString("versionName") != targetInfo.versionName) return false
        return true
    }

    fun registerDirectGame(packageName: String) {
        require(!isManagedPackage(packageName) && packageName != context.packageName) { "不能选择平台服务或宿主自身" }
        try {
            context.packageManager.getPackageInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            throw IllegalArgumentException("宿主机未安装该应用：$packageName")
        }
        val existing = packs.snapshot().optJSONArray("directAssignments")?.objects()
            ?.firstOrNull { it.optString("packageName") == packageName }
        if (existing == null) {
            packs.setDirectEnabled(packageName, false)
        }
    }

    fun setDirectEnabled(packageName: String, enabled: Boolean) {
        require(!isManagedPackage(packageName) && packageName != context.packageName) { "不能修改平台服务或宿主自身" }
        packs.setDirectEnabled(packageName, enabled)
    }

    fun selectDirectTranslationPacks(packageName: String, keys: List<String>) {
        require(!isManagedPackage(packageName) && packageName != context.packageName) { "不能修改平台服务或宿主自身" }
        packs.selectDirectTranslationPacks(packageName, keys)
    }

    fun launchDirectGame(packageName: String) {
        require(!isManagedPackage(packageName) && packageName != context.packageName) { "不能直接启动平台服务或宿主自身" }
        packs.syncXposedConfig()
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw IllegalStateException("该应用没有可启动的 Activity：$packageName")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun syncXposedConfig() {
        packs.syncXposedConfig()
    }

    private fun matchesTranslationTarget(artifact: JSONObject, record: PackageInstallation): Boolean {
        if (artifact.optString("type") != "translation-pack") return false
        if (artifact.optString("validationError").isNotEmpty()) return false
        val target = artifact.optJSONObject("targetConstraints") ?: return false
        if (target.optString("packageName") != record.packageName) return false
        val signatures = target.optJSONArray("signatureSha256")?.strings().orEmpty()
        if (record.signatureSha256.none { it in signatures }) return false
        if (target.has("versionCode") && target.getLong("versionCode") != record.versionCode.toLong()) return false
        if (target.has("versionName") && target.getString("versionName") != record.versionName) return false
        return true
    }

    private fun icon(app: ApplicationInfo, key: String): Bitmap? {
        icons.get(key)?.let { return it }
        val drawable = try { app.loadIcon(context.packageManager) } catch (_: android.content.res.Resources.NotFoundException) { return null }
        return drawable.toBitmap(96, 96).also { icons.put(key, it) }
    }
    private fun running(user: Int, packageName: String): Boolean {
        val response = checkNotNull(am.getRunningAppProcesses(packageName, user)) { "运行状态返回了空响应" }
        return response.mAppProcessInfoList.isNotEmpty()
    }
    private fun game(user: Int, packageName: String): PackageInstallation {
        ensureVirtualMode()
        require(user >= 0 && !isManagedPackage(packageName)) { "不能通过游戏操作修改平台服务" }
        return checkNotNull(pm.getPackageInstallation(packageName, user)) { "游戏在该空间中未安装" }
    }
    fun deviceApps(): List<GtpDeviceApp> = context.packageManager.getInstalledPackages(0)
        .filter { it.packageName != context.packageName && !isManagedPackage(it.packageName) && it.applicationInfo != null }
        .map { info ->
            val app = checkNotNull(info.applicationInfo)
            GtpDeviceApp(info.packageName, app.loadLabel(context.packageManager).toString(), info.versionName.orEmpty(),
                app.splitSourceDirs?.size ?: 0, icon(app, app.sourceDir + ":" + info.longVersionCode))
        }.sortedBy { it.label }

    fun importDeviceApp(packageName: String, user: Int) {
        ensureVirtualMode()
        require(!isManagedPackage(packageName) && packageName != context.packageName) { "不能导入平台服务或宿主自身" }
        val info = context.packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val app = checkNotNull(info.applicationInfo)
        val source = context.packageManager.getInstallSourceInfo(packageName)
        install(PackageInstallRequest(user, app.sourceDir, InstallOption.installBySystem())
            .setSplitCodePaths(app.splitSourceDirs?.toList().orEmpty())
            .setInstallSource(source.initiatingPackageName, source.originatingPackageName, source.installingPackageName)
            .setInstallationOrigin("device-package"))
    }

    fun importGameFiles(uris: List<Uri>, user: Int) {
        ensureVirtualMode()
        require(uris.isNotEmpty()) { "请同时选择 base APK 和需要的 split APK" }
        val directory = File(context.cacheDir, "gtp-game-import-${UUID.randomUUID()}")
        check(directory.mkdirs()) { "无法创建导入暂存目录" }
        try {
            val apks = uris.mapIndexed { index, uri ->
                val file = File(directory, "$index.apk")
                checkNotNull(context.contentResolver.openInputStream(uri)) { "无法打开所选 APK" }.use { input -> file.outputStream().use { input.copyTo(it) } }
                file to manifest(file)
            }
            val base = apks.filter { it.second.split.isEmpty() }.singleOrNull()
                ?: throw IllegalArgumentException("必须选择且只能选择一个 base APK")
            require(!isManagedPackage(base.second.packageName) && base.second.packageName != context.packageName) { "不能通过游戏导入替换平台服务" }
            val names = HashSet<String>()
            for ((_, metadata) in apks) {
                require(metadata.packageName == base.second.packageName && metadata.versionCode == base.second.versionCode) { "所选 APK 的包名或版本不一致" }
                require(names.add(metadata.split)) { "所选 APK 中有重复 split" }
            }
            install(PackageInstallRequest(user, base.first.absolutePath, InstallOption.installByStorage())
                .setSplitCodePaths(apks.filter { it.second.split.isNotEmpty() }.map { it.first.absolutePath })
                .setInstallSource(context.packageName, null, context.packageName).setInstallationOrigin("local-file"))
        } finally { directory.deleteRecursively() }
    }
    private fun install(request: PackageInstallRequest) {
        require(request.userId >= 0 && users.exists(request.userId)) { "目标虚拟空间不存在" }
        val result = checkNotNull(pm.installPackage(request)) { "安装服务返回了空响应" }
        check(result.success) { "导入失败：${result.msg}" }
        check(pm.getPackageInstallation(result.packageName, request.userId) != null) { "导入请求完成，但未找到安装记录" }
    }
    fun launchGame(user: Int, packageName: String) {
        game(user, packageName)
        val intent = SandBoxCore.getBPackageManager().getLaunchIntentForPackage(packageName, user)
            ?: throw IllegalStateException("游戏没有可启动的 Activity")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        am.startActivity(intent, user)
    }
    fun stopGame(user: Int, packageName: String) {
        game(user, packageName); pm.stopPackage(packageName, user)
        check(!running(user, packageName)) { "停止请求后游戏进程仍存在" }
    }
    fun uninstallGame(user: Int, packageName: String) {
        game(user, packageName); pm.uninstallPackageAsUser(packageName, user)
        check(pm.getPackageInstallation(packageName, user) == null) { "卸载后安装记录仍存在" }
    }
    fun setOfficialTranslation(user: Int, packageName: String, enabled: Boolean) {
        game(user, packageName)
        pm.setOfficialHookEnabled(packageName, user, enabled)
        check(game(user, packageName).officialHookEnabled == enabled) { "游戏翻译开关未保存" }
    }
    fun setModulesEnabled(enabled: Boolean) {
        ensureVirtualMode()
        modules.setXPEnable(enabled); check(modules.isXPEnable == enabled) { "模块总开关未保存" }
    }
    fun setModuleEnabled(packageName: String, enabled: Boolean) {
        ensureVirtualMode()
        modules.setModuleEnable(packageName, enabled)
        check(modules.isModuleEnable(packageName) == enabled) { "模块开关未保存" }
    }
    fun setModuleScope(packageName: String, keys: List<String>) {
        virtualCatalog.setModuleScope(packageName, keys)
        check(modules.getModuleScope(packageName).toSet() == keys.toSet()) { "模块作用域未保存" }
    }
    private val isVirtual get() = runtimeMode() == GtpRuntimeMode.VIRTUAL_CONTAINER

    fun selectTranslationPacks(user: Int, pkg: String, keys: List<String>) = virtualCatalog.selectTranslationPacks(user, pkg, keys)
    fun exportConfiguration(): String = if (isVirtual) virtualCatalog.exportConfiguration() else packs.exportConfiguration()
    fun installArtifact(key: String) = if (isVirtual) virtualCatalog.install(key) else packs.install(key)
    fun removeArtifact(key: String) = if (isVirtual) virtualCatalog.removeArtifact(key) else packs.removeArtifact(key)

    fun previewArtifactImport(uri: Uri): GtpArtifact {
        pendingArtifactImport = null
        val candidate = ArtifactImport(readUri(uri, 256 * 1024 * 1024), displayName(uri), uri.toString())
        val row = if (isVirtual) virtualCatalog.previewArtifact(candidate.bytes, candidate.displayName, candidate.origin)
            else packs.previewArtifact(candidate.bytes, candidate.displayName, candidate.origin)
        val preview = artifact(row)
        pendingArtifactImport = candidate
        return preview
    }
    fun confirmArtifactImport() {
        val candidate = checkNotNull(pendingArtifactImport) { "没有待确认的本地制品" }
        if (isVirtual) virtualCatalog.importArtifact(candidate.bytes, candidate.displayName, candidate.origin)
        else packs.importArtifact(candidate.bytes, candidate.displayName, candidate.origin)
        pendingArtifactImport = null
    }
    fun dismissArtifactImport() { pendingArtifactImport = null }
    fun displayName(uri: Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: uri.lastPathSegment ?: "本地制品"
    fun readUri(uri: Uri, limit: Int): ByteArray = checkNotNull(context.contentResolver.openInputStream(uri)) { "无法打开文件" }.use { readBounded(it, limit) }
    fun writeUri(uri: Uri, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        require(bytes.size <= CommunityProtocol.MAX_JSON_BYTES) { "导出内容超过 4 MiB" }
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "无法写入文件" }.use { it.write(bytes) }
    }
    private data class Manifest(val packageName: String, val versionCode: Long, val split: String)
    private fun manifest(file: File): Manifest {
        val assets = ApkAssets.loadFromPath(file.absolutePath)
        try {
            assets.openXml("AndroidManifest.xml").use { parser ->
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == XmlPullParser.START_TAG && parser.name == "manifest") {
                        val namespace = "http://schemas.android.com/apk/res/android"
                        val low = parser.getAttributeIntValue(namespace, "versionCode", 0).toLong() and 0xffffffffL
                        val high = parser.getAttributeIntValue(namespace, "versionCodeMajor", 0).toLong()
                        val packageName = checkNotNull(parser.getAttributeValue(null, "package")) { "APK 清单缺少包名" }
                        CommunityProtocol.validatePackage(packageName)
                        return Manifest(packageName, (high shl 32) or low, parser.getAttributeValue(null, "split").orEmpty())
                    }
                }
            }
            throw IllegalArgumentException("APK 没有 manifest 根元素")
        } finally { assets.close() }
    }

    companion object {
        /** Independent cold path: validate explicit scope before resolving even the private directory. */
        fun queryInstallation(privateDataDir: Supplier<File>, userText: String?, packageName: String?): JSONObject {
            var user = -1
            try {
                require(userText != null && userText.matches(Regex("0|[1-9][0-9]{0,4}"))) { "explicit user required" }
                user = userText.toInt()
                InstallationQueryStore.validateScope(user, packageName)
            } catch (invalid: IllegalArgumentException) {
                return InstallationQueryStore.result("rejected", "invalid_scope", user, packageName, null)
            }
            return try {
                InstallationQueryStore.query(privateDataDir.get(), user, packageName)
            } catch (unreadable: SecurityException) {
                InstallationQueryStore.result("unknown", "isolated_record_unreadable", user, packageName, null)
            }
        }

        fun isManagedPackage(packageName: String): Boolean = packageName in setOf("com.google.android.gms", "com.android.vending", "com.google.android.gsf")
        fun readBounded(input: InputStream, limit: Int): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() <= limit - count) { "文件超过允许大小：$limit bytes" }
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
internal fun JSONArray.strings(): List<String> = List(length()) { index ->
    val value = get(index)
    if (value is JSONObject) value.optString("name", value.optString("id", value.toString())) else value.toString()
}
