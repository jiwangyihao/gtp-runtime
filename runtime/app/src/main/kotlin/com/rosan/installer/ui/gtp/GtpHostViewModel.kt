// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rosan.installer.domain.settings.repository.AppSettingsRepository
import io.github.community.gtp.runtime.PackDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.function.Supplier

class GtpHostViewModel(context: Context, settings: AppSettingsRepository) : ViewModel() {
    private val repository = GtpHostRepository(context.applicationContext)
    private val configuration = GtpHostConfiguration(context.applicationContext, repository, settings)
    private val mutableState = MutableStateFlow(GtpHostState())
    val state: StateFlow<GtpHostState> = mutableState.asStateFlow()
    private val mutex = Mutex()
    private var bootstrapChecked = false
    private val mutableOnline = MutableStateFlow(repository.onlinePreferences())
    val online: StateFlow<GtpOnlineState> = mutableOnline.asStateFlow()
    private var activeDownload: PackDownload? = null
    private var requestedSource: String? = null

    init { refresh() }

    private fun command(message: String? = null, requireConsent: Boolean = true, action: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                mutableState.update { it.copy(busy = true, error = null, message = null) }
                try {
                    withContext(Dispatchers.IO) {
                        if (requireConsent) repository.requireConsent()
                        action()
                        refreshSnapshot()
                    }
                    mutableState.update { it.copy(message = message) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // A rejected command does not erase the last usable snapshot. Source errors may
                    // have persisted new error metadata, so refresh while retaining the command failure.
                    try { withContext(Dispatchers.IO) { refreshSnapshot() } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (refreshFailure: Exception) { failure.addSuppressed(refreshFailure) }
                    mutableState.update { it.copy(loading = false, error = errorText(failure)) }
                } finally {
                    mutableState.update { it.copy(busy = false, deviceAppsLoading = false) }
                }
            }
        }
    }

    private fun refreshSnapshot() {
        if (!repository.consentAccepted()) {
            mutableState.update { it.copy(loading = false, consentAccepted = false, runtimeMode = repository.runtimeMode()) }
            return
        }
        val snapshot = repository.snapshot()
        mutableState.update { previous ->
            snapshot.copy(busy = previous.busy, deviceApps = previous.deviceApps,
                deviceAppsLoaded = previous.deviceAppsLoaded, deviceAppsLoading = previous.deviceAppsLoading,
                restorePreview = previous.restorePreview, artifactImportPreview = previous.artifactImportPreview,
                error = previous.error, message = previous.message)
        }
    }

    private fun bootstrapVirtualModeIfNeeded() {
        if (repository.consentAccepted() && repository.runtimeMode() == GtpRuntimeMode.VIRTUAL_CONTAINER && !bootstrapChecked) {
            repository.bootstrap()
            bootstrapChecked = true
        }
    }
    fun refresh() = command(requireConsent = false) {
        configuration.migrateDisplayPreferences()
        bootstrapVirtualModeIfNeeded()
    }
    fun clearNotice() { mutableState.update { it.copy(error = null, message = null) } }
    fun acceptConsent() = command(requireConsent = false) {
        repository.acceptConsent()
        bootstrapVirtualModeIfNeeded()
    }
    fun selectUser(userId: Int) = command { repository.selectUser(userId) }
    fun setRuntimeMode(mode: GtpRuntimeMode) = command {
        repository.setRuntimeMode(mode)
        bootstrapVirtualModeIfNeeded()
    }
    fun syncXposedConfig() = command("已同步 Xposed 配置与翻译包读取授权") { repository.syncXposedConfig() }
    fun registerDirectGame(packageName: String) = command { repository.registerDirectGame(packageName) }
    fun setDirectEnabled(packageName: String, enabled: Boolean) = command("直连模式翻译开关已保存并同步，重启目标游戏后生效") {
        repository.setDirectEnabled(packageName, enabled)
    }
    fun selectDirectTranslationPacks(packageName: String, keys: List<String>) {
        val ordered = keys.toList()
        command("直连模式翻译包已保存并同步，重启目标游戏后生效") {
            repository.selectDirectTranslationPacks(packageName, ordered)
        }
    }
    fun launchDirectGame(packageName: String) = command("已同步 Xposed 配置并启动原版游戏") {
        repository.launchDirectGame(packageName)
    }
    fun createUser() = command("已创建独立虚拟空间") { repository.createUser() }
    fun loadDeviceApps() = command {
        mutableState.update { it.copy(deviceAppsLoading = true, deviceAppsLoaded = false) }
        val apps = repository.deviceApps()
        mutableState.update { it.copy(deviceApps = apps, deviceAppsLoaded = true, deviceAppsLoading = false) }
    }
    fun importDeviceApp(packageName: String, userId: Int) = command("已导入到空间 $userId，保留 base/split 与安装来源") {
        repository.importDeviceApp(packageName, userId)
    }
    fun importGameFiles(uris: List<Uri>, userId: Int) {
        val selected = uris.toList()
        command("APK 已导入到空间 $userId") { repository.importGameFiles(selected, userId) }
    }
    fun launchGame(userId: Int, packageName: String) = command("启动请求已提交；运行画面、翻译和账号结果分别验证") {
        repository.launchGame(userId, packageName)
    }
    fun stopGame(userId: Int, packageName: String) = command("游戏已停止，安装与存档保留") { repository.stopGame(userId, packageName) }
    fun uninstallGame(userId: Int, packageName: String) = command("已从空间 $userId 卸载，不影响其他空间或平台服务") {
        repository.uninstallGame(userId, packageName)
    }
    fun setOfficialTranslation(userId: Int, packageName: String, enabled: Boolean) = command("翻译开关已保存，下次启动生效") {
        repository.setOfficialTranslation(userId, packageName, enabled)
    }
    fun selectTranslationPacks(userId: Int, packageName: String, keys: List<String>) {
        val ordered = keys.toList()
        command("翻译包选择与顺序已保存，下次启动生效") { repository.selectTranslationPacks(userId, packageName, ordered) }
    }
    fun setModulesEnabled(enabled: Boolean) = command("模块总开关已保存，下次游戏启动生效") { repository.setModulesEnabled(enabled) }
    fun setModuleEnabled(packageName: String, enabled: Boolean) = command("模块开关已保存，下次游戏启动生效") {
        repository.setModuleEnabled(packageName, enabled)
    }
    fun setModuleScope(packageName: String, keys: List<String>) {
        val selected = keys.toList()
        command("模块作用域已确认，下次游戏启动生效") { repository.setModuleScope(packageName, selected) }
    }
    fun ensureOnlinePacks() {
        val source = gtpOnlineSource(state.value, online.value) ?: return
        if (requestedSource != source.id && state.value.consentAccepted) refreshOnlinePacks()
    }

    fun refreshOnlinePacks() {
        val source = gtpOnlineSource(state.value, online.value) ?: return
        onlineCommand {
            requestedSource = source.id
            withContext(Dispatchers.IO) { repository.packs.refreshSource(source.id, online.value.mirrorPrefix) }
            "译包列表已刷新"
        }
    }

    fun configureOnlineSource(sourceId: String, customUrl: String, mirrorPrefix: String) = onlineCommand {
        val chosen = withContext(Dispatchers.IO) { repository.chooseOnlineSource(sourceId, customUrl, mirrorPrefix) }
        requestedSource = chosen.sourceId
        mutableOnline.value = chosen.copy(refreshing = true)
        withContext(Dispatchers.IO) { repository.packs.refreshSource(chosen.sourceId, chosen.mirrorPrefix) }
        "译包列表已刷新"
    }

    fun downloadTranslation(key: String) {
        val selected = gtpOnlineSource(state.value, online.value) ?: return
        val row = state.value.available.firstOrNull {
            it.key == key && it.sourceId == selected.id && it.type == "translation-pack"
        } ?: return
        val installed = gtpOnlineStatus(row, state.value.installed) == GtpOnlineStatus.INSTALLED
        onlineCommand(GtpTransfer(key, total = row.byteLength)) {
            var lastUpdate = 0L
            val transfer = PackDownload { received, total ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (received < 0 || received == total || now - lastUpdate >= 100) {
                    lastUpdate = now
                    mutableOnline.update { current ->
                        val progress = current.progress ?: return@update current
                        current.copy(progress = if (received < 0) progress.copy(verifying = true)
                            else progress.copy(received = received, total = total.takeIf { it > 0 } ?: row.byteLength))
                    }
                }
            }
            activeDownload = transfer
            withContext(Dispatchers.IO) { repository.packs.importArtifact(key, online.value.mirrorPrefix, transfer) }
            if (installed) "已重新下载，SHA-256 校验通过，保留原选用状态"
            else "已安装 ${row.version}，请在游戏详情中选用并重启游戏"
        }
    }

    fun cancelTranslationDownload() {
        if (activeDownload?.cancel() == true) mutableOnline.update { it.copy(progress = it.progress?.copy(cancelling = true)) }
    }

    override fun onCleared() {
        activeDownload?.cancel()
        super.onCleared()
    }

    // Keep network waits outside the local command lock. The store rechecks the cached pin at commit.
    private fun onlineCommand(progress: GtpTransfer? = null, action: suspend () -> String) {
        val current = online.value
        if (current.refreshing || current.progress != null || !state.value.consentAccepted) return
        mutableOnline.value = current.copy(refreshing = progress == null, progress = progress, notice = "", error = "")
        viewModelScope.launch {
            try {
                repository.requireConsent()
                val message = action()
                mutex.withLock { withContext(Dispatchers.IO) { refreshSnapshot() } }
                mutableOnline.update { it.copy(notice = message) }
            } catch (cancelled: CancellationException) {
                mutableOnline.update { it.copy(notice = "已取消下载，原有译包保持不变") }
                throw cancelled
            } catch (failure: Exception) {
                val reason = when {
                    progress == null && failure is IllegalStateException && failure.cause != null ->
                        "刷新失败（${failure.cause?.javaClass?.simpleName}），已保留上次列表。请检查网络或切换来源。"
                    failure is java.net.URISyntaxException -> "请输入有效的 HTTPS 地址"
                    failure is java.net.SocketTimeoutException -> "连接超时，请检查网络或设置可信镜像"
                    failure is java.net.UnknownHostException -> "无法连接下载来源，请检查网络或设置可信镜像"
                    failure is javax.net.ssl.SSLException -> "无法建立安全连接，请检查系统时间和下载来源"
                    failure is java.io.IOException -> "网络或文件读写失败，请检查连接与可用空间后重试"
                    failure is IllegalArgumentException || failure is IllegalStateException ->
                        failure.message.orEmpty().replace(Regex("https?://\\S+"), "[来源地址]").take(160)
                    else -> "来源或译包格式不正确，请检查来源后重试"
                }
                mutableOnline.update { it.copy(error = reason.ifBlank { "操作失败，请重试" }) }
                if (progress == null) {
                    try { mutex.withLock { withContext(Dispatchers.IO) { refreshSnapshot() } } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (refreshFailure: Exception) { failure.addSuppressed(refreshFailure) }
                }
            } finally {
                activeDownload = null
                mutableOnline.update { it.copy(refreshing = false, progress = null) }
            }
        }
    }

    fun addSource(url: String) = command("已添加来源；手动刷新后浏览制品") { repository.packs.addSource(url) }
    fun supplySourceUrl(id: String, url: String) = command("地址已补填，来源仍停用；启用和刷新须手动操作") {
        repository.packs.supplySourceUrl(id, url)
    }
    fun refreshSource(id: String) = command("来源缓存已刷新，已安装 pin 不变") { repository.packs.refreshSource(id) }
    fun setSourceEnabled(id: String, enabled: Boolean) = command { repository.packs.setSourceEnabled(id, enabled) }
    fun removeSource(id: String) = command("来源已移除，已安装制品保留") { repository.packs.removeSource(id) }
    fun previewArtifactImport(uri: Uri) = command {
        mutableState.update { it.copy(artifactImportPreview = null) }
        val preview = repository.previewArtifactImport(uri)
        mutableState.update { it.copy(artifactImportPreview = preview) }
    }
    fun confirmArtifactImport() = command("制品已导入；翻译包需在游戏页选择，可执行模块不会自动启用") {
        repository.confirmArtifactImport()
        mutableState.update { it.copy(artifactImportPreview = null) }
    }
    fun dismissArtifactImport() {
        repository.dismissArtifactImport()
        mutableState.update { it.copy(artifactImportPreview = null) }
    }
    fun installArtifact(key: String) = command("已安装固定版本与摘要；翻译包需在游戏页选择，模块默认禁用") { repository.installArtifact(key) }
    fun removeArtifact(key: String) = command("制品已移除") { repository.removeArtifact(key) }
    fun exportConfiguration(uri: Uri) = command("v2 配置已导出；不含账号、签名材料、APK、翻译包文件或游戏存档") { configuration.export(uri) }
    fun previewConfiguration(uri: Uri) = command {
        val preview = configuration.preview(uri)
        mutableState.update { it.copy(restorePreview = preview) }
    }
    fun confirmRestore() = command("配置已恢复；模块仍需重新确认作用域并显式启用") {
        val preview = checkNotNull(state.value.restorePreview) { "没有待确认的恢复预览" }
        configuration.restore(preview.content)
        mutableState.update { it.copy(restorePreview = null) }
    }
    fun dismissRestore() { mutableState.update { it.copy(restorePreview = null) } }
    fun exportDiagnostics(uri: Uri) = command("诊断已导出，不含来源凭据或账号数据") { configuration.exportDiagnostics(uri, repository.snapshot()) }

    private fun errorText(failure: Exception): String = buildString {
        append(failure.javaClass.simpleName).append("：").append(failure.message ?: "操作失败")
        val cause = failure.cause
        if (cause != null && cause.message != failure.message) append("\n").append(cause.javaClass.simpleName).append("：").append(cause.message.orEmpty())
    }.replace(Regex("https?://[^\\s]+"), "[来源地址已隐藏]")

    /** Cold-only model: no normal host constructor, preferences, init refresh, commands or scopes. */
    class InstallationQuery internal constructor(private val privateDataDir: Supplier<File>) : ViewModel() {
        private val mutableResult = MutableStateFlow<String?>(null)
        val result: StateFlow<String?> = mutableResult.asStateFlow()

        fun queryInstallation(userText: String?, packageName: String?): String {
            val observed = GtpHostRepository.queryInstallation(privateDataDir, userText, packageName).toString()
            mutableResult.value = observed
            return observed
        }
    }

    companion object {
        const val INSTALLATION_QUERY_PROCESS_SUFFIX = ":installation_query"

        @JvmStatic
        fun forInstallationQuery(context: Context): InstallationQuery =
            InstallationQuery(Supplier { File(context.applicationInfo.dataDir) })
    }
}
