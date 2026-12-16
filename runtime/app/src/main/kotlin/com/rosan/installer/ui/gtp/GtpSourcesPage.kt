// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import android.net.Uri
import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.rosan.installer.ui.page.main.widget.setting.SegmentedColumn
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
fun GtpSourcesPage(useMiuix: Boolean, useBlur: Boolean, title: String, outerPadding: PaddingValues) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    var add by rememberSaveable { mutableStateOf(false) }
    if (useMiuix) MiuixSourcesPage(state, useBlur, title, outerPadding, onAdd = { add = true })
    else MaterialSourcesPage(state, useBlur, title, outerPadding, onAdd = { add = true })
    if (add) GtpSourceUrlDialog(useMiuix, null, state.busy,
        onSave = { vm.addSource(it); add = false }, onDismiss = { add = false })
}

@Composable
private fun MiuixSourcesPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues, onAdd: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(title = title, scrollBehavior = scrollBehavior, modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor())
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 12.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 12.dp,
                top = inner.calculateTopPadding() + 12.dp, bottom = outerPadding.calculateBottomPadding() + inner.calculateBottomPadding() + 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), overscrollEffect = null) {
            item { Card {
                BasicComponent(title = "新增 HTTPS 来源", summary = "添加你信任的完整 HTTPS 索引地址；不设官方源白名单", enabled = !state.busy && !state.loading, onClick = onAdd)
                BasicComponent(title = "来源与缓存", summary = "APK 不内置游戏翻译。已预配置“官方示例来源”，需手动刷新并安装翻译包；不会自动安装或启用。各来源数据能力相同，刷新失败保留上次缓存。")
                BasicComponent(title = "读取状态", summary = gtpLoadingStatus(state))
            } }
            items(state.sources, key = { it.id }) { source -> Card {
                BasicComponent(title = source.name, summary = gtpSourceSummary(source), onClick = { navigator.push(Route.Source(source.id)) })
            } }
            if (!state.loading && state.sources.isEmpty()) item { Card {
                BasicComponent(title = "未读取到来源记录", summary = "当前状态无来源记录；不会伪造联网来源或缓存。")
            } }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialSourcesPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues, onAdd: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection), containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { LargeFlexibleTopAppBar(title = { Text(title, Modifier.padding(start = 12.dp)) }, scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor())) }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + outerPadding + safe, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { SegmentedColumn(title = "来源管理") {
                item { BaseWidget(title = "新增 HTTPS 来源", description = "添加你信任的完整 HTTPS 索引地址；不设官方源白名单", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onAdd) }
                item { BaseWidget(title = "来源与缓存", description = "APK 不内置游戏翻译。已预配置“官方示例来源”，需手动刷新并安装翻译包；不会自动安装或启用。各来源数据能力相同，刷新失败保留上次缓存。", iconPlaceholder = false) }
                item { BaseWidget(title = "读取状态", description = gtpLoadingStatus(state), iconPlaceholder = false) }
            } }
            items(state.sources, key = { it.id }) { source -> SegmentedColumn {
                item { BaseWidget(title = source.name, description = gtpSourceSummary(source), iconPlaceholder = false, onClick = { navigator.push(Route.Source(source.id)) }) }
            } }
            if (!state.loading && state.sources.isEmpty()) item { BaseWidget(title = "未读取到来源记录", description = "当前状态无来源记录；不会伪造联网来源或缓存。", iconPlaceholder = false) }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

internal fun gtpSourceSummary(source: GtpSource): String = buildString {
    append(if (source.requiresUrl) "待补填地址 · 停用" else if (source.enabled) "已启用" else "已停用")
    append(" · 缓存 ${source.entryCount} 项\n")
    append(gtpDisplaySourceUrl(source))
    append("\n上次成功：" + gtpLastSuccess(source.lastSuccess))
    if (source.lastError.isNotBlank()) append("\n上次错误：" + gtpRedactSourceError(source))
}

internal fun gtpLastSuccess(time: Long): String = if (time > 0) DateFormat.getDateTimeInstance().format(Date(time)) else "尚无成功刷新记录"

internal fun gtpDisplaySourceUrl(source: GtpSource): String {
    if (source.requiresUrl || source.url.isBlank()) return "地址待补填（原 ID 保留）"
    val uri = Uri.parse(source.url)
    return if (!uri.encodedUserInfo.isNullOrBlank() || uri.encodedQuery != null || uri.encodedFragment != null)
        "${uri.scheme}://${uri.host ?: "地址已遮掩"}${if (uri.port != -1) ":${uri.port}" else ""}${uri.encodedPath.orEmpty()}（凭据 / 查询参数已遮掩）"
    else source.url
}

internal fun gtpRedactSourceError(source: GtpSource): String {
    var error = source.lastError
    if (source.url.isNotBlank()) error = error.replace(source.url, gtpDisplaySourceUrl(source))
    val uri = Uri.parse(source.url)
    listOfNotNull(uri.encodedQuery, uri.query, uri.encodedUserInfo, uri.userInfo).filter { it.isNotBlank() }.forEach { error = error.replace(it, "[已遮掩]") }
    return error
}
