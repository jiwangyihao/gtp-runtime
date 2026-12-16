// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.graphics.Bitmap
import androidx.compose.runtime.staticCompositionLocalOf

enum class GtpRuntimeMode {
    DIRECT_XPOSED,
    VIRTUAL_CONTAINER,
}

/** UI snapshots only; the virtual package manager remains the installation authority. */
data class GtpGame(
    val userId: Int,
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Int,
    val icon: Bitmap? = null,
    val running: Boolean = false,
    val supported: Boolean = false,
    val officialTranslation: Boolean = true,
    val basePath: String = "",
    val splitPaths: List<String> = emptyList(),
    val splitNames: List<String> = emptyList(),
    val signatures: List<String> = emptyList(),
    val virtualUid: Int = 0,
    val dataDir: String = "",
    val installer: String = "",
    val origin: String = "",
    val packKeys: List<String> = emptyList(),
) {
    val scopeKey: String get() = "$userId:$packageName"
}

data class GtpDirectGame(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Int,
    val icon: Bitmap? = null,
    val enabled: Boolean = false,
    val supported: Boolean = false,
    val basePath: String = "",
    val splitPaths: List<String> = emptyList(),
    val signatures: List<String> = emptyList(),
    val packKeys: List<String> = emptyList(),
    val hasMatchingInstalledPack: Boolean = false,
)

data class GtpDeviceApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val splitCount: Int,
    val icon: Bitmap? = null,
)

data class GtpSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val entryCount: Int = 0,
    val lastSuccess: Long = 0,
    val lastError: String = "",
    val requiresUrl: Boolean = false,
)

data class GtpWebOrigin(val origin: String, val pathPrefix: String)

data class GtpRecommendedModule(val packageName: String, val provides: List<String>)

data class GtpEngineHooksSummary(
    val tableHooks: List<String> = emptyList(),
    val imageOwners: List<String> = emptyList(),
    val textComposers: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = tableHooks.isEmpty() && imageOwners.isEmpty() && textComposers.isEmpty()
}

data class GtpArtifact(
    val key: String,
    val id: String,
    val type: String,
    val name: String,
    val version: String,
    val sourceId: String,
    val sourceName: String,
    val sha256: String,
    val authors: List<String> = emptyList(),
    val license: String = "未声明",
    val description: String = "",
    val homepage: String = "",
    val targets: List<String> = emptyList(),
    val targetConstraints: String = "",
    val engine: String = "",
    val webOrigins: List<GtpWebOrigin> = emptyList(),
    val recommendedModules: List<GtpRecommendedModule> = emptyList(),
    val engineHooks: GtpEngineHooksSummary = GtpEngineHooksSummary(),
    val ruleCount: Int = 0,
    val installed: Boolean = false,
    val missing: Boolean = false,
    val updateAvailable: Boolean = false,
    val validationError: String = "",
    val modulePackage: String = "",
    val moduleEnabled: Boolean = false,
    val scope: List<String> = emptyList(),
    val pendingScope: List<String>? = null,
    val targetVersion: String = "",
    val byteLength: Long = 0,
)

data class GtpRestorePreview(
    val content: String,
    val summary: String,
    val conflicts: List<String>,
)

data class GtpHostState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val consentAccepted: Boolean = false,
    val runtimeMode: GtpRuntimeMode = GtpRuntimeMode.VIRTUAL_CONTAINER,
    val xposedActive: Boolean = false,
    val xposedFrameworkVersion: Int = 0,
    val userId: Int = 0,
    val users: List<Int> = emptyList(),
    val games: List<GtpGame> = emptyList(),
    val directGames: List<GtpDirectGame> = emptyList(),
    val deviceApps: List<GtpDeviceApp> = emptyList(),
    val deviceAppsLoaded: Boolean = false,
    val deviceAppsLoading: Boolean = false,
    val sources: List<GtpSource> = emptyList(),
    val installed: List<GtpArtifact> = emptyList(),
    val available: List<GtpArtifact> = emptyList(),
    val missing: List<GtpArtifact> = emptyList(),
    val modulesEnabled: Boolean = false,
    val microgStatus: String = "尚未读取",
    val error: String? = null,
    val message: String? = null,
    val restorePreview: GtpRestorePreview? = null,
    val artifactImportPreview: GtpArtifact? = null,
) {
    val currentGames: List<GtpGame> get() = games.filter { it.userId == userId }
    fun game(userId: Int, packageName: String): GtpGame? =
        games.firstOrNull { it.userId == userId && it.packageName == packageName }
    fun directGame(packageName: String): GtpDirectGame? =
        directGames.firstOrNull { it.packageName == packageName }
    fun artifact(key: String): GtpArtifact? =
        installed.firstOrNull { it.key == key } ?: available.firstOrNull { it.key == key }
        ?: missing.firstOrNull { it.key == key }
}

val LocalGtpHostViewModel = staticCompositionLocalOf<GtpHostViewModel> {
    error("GTP host state is not provided")
}
