// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rosan.installer.BuildConfig
import com.rosan.installer.ui.navigation.LocalNavigator
import com.rosan.installer.ui.navigation.Route
import com.rosan.installer.ui.page.main.widget.setting.BaseWidget
import com.rosan.installer.ui.page.main.widget.setting.SegmentedColumn
import com.rosan.installer.ui.theme.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun GtpSettingsPage(useMiuix: Boolean, useBlur: Boolean, title: String, outerPadding: PaddingValues) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportConfiguration) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::previewConfiguration) }
    val diagnostics = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportDiagnostics) }
    if (useMiuix) MiuixGtpSettingsPage(state, useBlur, title, outerPadding,
        { export.launch("gtp-host-config-v2.json") }, { restore.launch(arrayOf("application/json", "text/json", "*/*")) }, { diagnostics.launch("gtp-diagnostics.json") })
    else MaterialGtpSettingsPage(state, useBlur, title, outerPadding,
        { export.launch("gtp-host-config-v2.json") }, { restore.launch(arrayOf("application/json", "text/json", "*/*")) }, { diagnostics.launch("gtp-diagnostics.json") })
}

private const val backupDescription = "v2：显示偏好、来源与固定 pin、虚拟空间与直连模式有序翻译包选择和待确认模块作用域；不含秘密、APK、翻译包文件、账号或存档。"
private const val supportDescription = "支持双模式（Root / LSPosed 直连模式与免 Root 虚拟环境模式），面向 Android 16/API 36、arm64-v8a。安装、启动与翻译各自验收；不伪造 LICENSED、账号授权或 Integrity。"
private const val projectUrl = "https://github.com/jiwangyihao/gtp-runtime"

private fun gtpModeStatusDescription(state: GtpHostState): String {
    val modeLabel = if (state.runtimeMode == GtpRuntimeMode.DIRECT_XPOSED) "Root / Xposed 直连模式" else "免 Root 虚拟环境模式"
    val xposedLabel = if (state.xposedActive) "LSPosed / Xposed 已激活 (API ${state.xposedFrameworkVersion})" else "LSPosed / Xposed 未激活"
    return "当前工作模式：$modeLabel\n$xposedLabel\n可在「游戏库」顶部随时切换双模式。"
}

@Composable
private fun MiuixGtpSettingsPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    onExport: () -> Unit, onRestore: () -> Unit, onDiagnostics: () -> Unit) {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(title = title, scrollBehavior = scrollBehavior, modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor())
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = safe.calculateStartPadding(direction), end = safe.calculateEndPadding(direction),
                top = inner.calculateTopPadding() + 12.dp, bottom = outerPadding.calculateBottomPadding() + inner.calculateBottomPadding() + 12.dp), overscrollEffect = null) {
            item { SmallTitle("运行模式") }
            item { Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                BasicComponent(title = "双模式状态", summary = gtpModeStatusDescription(state))
            } }
            item { SmallTitle("界面") }
            item { Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                BasicComponent(title = "外观", summary = "Material 3 / Miuix、亮暗、动态色、悬浮底栏、模糊与返回动画", onClick = { navigator.push(Route.Theme) })
            } }
            item { SmallTitle("配置与诊断") }
            item { Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                BasicComponent(title = "导出 v2 配置", summary = backupDescription, enabled = !state.busy, onClick = onExport)
                BasicComponent(title = "预览并恢复配置（v2 / 旧 v1）", summary = "旧 v1 会迁移；先预览冲突与缺失 pin，确认后不下载、不启用模块", enabled = !state.busy, onClick = onRestore)
                BasicComponent(title = "导出诊断", summary = "版本、安装与运行状态；不含来源凭据或账号数据", enabled = !state.busy, onClick = onDiagnostics)
            } }
            item { SmallTitle("关于与社区") }
            item { Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                BasicComponent(title = "GTP Runtime ${BuildConfig.VERSION_NAME}", summary = "${BuildConfig.APPLICATION_ID} · versionCode ${BuildConfig.VERSION_CODE}\n独立开源社区项目 · GPL-3.0")
                BasicComponent(title = "支持与证据边界", summary = supportDescription)
                BasicComponent(title = "项目与社区帮助", summary = projectUrl, onClick = { uriHandler.openUri(projectUrl) })
                BasicComponent(title = "社区协议文档", summary = "翻译包格式、来源与推荐模块说明", onClick = { uriHandler.openUri("$projectUrl/blob/main/docs/translation-pack-format.md") })
                BasicComponent(title = "开源许可", summary = "InstallerX Revived、Miuix、容器与第三方署名", onClick = { navigator.push(Route.OpenSourceLicense) })
                BasicComponent(title = "界面来源", summary = "沿用 InstallerX Revived 原生页面结构与组件；GTP 业务内容不代表与上游项目隶属。")
            } }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialGtpSettingsPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    onExport: () -> Unit, onRestore: () -> Unit, onDiagnostics: () -> Unit) {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection), containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { LargeFlexibleTopAppBar(title = { Text(title, Modifier.padding(start = 12.dp)) }, scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor())) }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + outerPadding + safe, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { SegmentedColumn(title = "运行模式") {
                item { BaseWidget(title = "双模式状态", description = gtpModeStatusDescription(state), iconPlaceholder = false) }
            } }
            item { SegmentedColumn(title = "界面") {
                item { BaseWidget(title = "外观", description = "Material 3 / Miuix、亮暗、动态色、悬浮底栏、模糊与返回动画", iconPlaceholder = false, onClick = { navigator.push(Route.Theme) }) }
            } }
            item { SegmentedColumn(title = "配置与诊断") {
                item { BaseWidget(title = "导出 v2 配置", description = backupDescription, iconPlaceholder = false, enabled = !state.busy, onClick = onExport) }
                item { BaseWidget(title = "预览并恢复配置（v2 / 旧 v1）", description = "旧 v1 会迁移；先预览冲突与缺失 pin，确认后不下载、不启用模块", iconPlaceholder = false, enabled = !state.busy, onClick = onRestore) }
                item { BaseWidget(title = "导出诊断", description = "版本、安装与运行状态；不含来源凭据或账号数据", iconPlaceholder = false, enabled = !state.busy, onClick = onDiagnostics) }
            } }
            item { SegmentedColumn(title = "关于与社区") {
                item { BaseWidget(title = "GTP Runtime ${BuildConfig.VERSION_NAME}", description = "${BuildConfig.APPLICATION_ID} · versionCode ${BuildConfig.VERSION_CODE}\n独立开源社区项目 · GPL-3.0", iconPlaceholder = false) }
                item { BaseWidget(title = "支持与证据边界", description = supportDescription, iconPlaceholder = false) }
                item { BaseWidget(title = "项目与社区帮助", description = projectUrl, iconPlaceholder = false, onClick = { uriHandler.openUri(projectUrl) }) }
                item { BaseWidget(title = "社区协议文档", description = "翻译包格式、来源与推荐模块说明", iconPlaceholder = false, onClick = { uriHandler.openUri("$projectUrl/blob/main/docs/translation-pack-format.md") }) }
                item { BaseWidget(title = "开源许可", description = "InstallerX Revived、Miuix、容器与第三方署名", iconPlaceholder = false, onClick = { navigator.push(Route.OpenSourceLicense) }) }
                item { BaseWidget(title = "界面来源", description = "沿用 InstallerX Revived 原生页面结构与组件；GTP 业务内容不代表与上游项目隶属。", iconPlaceholder = false) }
            } }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}
