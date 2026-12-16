// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.content.Context
import android.net.Uri
import android.os.Build
import com.rosan.installer.BuildConfig
import com.rosan.installer.domain.settings.model.preferences.PredictiveBackAnimation
import com.rosan.installer.domain.settings.model.preferences.PredictiveBackExitDirection
import com.rosan.installer.domain.settings.model.preferences.theme.PaletteStyle
import com.rosan.installer.domain.settings.model.preferences.theme.ThemeColorSpec
import com.rosan.installer.domain.settings.model.preferences.theme.ThemeMode
import com.rosan.installer.domain.settings.repository.AppSettingsRepository
import com.rosan.installer.domain.settings.repository.BooleanSetting
import com.rosan.installer.domain.settings.repository.IntSetting
import com.rosan.installer.domain.settings.repository.StringSetting
import io.github.community.gtp.community.CommunityProtocol
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

internal class GtpHostConfiguration(
    private val context: Context,
    private val repository: GtpHostRepository,
    private val settings: AppSettingsRepository,
) {
    private val legacy = context.getSharedPreferences("gtp_host_ui_v1", Context.MODE_PRIVATE)

    suspend fun migrateDisplayPreferences() {
        if (legacy.getBoolean("installerxDisplayMigrated", false)) return
        if (legacy.contains("style")) settings.putBoolean(BooleanSetting.UiUseMiuix, legacy.getString("style", "MD3") == "MIUIX")
        if (legacy.contains("appearance")) {
            val mode = legacy.getString("appearance", "SYSTEM") ?: "SYSTEM"
            require(ThemeMode.entries.any { it.name == mode }) { "既有外观模式无效：$mode" }
            settings.putString(StringSetting.ThemeMode, mode)
        }
        if (legacy.contains("dynamicColors")) settings.putBoolean(BooleanSetting.ThemeUseDynamicColor, legacy.getBoolean("dynamicColors", true))
        check(legacy.edit().putBoolean("installerxDisplayMigrated", true).commit()) { "无法保存显示偏好迁移状态" }
    }

    private suspend fun appearance(): JSONObject {
        val current = settings.preferencesFlow.first()
        return JSONObject().put("style", if (current.showMiuixUI) "MIUIX" else "MD3")
            .put("appearance", current.themeMode.name).put("dynamicColors", current.useDynamicColor)
            .put("miuixMonet", current.useMiuixMonet).put("floatingBottomBar", current.useAppleFloatingBar)
            .put("blur", current.useBlur).put("paletteStyle", current.paletteStyle.name)
            .put("colorSpec", current.colorSpec.name).put("seedColor", current.seedColorInt)
            .put("predictiveBackAnimation", current.predictiveBackAnimation.value)
            .put("predictiveBackExitDirection", current.predictiveBackExitDirection.value)
    }

    suspend fun export(uri: Uri) {
        val output = JSONObject().put("schema", "gtp.host-config/v2").put("schemaVersion", 2)
            .put("theme", appearance()).put("community", JSONObject(repository.exportConfiguration()))
        repository.writeUri(uri, output.toString(2))
    }

    private fun parse(content: String): JSONObject {
        val root = CommunityProtocol.json(content.toByteArray(Charsets.UTF_8))
        val schema = root.optString("schema")
        if (schema == "gtp.community-configuration/v2" || schema == "gtp.community-configuration/v1") {
            return JSONObject().put("schema", "gtp.host-config/v2").put("schemaVersion", 2)
                .put("theme", JSONObject()).put("community", CommunityProtocol.configuration(root.toString()))
        }
        val expectedVersion = when (schema) {
            "gtp.host-config/v2" -> 2
            "gtp.host-config/v1" -> 1
            else -> throw IllegalArgumentException("不支持的宿主配置协议，要求 v2 或可迁移的 v1 配置")
        }
        require(root.getInt("schemaVersion") == expectedVersion) { "宿主配置 schemaVersion 与协议不一致" }
        val incoming = root.optJSONObject("theme")
            ?: throw IllegalArgumentException("宿主配置缺少显示偏好对象")
        val clean = JSONObject()
        fun enumValue(field: String, values: List<String>) {
            if (!incoming.has(field)) return
            val value = incoming.getString(field)
            require(value in values) { "不支持的显示偏好 $field=$value" }
            clean.put(field, value)
        }
        enumValue("style", listOf("MD3", "MIUIX"))
        enumValue("appearance", ThemeMode.entries.map { it.name })
        enumValue("paletteStyle", PaletteStyle.entries.map { it.name })
        enumValue("colorSpec", ThemeColorSpec.entries.map { it.name })
        enumValue("predictiveBackAnimation", PredictiveBackAnimation.entries.map { it.value })
        enumValue("predictiveBackExitDirection", PredictiveBackExitDirection.entries.map { it.value })
        for (field in listOf("dynamicColors", "miuixMonet", "floatingBottomBar", "blur")) {
            if (incoming.has(field)) {
                require(incoming.get(field) is Boolean) { "显示偏好 $field 必须是布尔值" }
                clean.put(field, incoming.getBoolean(field))
            }
        }
        if (incoming.has("seedColor")) {
            val value = incoming.get("seedColor")
            require(value is Number && value.toLong() in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() && value.toDouble() == value.toLong().toDouble()) { "种子颜色必须是 32 位整数" }
            clean.put("seedColor", value.toInt())
        }
        return JSONObject().put("schema", "gtp.host-config/v2").put("schemaVersion", 2)
            .put("theme", clean).put("community", CommunityProtocol.configuration(root.getJSONObject("community").toString()))
    }

    fun preview(uri: Uri): GtpRestorePreview {
        val bytes = repository.readUri(uri, CommunityProtocol.MAX_JSON_BYTES)
        val original = CommunityProtocol.json(bytes)
        val root = parse(original.toString())
        val details = repository.packs.previewConfiguration(root.getJSONObject("community").toString())
        val summary = "v2 配置：来源 ${details.getInt("sourceCount")} 项；固定 pin ${details.getInt("pinCount")} 项；有序翻译包选择 ${details.getInt("assignmentCount")} 项\n" +
            "缺失制品 ${details.getJSONArray("missingPins").length()} 项；需要补填地址 ${details.getJSONArray("requiresUrl").length()} 项\n" +
            "显示偏好：${root.getJSONObject("theme")}\n模块作用域仅恢复为 pending；不会启用模块或下载制品。"
        val conflicts = details.getJSONArray("conflicts").strings().toMutableList()
        if (original.optString("schema") in listOf("gtp.host-config/v1", "gtp.community-configuration/v1") ||
            original.optJSONObject("community")?.optString("schema") == "gtp.community-configuration/v1") {
            conflicts += "v1 配置已迁移为 v2；旧游戏配置与独立规则选择不再生效，请手动安装并选择翻译包。游戏与存档不受影响。"
        }
        return GtpRestorePreview(root.toString(2), summary, conflicts)
    }

    suspend fun restore(content: String) {
        val root = parse(content)
        val incoming = root.getJSONObject("theme")
        val previous = appearance()
        // The catalog validates before committing; rejected imports do not change appearance.
        // If the catalog commit fails after display writes, restore the former display values.
        try {
            applyAppearance(incoming)
            repository.packs.importConfiguration(root.getJSONObject("community").toString())
        } catch (failure: Exception) {
            try { applyAppearance(previous) } catch (rollback: Exception) { failure.addSuppressed(rollback) }
            throw failure
        }
    }

    private suspend fun applyAppearance(values: JSONObject) {
        val booleanKeys = mapOf("dynamicColors" to BooleanSetting.ThemeUseDynamicColor,
            "miuixMonet" to BooleanSetting.UiUseMiuixMonet, "floatingBottomBar" to BooleanSetting.UiUseAppleFloatingBar,
            "blur" to BooleanSetting.UiUseBlur)
        for ((field, setting) in booleanKeys) if (values.has(field)) settings.putBoolean(setting, values.getBoolean(field))
        val stringKeys = mapOf("appearance" to StringSetting.ThemeMode, "paletteStyle" to StringSetting.ThemePaletteStyle,
            "colorSpec" to StringSetting.ThemeColorSpec, "predictiveBackAnimation" to StringSetting.PredictiveBackAnimation,
            "predictiveBackExitDirection" to StringSetting.PredictiveBackExitDirection)
        for ((field, setting) in stringKeys) if (values.has(field)) settings.putString(setting, values.getString(field))
        if (values.has("seedColor")) settings.putInt(IntSetting.ThemeSeedColor, values.getInt("seedColor"))
        if (values.has("style")) settings.putBoolean(BooleanSetting.UiUseMiuix, values.getString("style") == "MIUIX")
    }

    fun exportDiagnostics(uri: Uri, snapshot: GtpHostState) {
        val data = JSONObject().put("schema", "gtp.host-diagnostics/v1").put("schemaVersion", 1)
            .put("applicationId", context.packageName).put("versionName", BuildConfig.VERSION_NAME).put("versionCode", BuildConfig.VERSION_CODE)
            .put("androidApi", Build.VERSION.SDK_INT).put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("runtimeMode", snapshot.runtimeMode.name)
            .put("xposedActive", snapshot.xposedActive)
            .put("xposedFrameworkVersion", snapshot.xposedFrameworkVersion)
            .put("selectedUser", snapshot.userId).put("virtualUsers", JSONArray(snapshot.users))
            .put("modulesEnabled", snapshot.modulesEnabled)
            .put("directGames", JSONArray(snapshot.directGames.map { game -> JSONObject()
                .put("packageName", game.packageName).put("versionName", game.versionName).put("versionCode", game.versionCode)
                .put("enabled", game.enabled).put("packKeys", JSONArray(game.packKeys))
                .put("matchingTranslationPack", game.supported).put("signatureSha256", JSONArray(game.signatures))
                .put("splitCount", game.splitPaths.size) }))
            .put("games", JSONArray(snapshot.games.map { game -> JSONObject().put("userId", game.userId)
                .put("packageName", game.packageName).put("versionName", game.versionName).put("versionCode", game.versionCode)
                .put("running", game.running).put("officialTranslation", game.officialTranslation)
                .put("packKeys", JSONArray(game.packKeys)).put("matchingTranslationPack", game.supported)
                .put("signatureSha256", JSONArray(game.signatures)).put("splitCount", game.splitPaths.size).put("virtualUid", game.virtualUid) }))
            .put("sources", JSONArray(snapshot.sources.map { source -> JSONObject().put("id", source.id)
                .put("enabled", source.enabled).put("requiresUrl", source.requiresUrl)
                .put("cachedEntries", source.entryCount).put("lastSuccess", source.lastSuccess).put("hasRefreshError", source.lastError.isNotEmpty()) }))
            .put("pins", JSONArray((snapshot.installed + snapshot.missing).map { artifact -> JSONObject()
                .put("key", artifact.key).put("sourceId", artifact.sourceId).put("type", artifact.type)
                .put("version", artifact.version).put("sha256", artifact.sha256).put("missing", artifact.missing)
                .put("moduleEnabled", artifact.moduleEnabled).put("scope", JSONArray(artifact.scope)) }))
            .put("limitations", JSONArray(listOf("模块作用域是加载路由，不是同 UID 安全隔离。",
                "安装和翻译开关不证明实际翻译、账号授权、LICENSED、Play ownership 或 Integrity。",
                "当前仅支持 Android 16/API 36、arm64-v8a；D3 业务结果及第二款真实游戏未闭合。")))
        repository.writeUri(uri, data.toString(2))
    }
}
