// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rosan.installer.ui.navigation.LocalNavigator
import com.rosan.installer.ui.navigation.Route
import com.rosan.installer.ui.page.main.widget.setting.BaseWidget
import com.rosan.installer.ui.page.main.widget.setting.DropDownMenuWidget
import com.rosan.installer.ui.page.main.widget.setting.SegmentedColumn
import com.rosan.installer.ui.page.main.widget.setting.SwitchWidget
import com.rosan.installer.ui.page.miuix.widgets.MiuixSwitchWidget
import com.rosan.installer.ui.theme.*
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.preference.WindowSpinnerPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun GtpExtensionsPage(useMiuix: Boolean, useBlur: Boolean, title: String, outerPadding: PaddingValues) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    LaunchedEffect(vm) {
        snapshotFlow { state.consentAccepted && !state.loading }.first { it }
        vm.ensureOnlinePacks()
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable(state.runtimeMode) { mutableIntStateOf(0) }
    var enableModules by rememberSaveable { mutableStateOf(false) }
    var install by remember { mutableStateOf<GtpArtifact?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::previewArtifactImport) }
    val import = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/vnd.android.package-archive", "application/octet-stream")) }
    val modules: (Boolean) -> Unit = { if (it) enableModules = true else vm.setModulesEnabled(false) }
    val requestInstall: (String) -> Unit = { key -> install = state.artifact(key) }
    val source = gtpOnlineSource(state, online)
    val packs = remember(state.available, source?.id, category, query) {
        if (source == null || category == 2) emptyList() else state.available.filter {
            it.sourceId == source.id && it.type == "translation-pack" && it.matchesSearch(query)
        }
    }
    val artifacts = remember(state.installed, state.missing, state.available, packs, category, query) {
        gtpExtensionEntries(state, category, query, packs)
    }
    val onlineSection: LazyGridScope.() -> Unit = {
        gtpOnlinePacks(useMiuix, state, online, source, packs, category == 2 || query.isNotEmpty())
    }
    if (useMiuix) MiuixExtensionsPage(state, useBlur, title, outerPadding, artifacts, onlineSection,
        category, { category = it }, query, { query = it }, import, modules, requestInstall)
    else MaterialExtensionsPage(state, useBlur, title, outerPadding, artifacts, onlineSection,
        category, { category = it }, query, { query = it }, import, modules, requestInstall)
    install?.let { target -> GtpArtifactInstallDialog(useMiuix, target, state.busy,
        onConfirm = { vm.installArtifact(target.key); install = null }, onDismiss = { install = null }) }
    if (enableModules) GtpActionConfirmationDialog(useMiuix, "开启模块总开关", gtpModuleResponsibility,
        "我承担责任并开启", state.busy,
        onConfirm = { vm.setModulesEnabled(true); enableModules = false }, onDismiss = { enableModules = false })
}

@Composable
private fun MiuixExtensionsPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    artifacts: List<GtpArtifact>, onlineSection: LazyGridScope.() -> Unit,
    category: Int, onCategory: (Int) -> Unit, query: String, onQuery: (String) -> Unit, onImport: () -> Unit,
    onModules: (Boolean) -> Unit, onInstall: (String) -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val virtual = state.runtimeMode == GtpRuntimeMode.VIRTUAL_CONTAINER
    val categories = if (virtual) listOf("全部扩展", "翻译包", "模块") else listOf("全部扩展", "翻译包")
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        Column {
            MiuixTopAppBar(title = title, scrollBehavior = scrollBehavior, modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor())
            InputField(query = query, onQueryChange = onQuery, label = "搜索扩展名称、ID 或来源", expanded = false, onExpandedChange = {}, onSearch = {},
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp + safe.calculateStartPadding(direction), end = 12.dp + safe.calculateEndPadding(direction), bottom = 8.dp))
        }
    }) { inner ->
        LazyVerticalGrid(columns = GridCells.Adaptive(350.dp),
            modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
                .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 16.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 16.dp,
                top = inner.calculateTopPadding() + 16.dp, bottom = outerPadding.calculateBottomPadding() + inner.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), overscrollEffect = null) {
            onlineSection()
            item(span = { GridItemSpan(maxLineSpan) }) { Card {
                WindowSpinnerPreference(title = "扩展分类", items = categories.map { DropdownItem(it) }, selectedIndex = category, onSelectedIndexChange = onCategory)
                BasicComponent(title = if (virtual) "导入本地翻译包 ZIP / 模块 APK" else "导入本地翻译包 ZIP", summary = "先校验并预览元数据，确认后导入固定版本；不会自动选择翻译包或启用模块", enabled = !state.busy && !state.loading, onClick = onImport)
                if (virtual) MiuixSwitchWidget(title = "模块总开关", description = "模块需同时启用单开关并设置作用域；空 scope 不加载", checked = state.modulesEnabled,
                    enabled = !state.busy && !state.loading, onCheckedChange = onModules)
                BasicComponent(title = "读取状态", summary = gtpLoadingStatus(state))
            } }
            if (virtual) item(span = { GridItemSpan(maxLineSpan) }) { Card {
                BasicComponent(title = "模块边界与责任", summary = gtpModuleResponsibility)
            } }
            if (artifacts.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Card {
                BasicComponent(title = if (state.loading) "正在读取制品" else "暂无其他匹配扩展", summary = "可从上方安装在线译包，或导入本地制品。")
            } }
            items(artifacts, key = { it.key }) { artifact -> Card {
                BasicComponent(title = artifact.name, summary = gtpArtifactListSummary(artifact), onClick = { navigator.push(Route.Artifact(artifact.key)) })
                if (!artifact.installed) MiuixTextButton(text = if (artifact.missing) "取回此固定 pin" else "安装此固定版本",
                    modifier = Modifier.fillMaxWidth().padding(12.dp), enabled = !state.busy && gtpArtifactCanInstall(artifact, state), onClick = { onInstall(artifact.key) })
            } }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialExtensionsPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    artifacts: List<GtpArtifact>, onlineSection: LazyGridScope.() -> Unit,
    category: Int, onCategory: (Int) -> Unit, query: String, onQuery: (String) -> Unit, onImport: () -> Unit,
    onModules: (Boolean) -> Unit, onInstall: (String) -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val virtual = state.runtimeMode == GtpRuntimeMode.VIRTUAL_CONTAINER
    val categories = if (virtual) listOf("全部扩展", "翻译包", "模块") else listOf("全部扩展", "翻译包")
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection), containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { LargeFlexibleTopAppBar(title = { Text(title, Modifier.padding(start = 12.dp)) }, scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor())) }) { inner ->
        LazyVerticalGrid(columns = GridCells.Adaptive(350.dp), modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + outerPadding + safe,
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { OutlinedTextField(value = query, onValueChange = onQuery, label = { Text("搜索扩展名称、ID 或来源") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            onlineSection()
            item(span = { GridItemSpan(maxLineSpan) }) { SegmentedColumn(title = "扩展管理") {
                item { DropDownMenuWidget(title = "扩展分类", description = categories[category], choice = category, data = categories, onChoiceChange = onCategory) }
                item { BaseWidget(title = if (virtual) "导入本地翻译包 ZIP / 模块 APK" else "导入本地翻译包 ZIP", description = "先校验并预览元数据，确认后导入固定版本；不会自动选择翻译包或启用模块", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onImport) }
                if (virtual) item { SwitchWidget(title = "模块总开关", description = "模块需同时启用单开关并设置作用域；空 scope 不加载", checked = state.modulesEnabled, iconPlaceholder = false,
                    enabled = !state.busy && !state.loading, onCheckedChange = onModules) }
                item { BaseWidget(title = "读取状态", description = gtpLoadingStatus(state), iconPlaceholder = false) }
            } }
            if (virtual) item(span = { GridItemSpan(maxLineSpan) }) { BaseWidget(title = "模块边界与责任", description = gtpModuleResponsibility, iconPlaceholder = false) }
            if (artifacts.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { BaseWidget(title = if (state.loading) "正在读取制品" else "暂无其他匹配扩展",
                description = "可从上方安装在线译包，或导入本地制品。", iconPlaceholder = false) }
            items(artifacts, key = { it.key }) { artifact -> ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                BaseWidget(title = artifact.name, description = gtpArtifactListSummary(artifact), iconPlaceholder = false, onClick = { navigator.push(Route.Artifact(artifact.key)) })
                if (!artifact.installed) TextButton(onClick = { onInstall(artifact.key) }, modifier = Modifier.fillMaxWidth().padding(12.dp),
                    enabled = !state.busy && gtpArtifactCanInstall(artifact, state)) { Text(if (artifact.missing) "取回此固定 pin" else "安装此固定版本") }
            } }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

internal const val gtpModuleResponsibility = "模块下一次 guest 启动生效。模块 APK 可以携带 DEX、native 或脚本，但平台未提供独立脚本引擎。作用域仅决定加载路由，同 UID / 进程不构成安全隔离。启用是你的责任选择；恢复不会偷偷启用模块。"

private fun GtpArtifact.matchesSearch(query: String): Boolean =
    query.isEmpty() || name.contains(query, true) || id.contains(query, true) ||
        sourceName.contains(query, true) || targets.any { it.contains(query, true) }

private fun gtpExtensionEntries(state: GtpHostState, category: Int, query: String, packs: List<GtpArtifact>): List<GtpArtifact> {
    val onlineKeys = packs.mapTo(hashSetOf()) { it.key }
    val type = when (category) { 1 -> "translation-pack"; 2 -> "module"; else -> null }
    return (state.installed.asSequence() + state.missing.asSequence() + state.available.asSequence())
        .distinctBy { it.key }.filter {
            (it.installed || it.key !in onlineKeys) && (type == null || it.type == type) && it.matchesSearch(query)
        }.toList()
}

internal fun gtpArtifactListSummary(artifact: GtpArtifact): String =
    "${gtpArtifactStatus(artifact)}\n${gtpArtifactIdentity(artifact)}\n" +
        gtpArtifactInformation(artifact).joinToString("\n") { (label, value) -> "$label：$value" } +
        if (artifact.updateAvailable) "\n有其他固定 pin 可供手动选择，未自动安装" else ""

internal fun gtpArtifactType(type: String): String = when (type) {
    "translation-pack" -> "翻译包"
    "module" -> "模块"
    else -> type
}

internal fun gtpArtifactStatus(artifact: GtpArtifact): String = when {
    artifact.validationError.isNotEmpty() -> "校验失败（可移除后重新安装）"
    artifact.missing -> "待取回（并未安装）"
    artifact.installed -> "已安装"
    else -> "来源缓存候选（未安装）"
}

internal fun gtpArtifactCanInstall(artifact: GtpArtifact, state: GtpHostState): Boolean =
    !artifact.installed && state.available.any { it.key == artifact.key } &&
        state.sources.any { it.id == artifact.sourceId && it.enabled && !it.requiresUrl }
