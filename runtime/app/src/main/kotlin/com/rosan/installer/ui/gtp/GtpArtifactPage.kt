// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rosan.installer.ui.navigation.LocalNavigator
import com.rosan.installer.ui.navigation.Route
import com.rosan.installer.ui.page.main.widget.setting.BaseWidget
import com.rosan.installer.ui.page.main.widget.setting.SegmentedColumn
import com.rosan.installer.ui.page.main.widget.setting.SwitchWidget
import com.rosan.installer.ui.page.miuix.widgets.MiuixBackButton
import com.rosan.installer.ui.page.miuix.widgets.MiuixSwitchWidget
import com.rosan.installer.ui.theme.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun GtpArtifactPage(key: String, useMiuix: Boolean, useBlur: Boolean) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val artifact = state.artifact(key)
    var install by remember(key) { mutableStateOf<GtpArtifact?>(null) }
    var remove by remember(key) { mutableStateOf<GtpArtifact?>(null) }
    var enable by remember(key) { mutableStateOf<GtpArtifact?>(null) }
    var scope by remember(key) { mutableStateOf<GtpArtifact?>(null) }
    var pending by remember(key) { mutableStateOf<GtpArtifact?>(null) }
    val toggleModule: (Boolean) -> Unit = { checked -> artifact?.let {
        if (checked) enable = it else vm.setModuleEnabled(it.modulePackage, false)
    } }
    if (useMiuix) MiuixArtifactPage(artifact, state, useBlur,
        onInstall = { install = artifact }, onRemove = { remove = artifact },
        onModule = toggleModule, onScope = { scope = artifact }, onPending = { pending = artifact })
    else MaterialArtifactPage(artifact, state, useBlur,
        onInstall = { install = artifact }, onRemove = { remove = artifact },
        onModule = toggleModule, onScope = { scope = artifact }, onPending = { pending = artifact })
    install?.let { target -> GtpArtifactInstallDialog(useMiuix, target, state.busy,
        onConfirm = { vm.installArtifact(target.key); install = null }, onDismiss = { install = null }) }
    remove?.let { target -> GtpActionConfirmationDialog(useMiuix, "移除此固定制品",
        "${gtpArtifactIdentity(target)}\n\n${if (target.missing) "移除待取回 pin 会放弃这条制品恢复记录。" else "移除该已安装制品；依赖它的配置将无法加载。"}\n不会卸载游戏或重置存档。",
        "确认移除", state.busy,
        onConfirm = { vm.removeArtifact(target.key); remove = null }, onDismiss = { remove = null }) }
    enable?.let { target -> GtpActionConfirmationDialog(useMiuix, "启用此模块", "${target.name}\n${gtpArtifactListSummary(target)}\n\n$gtpModuleResponsibility",
        "我承担责任并启用", state.busy,
        onConfirm = { vm.setModuleEnabled(target.modulePackage, true); enable = null }, onDismiss = { enable = null }) }
    scope?.let { target -> GtpModuleScopeDialog(useMiuix, target, state, restorePending = false,
        onSave = { vm.setModuleScope(target.modulePackage, it); scope = null }, onDismiss = { scope = null }) }
    pending?.let { target -> GtpModuleScopeDialog(useMiuix, target, state, restorePending = true,
        onSave = { vm.setModuleScope(target.modulePackage, it); pending = null }, onDismiss = { pending = null }) }
}

@Composable
private fun MiuixArtifactPage(artifact: GtpArtifact?, state: GtpHostState, useBlur: Boolean,
    onInstall: () -> Unit, onRemove: () -> Unit, onModule: (Boolean) -> Unit, onScope: () -> Unit, onPending: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(title = artifact?.name ?: "制品详情", scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor(),
            navigationIcon = { MiuixBackButton(onClick = { navigator.pop() }) })
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 12.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 12.dp,
                top = inner.calculateTopPadding() + 12.dp, bottom = inner.calculateBottomPadding() + 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), overscrollEffect = null) {
            if (artifact == null) item { Card {
                BasicComponent(title = if (state.loading) "正在读取制品记录" else "没有此固定 pin 的记录", summary = "未找到安装记录、缓存候选或待取回 pin；不会改取最新版。")
                BasicComponent(title = "返回", onClick = { navigator.pop() })
            } } else {
                item { Card {
                    BasicComponent(title = gtpArtifactStatus(artifact), summary = gtpArtifactIdentity(artifact))
                    if (!artifact.installed) BasicComponent(title = if (artifact.missing) "取回此固定 pin" else "安装此固定版本",
                        summary = if (gtpArtifactCanInstall(artifact, state)) "只使用当前缓存中同 key 的固定候选；不会自动选择最新版" else "需有同 pin 的可用缓存并启用其来源；可到来源页补填地址、启用或刷新",
                        enabled = !state.busy && gtpArtifactCanInstall(artifact, state), onClick = onInstall)
                    if (state.sources.any { it.id == artifact.sourceId }) BasicComponent(title = "查看固定来源", summary = artifact.sourceName,
                        onClick = { navigator.push(Route.Source(artifact.sourceId)) })
                } }
                item { Card { gtpArtifactInformation(artifact).forEach { (label, value) -> BasicComponent(title = label, summary = value) } } }
                if (artifact.type == "module") item { Card {
                    BasicComponent(title = "模块边界与责任", summary = gtpModuleResponsibility)
                    MiuixSwitchWidget(title = "此模块启用", checked = artifact.moduleEnabled,
                        description = "总开关：${if (state.modulesEnabled) "开" else "关"}；下一次 guest 生效，不会自动恢复启用",
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onCheckedChange = onModule)
                    BasicComponent(title = "生效作用域（active）", summary = gtpScopeDescription(artifact.scope, state),
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onClick = onScope)
                    if (artifact.pendingScope != null) BasicComponent(title = "待恢复作用域（pending）· 尚未确认", summary = gtpScopeDescription(artifact.pendingScope, state) +
                        "\n包括空集合也需明确确认；不会自动生效或开启模块。",
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onClick = onPending)
                    else BasicComponent(title = "待恢复作用域（pending）", summary = "无待恢复请求")
                } }
                item { Card {
                    BasicComponent(title = "固定 pin 更新", summary = "更新需手动选择下面真实缓存候选的来源、版本与摘要；打开候选详情后再安装。当前 pin 不会替换为最新版。")
                    val alternatives = gtpArtifactAlternatives(artifact, state)
                    if (alternatives.isEmpty()) BasicComponent(title = "没有其他缓存 pin", summary = "${if (artifact.updateAvailable) "来源记录提示更新，但当前没有可选候选；请手动刷新来源。" else "可在来源页手动刷新检查。"}")
                    alternatives.forEach { candidate -> BasicComponent(title = "选择 ${candidate.name} · ${candidate.version}", summary = gtpArtifactIdentity(candidate),
                        onClick = { navigator.push(Route.Artifact(candidate.key)) }) }
                } }
                if (artifact.installed || artifact.missing) item { Card {
                    BasicComponent(title = if (artifact.missing) "移除待取回 pin" else "移除此已安装制品", summary = "需要确认，不卸载游戏，不重置存档", enabled = !state.busy, onClick = onRemove)
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialArtifactPage(artifact: GtpArtifact?, state: GtpHostState, useBlur: Boolean,
    onInstall: () -> Unit, onRemove: () -> Unit, onModule: (Boolean) -> Unit, onScope: () -> Unit, onPending: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection), containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { LargeFlexibleTopAppBar(title = { Text(artifact?.name ?: "制品详情") }, scrollBehavior = scrollBehavior,
            navigationIcon = { IconButton(onClick = { navigator.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
            modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor())) }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + safe, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (artifact == null) item { SegmentedColumn {
                item { BaseWidget(title = if (state.loading) "正在读取制品记录" else "没有此固定 pin 的记录", description = "未找到安装记录、缓存候选或待取回 pin；不会改取最新版。", iconPlaceholder = false) }
                item { BaseWidget(title = "返回", iconPlaceholder = false, onClick = { navigator.pop() }) }
            } } else {
                item { SegmentedColumn(title = gtpArtifactStatus(artifact)) {
                    item { BaseWidget(title = "固定 pin", description = gtpArtifactIdentity(artifact), iconPlaceholder = false) }
                    if (!artifact.installed) item { BaseWidget(title = if (artifact.missing) "取回此固定 pin" else "安装此固定版本", iconPlaceholder = false,
                        description = if (gtpArtifactCanInstall(artifact, state)) "只使用当前缓存中同 key 的固定候选；不会自动选择最新版" else "需有同 pin 的可用缓存并启用其来源；可到来源页补填地址、启用或刷新",
                        enabled = !state.busy && gtpArtifactCanInstall(artifact, state), onClick = onInstall) }
                    if (state.sources.any { it.id == artifact.sourceId }) item { BaseWidget(title = "查看固定来源", description = artifact.sourceName, iconPlaceholder = false,
                        onClick = { navigator.push(Route.Source(artifact.sourceId)) }) }
                } }
                item { SegmentedColumn(title = "制品信息") {
                    gtpArtifactInformation(artifact).forEach { (label, value) -> item { BaseWidget(title = label, description = value, iconPlaceholder = false) } }
                } }
                if (artifact.type == "module") item { SegmentedColumn(title = "模块与作用域") {
                    item { BaseWidget(title = "模块边界与责任", description = gtpModuleResponsibility, iconPlaceholder = false) }
                    item { SwitchWidget(title = "此模块启用", checked = artifact.moduleEnabled, iconPlaceholder = false,
                        description = "总开关：${if (state.modulesEnabled) "开" else "关"}；下一次 guest 生效，不会自动恢复启用",
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onCheckedChange = onModule) }
                    item { BaseWidget(title = "生效作用域（active）", description = gtpScopeDescription(artifact.scope, state), iconPlaceholder = false,
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onClick = onScope) }
                    if (artifact.pendingScope != null) item { BaseWidget(title = "待恢复作用域（pending）· 尚未确认", description = gtpScopeDescription(artifact.pendingScope, state) +
                        "\n包括空集合也需明确确认；不会自动生效或开启模块。", iconPlaceholder = false,
                        enabled = artifact.installed && !artifact.missing && !state.busy && artifact.modulePackage.isNotBlank(), onClick = onPending) }
                    else item { BaseWidget(title = "待恢复作用域（pending）", description = "无待恢复请求", iconPlaceholder = false) }
                } }
                item { SegmentedColumn(title = "固定 pin 更新") {
                    item { BaseWidget(title = "由你手动选择", description = "更新需手动选择下面真实缓存候选的来源、版本与摘要；打开候选详情后再安装。当前 pin 不会替换为最新版。", iconPlaceholder = false) }
                    val alternatives = gtpArtifactAlternatives(artifact, state)
                    if (alternatives.isEmpty()) item { BaseWidget(title = "没有其他缓存 pin", description = if (artifact.updateAvailable) "来源记录提示更新，但当前没有可选候选；请手动刷新来源。" else "可在来源页手动刷新检查。", iconPlaceholder = false) }
                    alternatives.forEach { candidate -> item { BaseWidget(title = "选择 ${candidate.name} · ${candidate.version}", description = gtpArtifactIdentity(candidate),
                        iconPlaceholder = false, onClick = { navigator.push(Route.Artifact(candidate.key)) }) } }
                } }
                if (artifact.installed || artifact.missing) item { SegmentedColumn {
                    item { BaseWidget(title = if (artifact.missing) "移除待取回 pin" else "移除此已安装制品", description = "需要确认，不卸载游戏，不重置存档", iconPlaceholder = false, enabled = !state.busy, onClick = onRemove) }
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

private fun gtpArtifactAlternatives(artifact: GtpArtifact, state: GtpHostState): List<GtpArtifact> = state.available.filter {
    it.key != artifact.key && it.id == artifact.id && it.type == artifact.type && it.sourceId == artifact.sourceId
}.distinctBy { it.key }

internal fun gtpArtifactInformation(artifact: GtpArtifact): List<Pair<String, String>> = listOf(
    "类型" to gtpArtifactType(artifact.type),
    "作者" to artifact.authors.joinToString("、").ifEmpty { "未声明" },
    "许可证" to artifact.license.ifEmpty { "未声明" },
    "说明" to artifact.description.ifEmpty { "未声明" },
    "项目地址" to artifact.homepage.ifEmpty { "未声明" },
    "目标约束" to (artifact.targetConstraints.ifEmpty { artifact.targets.joinToString("\n").ifEmpty { "原记录未保留详细目标约束" } } +
        if (artifact.type == "translation-pack") "\n保存和启动时仍复核版本、签名、build 与引擎契约；包名匹配不代表兼容。"
        else "\n模块目标声明仅用于提示；加载由启用状态与作用域决定，不构成安全隔离。"),
    "引擎" to artifact.engine.ifEmpty { "未声明" },
    "网页 origin / 路径前缀" to artifact.webOrigins.joinToString("\n") { "${it.origin}\n路径前缀：${it.pathPrefix}" }
        .ifEmpty { if (artifact.type == "translation-pack") "未声明；不注入网页翻译" else "未声明" },
    "声明式引擎 Hook（纯数据，无可执行代码）" to gtpEngineHooksDescription(artifact),
    "推荐模块（不会自动安装或启用）" to artifact.recommendedModules.joinToString("\n\n") {
        "${it.packageName}\n提供能力：${it.provides.joinToString("、").ifEmpty { "未声明" }}"
    }.ifEmpty { "无" },
    "模块包名" to artifact.modulePackage.ifEmpty { "不适用或未安装" },
)

private fun gtpEngineHooksDescription(artifact: GtpArtifact): String {
    if (artifact.type != "translation-pack") return "不适用"
    val hooks = artifact.engineHooks
    if (hooks.isEmpty) return "无（仅使用静态规则/图片覆盖）"
    return buildString {
        if (hooks.tableHooks.isNotEmpty()) {
            append("数据表 Hook (${hooks.tableHooks.size})：\n")
            append(hooks.tableHooks.joinToString("\n") { "· $it" })
        }
        if (hooks.imageOwners.isNotEmpty()) {
            if (isNotEmpty()) append("\n")
            append("图片宿主 Hook (${hooks.imageOwners.size})：\n")
            append(hooks.imageOwners.joinToString("\n") { "· $it" })
        }
        if (hooks.textComposers.isNotEmpty()) {
            if (isNotEmpty()) append("\n")
            append("文本合成器 (${hooks.textComposers.size})：\n")
            append(hooks.textComposers.joinToString("\n") { "· $it" })
        }
    }
}

private fun gtpScopeDescription(keys: List<String>, state: GtpHostState): String = if (keys.isEmpty()) "空集合 · 不加载模块" else
    keys.joinToString("\n") { key -> state.games.firstOrNull { it.scopeKey == key }?.let { "空间 ${it.userId} · ${it.label}\n${it.packageName}" } ?: "$key（游戏待恢复）" }
