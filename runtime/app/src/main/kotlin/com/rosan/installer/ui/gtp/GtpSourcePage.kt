// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
fun GtpSourcePage(id: String, useMiuix: Boolean, useBlur: Boolean) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val source = state.sources.firstOrNull { it.id == id }
    var remove by remember(id) { mutableStateOf(false) }
    var supply by remember(id) { mutableStateOf(false) }
    val entries = state.available.filter { it.sourceId == id }
    if (useMiuix) MiuixSourcePage(source, state, entries, useBlur,
        { vm.setSourceEnabled(id, it) }, { vm.refreshSource(id) }, { supply = true }, { remove = true })
    else MaterialSourcePage(source, state, entries, useBlur,
        { vm.setSourceEnabled(id, it) }, { vm.refreshSource(id) }, { supply = true }, { remove = true })
    if (supply && source != null) GtpSourceUrlDialog(useMiuix, source, state.busy,
        onSave = { vm.supplySourceUrl(id, it); supply = false }, onDismiss = { supply = false })
    if (remove && source != null) GtpActionConfirmationDialog(useMiuix, "移除来源",
        "${source.name}\n${source.id}\n\n只移除发现来源与缓存，不卸载已安装制品，不修改游戏和存档。",
        "确认移除", state.busy, onConfirm = { vm.removeSource(id); remove = false }, onDismiss = { remove = false })
}

@Composable
private fun MiuixSourcePage(source: GtpSource?, state: GtpHostState, entries: List<GtpArtifact>, useBlur: Boolean,
    onEnable: (Boolean) -> Unit, onRefresh: () -> Unit, onSupply: () -> Unit, onRemove: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(title = source?.name ?: "来源详情", scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor(),
            navigationIcon = { MiuixBackButton(onClick = { navigator.pop() }) })
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = safe.calculateStartPadding(direction) + 12.dp,
                end = safe.calculateEndPadding(direction) + 12.dp, top = inner.calculateTopPadding() + 12.dp,
                bottom = inner.calculateBottomPadding() + 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), overscrollEffect = null) {
            if (source == null) item { Card { BasicComponent(title = "来源不存在", summary = "可能已被移除；已安装制品仍保留。") } }
            else {
                item { Card {
                    BasicComponent(title = "来源状态", summary = gtpSourceSummary(source))
                    BasicComponent(title = "来源 ID", summary = source.id)
                    if (source.requiresUrl) BasicComponent(title = "补填来源地址", summary = "保留原 ID，补填后仍停用", enabled = !state.busy, onClick = onSupply)
                    MiuixSwitchWidget(title = "启用来源", checked = source.enabled, enabled = !source.requiresUrl && !state.busy,
                        description = "启用只允许发现，不自动刷新或安装制品", onCheckedChange = onEnable)
                    BasicComponent(title = "手动刷新", summary = "失败保留上次成功缓存；已安装 pin 不变",
                        enabled = source.enabled && !source.requiresUrl && !state.busy, onClick = onRefresh)
                    BasicComponent(title = "移除来源", summary = "不卸载已经安装的制品", enabled = !state.busy, onClick = onRemove)
                } }
                item { Card { BasicComponent(title = "缓存预览", summary = "${entries.size} 个固定制品；点击查看目标、引擎、网页范围、推荐模块、许可证、来源、版本和摘要。") } }
                items(entries, key = { it.key }) { artifact -> Card {
                    BasicComponent(title = artifact.name, summary = gtpArtifactListSummary(artifact), onClick = { navigator.push(Route.Artifact(artifact.key)) })
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialSourcePage(source: GtpSource?, state: GtpHostState, entries: List<GtpArtifact>, useBlur: Boolean,
    onEnable: (Boolean) -> Unit, onRefresh: () -> Unit, onSupply: () -> Unit, onRemove: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection), containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { LargeFlexibleTopAppBar(title = { Text(source?.name ?: "来源详情") }, scrollBehavior = scrollBehavior,
            navigationIcon = { IconButton(onClick = { navigator.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
            modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor())) }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + safe, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (source == null) item { BaseWidget(title = "来源不存在", description = "可能已被移除；已安装制品仍保留。", iconPlaceholder = false) }
            else {
                item { SegmentedColumn(title = "来源管理") {
                    item { BaseWidget(title = "来源状态", description = gtpSourceSummary(source), iconPlaceholder = false) }
                    item { BaseWidget(title = "来源 ID", description = source.id, iconPlaceholder = false) }
                    if (source.requiresUrl) item { BaseWidget(title = "补填来源地址", description = "保留原 ID，补填后仍停用", iconPlaceholder = false, enabled = !state.busy, onClick = onSupply) }
                    item { SwitchWidget(title = "启用来源", checked = source.enabled, enabled = !source.requiresUrl && !state.busy,
                        description = "启用只允许发现，不自动刷新或安装制品", iconPlaceholder = false, onCheckedChange = onEnable) }
                    item { BaseWidget(title = "手动刷新", description = "失败保留上次成功缓存；已安装 pin 不变", iconPlaceholder = false,
                        enabled = source.enabled && !source.requiresUrl && !state.busy, onClick = onRefresh) }
                    item { BaseWidget(title = "移除来源", description = "不卸载已经安装的制品", iconPlaceholder = false, enabled = !state.busy, onClick = onRemove) }
                } }
                item { SegmentedColumn(title = "缓存预览") {
                    item { BaseWidget(title = "${entries.size} 个固定制品", description = "点击查看目标、引擎、网页范围、推荐模块、许可证、来源、版本和摘要。", iconPlaceholder = false) }
                } }
                items(entries, key = { it.key }) { artifact -> SegmentedColumn {
                    item { BaseWidget(title = artifact.name, description = gtpArtifactListSummary(artifact), iconPlaceholder = false, onClick = { navigator.push(Route.Artifact(artifact.key)) }) }
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}
