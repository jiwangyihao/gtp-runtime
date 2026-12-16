// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.rosan.installer.ui.gtp

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rosan.installer.ui.navigation.LocalNavigator
import com.rosan.installer.ui.navigation.Route
import com.rosan.installer.ui.page.main.widget.setting.BaseWidget
import com.rosan.installer.ui.page.main.widget.setting.DropDownMenuWidget
import com.rosan.installer.ui.page.main.widget.setting.SegmentedColumn
import com.rosan.installer.ui.theme.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.preference.WindowSpinnerPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun GtpLibraryPage(useMiuix: Boolean, useBlur: Boolean, title: String, outerPadding: PaddingValues) {
    val vm = LocalGtpHostViewModel.current
    val navigator = LocalNavigator.current
    val state by vm.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var deviceImportUser by rememberSaveable { mutableStateOf<Int?>(null) }
    var directAppPicker by rememberSaveable { mutableStateOf(false) }
    var fileImportUser by rememberSaveable { mutableStateOf<Int?>(null) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val user = fileImportUser
        fileImportUser = null
        if (user != null && uris.isNotEmpty()) vm.importGameFiles(uris.toList(), user)
    }
    val importDevice = { deviceImportUser = state.userId; vm.loadDeviceApps() }
    val pickDirectGame = { directAppPicker = true; vm.loadDeviceApps() }
    val importFiles = {
        fileImportUser = state.userId
        files.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
    }
    if (useMiuix) MiuixLibraryPage(state, useBlur, title, outerPadding, query, { query = it },
        vm::setRuntimeMode, vm::selectUser, vm::createUser, importDevice, importFiles,
        pickDirectGame, vm::syncXposedConfig, vm::refresh)
    else MaterialLibraryPage(state, useBlur, title, outerPadding, query, { query = it },
        vm::setRuntimeMode, vm::selectUser, vm::createUser, importDevice, importFiles,
        pickDirectGame, vm::syncXposedConfig, vm::refresh)
    deviceImportUser?.let { user ->
        GtpDeviceImportDialog(useMiuix, user, state, vm::loadDeviceApps,
            onImport = { pkg, fixedUser -> vm.importDeviceApp(pkg, fixedUser); deviceImportUser = null },
            onDismiss = { deviceImportUser = null })
    }
    if (directAppPicker) {
        GtpDirectAppPickerDialog(useMiuix, state, vm::loadDeviceApps,
            onPick = { pkg ->
                vm.registerDirectGame(pkg)
                directAppPicker = false
                navigator.push(Route.DirectGame(pkg))
            },
            onDismiss = { directAppPicker = false })
    }
}

private val gtpRuntimeModes = listOf(GtpRuntimeMode.DIRECT_XPOSED, GtpRuntimeMode.VIRTUAL_CONTAINER)
private val gtpRuntimeModeLabels = listOf("Root / Xposed 直连模式", "免 Root 虚拟环境模式")

private fun gtpXposedStatusTitle(state: GtpHostState): String =
    if (state.xposedActive) "LSPosed / Xposed 模块：已激活 (API ${state.xposedFrameworkVersion})"
    else "LSPosed / Xposed 模块：未激活"

private fun gtpXposedStatusSummary(state: GtpHostState): String =
    if (state.xposedActive) {
        "直连模式就绪。在 LSPosed 管理器中仅勾选目标游戏作用域，无需伴生模块 APK；翻译包选择后自动通过受保护 IPC 同步给目标游戏。"
    } else {
        "请在 LSPosed 管理器中启用 GTP Runtime 模块并仅勾选目标游戏作用域（不要勾选系统框架）；无 Root 设备可切换至「免 Root 虚拟环境模式」。"
    }

@Composable
private fun MiuixLibraryPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    query: String, onQuery: (String) -> Unit, onMode: (GtpRuntimeMode) -> Unit, onUser: (Int) -> Unit, onCreate: () -> Unit,
    onDevice: () -> Unit, onFiles: () -> Unit, onPickDirect: () -> Unit, onSyncXposed: () -> Unit, onRefresh: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val games = state.currentGames.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val directGames = state.directGames.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val modeIndex = gtpRuntimeModes.indexOf(state.runtimeMode).coerceAtLeast(0)
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        Column {
            MiuixTopAppBar(title = title, scrollBehavior = scrollBehavior,
                modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor())
            InputField(query = query, onQueryChange = onQuery, label = "搜索游戏名称或包名", expanded = false,
                onExpandedChange = {}, onSearch = {}, modifier = Modifier.fillMaxWidth().padding(
                    start = 12.dp + safe.calculateStartPadding(direction), end = 12.dp + safe.calculateEndPadding(direction), bottom = 8.dp))
        }
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 12.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 12.dp,
                top = inner.calculateTopPadding() + 12.dp,
                bottom = outerPadding.calculateBottomPadding() + inner.calculateBottomPadding() + 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), overscrollEffect = null) {
            item {
                Card {
                    WindowSpinnerPreference(
                        title = "运行模式",
                        summary = gtpRuntimeModeLabels[modeIndex],
                        enabled = !state.busy && !state.loading,
                        items = gtpRuntimeModeLabels.map { DropdownItem(it) },
                        selectedIndex = modeIndex,
                        onSelectedIndexChange = { index -> onMode(gtpRuntimeModes[index]) },
                    )
                    BasicComponent(
                        title = gtpXposedStatusTitle(state),
                        summary = gtpXposedStatusSummary(state),
                    )
                    BasicComponent(title = "读取状态", summary = gtpLoadingStatus(state), onClick = onRefresh, enabled = !state.busy)
                }
            }
            if (state.runtimeMode == GtpRuntimeMode.DIRECT_XPOSED) {
                item {
                    Card {
                        BasicComponent(
                            title = "配置宿主机已安装游戏",
                            summary = "从本机已安装应用选择目标游戏，直接挂接翻译包，不复制 APK",
                            enabled = !state.busy && !state.loading,
                            onClick = onPickDirect,
                        )
                        BasicComponent(
                            title = "立即同步 Xposed 配置与授权",
                            summary = "重新发布直连配置并刷新翻译包 URI 读取授权（重启后自动执行）",
                            enabled = !state.busy && !state.loading,
                            onClick = onSyncXposed,
                        )
                    }
                }
                if (directGames.isEmpty()) item {
                    Card {
                        BasicComponent(
                            title = if (state.loading) "正在读取宿主机游戏" else if (state.directGames.isEmpty()) "尚未配置直连游戏" else "没有匹配游戏",
                            summary = if (state.directGames.isEmpty()) "安装翻译包后会自动识别对应的宿主机游戏，也可点击上方「配置宿主机已安装游戏」手动添加。" else "尝试其他名称或包名。",
                        )
                    }
                }
                items(directGames, key = { "direct:${it.packageName}" }) { game ->
                    Card {
                        BasicComponent(
                            title = game.label,
                            summary = gtpDirectGameSummary(game),
                            startAction = {
                                game.icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp)) }
                                    ?: Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(48.dp))
                            },
                            onClick = { navigator.push(Route.DirectGame(game.packageName)) },
                        )
                    }
                }
            } else {
                item {
                    Card {
                        if (state.users.isNotEmpty()) WindowSpinnerPreference(title = "虚拟空间", enabled = !state.busy && !state.loading,
                            summary = "空间 ${state.userId} · ${state.currentGames.size} 个游戏",
                            items = state.users.map { DropdownItem("空间 $it") }, selectedIndex = state.users.indexOf(state.userId).coerceAtLeast(0),
                            onSelectedIndexChange = { index -> onUser(state.users[index]) })
                        BasicComponent(title = "新建虚拟空间", summary = "创建独立游戏安装与数据空间，不重置现有空间", enabled = !state.busy && !state.loading, onClick = onCreate)
                        BasicComponent(title = "microG 状态", summary = state.microgStatus)
                    }
                }
                item {
                    Card {
                        BasicComponent(title = "从设备已安装应用导入", summary = "读取设备应用，选择后导入当前空间", enabled = !state.busy && !state.loading, onClick = onDevice)
                        BasicComponent(title = "导入 base / split APK", summary = "一次选择同一游戏的 base 与全部 split 文件", enabled = !state.busy && !state.loading, onClick = onFiles)
                    }
                }
                if (games.isEmpty()) item {
                    Card { BasicComponent(title = if (state.loading) "正在读取游戏库" else if (state.currentGames.isEmpty()) "当前空间尚未导入游戏" else "没有匹配游戏",
                        summary = if (state.currentGames.isEmpty()) "使用上方导入入口添加你有权使用的游戏；不会伪造兼容或授权状态。" else "尝试其他名称或包名。") }
                }
                items(games, key = { it.scopeKey }) { game ->
                    Card { BasicComponent(title = game.label, summary = gtpGameSummary(game),
                        startAction = {
                            game.icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp)) }
                                ?: Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(48.dp))
                        }, onClick = { navigator.push(Route.Game(game.userId, game.packageName)) }) }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialLibraryPage(state: GtpHostState, useBlur: Boolean, title: String, outerPadding: PaddingValues,
    query: String, onQuery: (String) -> Unit, onMode: (GtpRuntimeMode) -> Unit, onUser: (Int) -> Unit, onCreate: () -> Unit,
    onDevice: () -> Unit, onFiles: () -> Unit, onPickDirect: () -> Unit, onSyncXposed: () -> Unit, onRefresh: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val games = state.currentGames.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val directGames = state.directGames.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val modeIndex = gtpRuntimeModes.indexOf(state.runtimeMode).coerceAtLeast(0)
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer, topBar = {
            LargeFlexibleTopAppBar(title = { Text(title, Modifier.padding(start = 12.dp)) }, scrollBehavior = scrollBehavior,
                modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor()))
        }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + outerPadding + safe,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { OutlinedTextField(value = query, onValueChange = onQuery, label = { Text("搜索游戏名称或包名") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item {
                SegmentedColumn(title = "双模式引擎状态") {
                    item {
                        DropDownMenuWidget(
                            title = "运行模式",
                            description = gtpRuntimeModeLabels[modeIndex],
                            enabled = !state.busy && !state.loading,
                            choice = modeIndex,
                            data = gtpRuntimeModeLabels,
                            onChoiceChange = { index -> onMode(gtpRuntimeModes[index]) },
                        )
                    }
                    item {
                        BaseWidget(
                            title = gtpXposedStatusTitle(state),
                            description = gtpXposedStatusSummary(state),
                            iconPlaceholder = false,
                        )
                    }
                    item { BaseWidget(title = "读取状态", description = gtpLoadingStatus(state), iconPlaceholder = false, enabled = !state.busy, onClick = onRefresh) }
                }
            }
            if (state.runtimeMode == GtpRuntimeMode.DIRECT_XPOSED) {
                item {
                    SegmentedColumn(title = "Root / Xposed 直连模式") {
                        item {
                            BaseWidget(
                                title = "配置宿主机已安装游戏",
                                description = "从本机已安装应用选择目标游戏，直接挂接翻译包，不复制 APK",
                                iconPlaceholder = false,
                                enabled = !state.busy && !state.loading,
                                onClick = onPickDirect,
                            )
                        }
                        item {
                            BaseWidget(
                                title = "立即同步 Xposed 配置与授权",
                                description = "重新发布直连配置并刷新翻译包 URI 读取授权（重启后自动执行）",
                                iconPlaceholder = false,
                                enabled = !state.busy && !state.loading,
                                onClick = onSyncXposed,
                            )
                        }
                    }
                }
                if (directGames.isEmpty()) item {
                    BaseWidget(
                        title = if (state.loading) "正在读取宿主机游戏" else if (state.directGames.isEmpty()) "尚未配置直连游戏" else "没有匹配游戏",
                        description = if (state.directGames.isEmpty()) "安装翻译包后会自动识别对应的宿主机游戏，也可点击上方「配置宿主机已安装游戏」手动添加。" else "尝试其他名称或包名。",
                        iconPlaceholder = false,
                    )
                }
                items(directGames, key = { "direct:${it.packageName}" }) { game ->
                    ElevatedCard(onClick = { navigator.push(Route.DirectGame(game.packageName)) }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(game.label) },
                            supportingContent = { Text(gtpDirectGameSummary(game)) },
                            leadingContent = {
                                game.icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp)) }
                                    ?: Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(48.dp))
                            },
                        )
                    }
                }
            } else {
                item {
                    SegmentedColumn(title = "虚拟空间与平台状态") {
                        if (state.users.isNotEmpty()) item { DropDownMenuWidget(title = "虚拟空间", description = "空间 ${state.userId} · ${state.currentGames.size} 个游戏",
                            enabled = !state.busy && !state.loading, choice = state.users.indexOf(state.userId).coerceAtLeast(0), data = state.users.map { "空间 $it" },
                            onChoiceChange = { index -> onUser(state.users[index]) }) }
                        item { BaseWidget(title = "新建虚拟空间", description = "创建独立游戏安装与数据空间，不重置现有空间", iconPlaceholder = false,
                            enabled = !state.busy && !state.loading, onClick = onCreate) }
                        item { BaseWidget(title = "microG 状态", description = state.microgStatus, iconPlaceholder = false) }
                    }
                }
                item {
                    SegmentedColumn(title = "导入游戏") {
                        item { BaseWidget(title = "从设备已安装应用导入", description = "读取设备应用，选择后导入当前空间", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onDevice) }
                        item { BaseWidget(title = "导入 base / split APK", description = "一次选择同一游戏的 base 与全部 split 文件", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onFiles) }
                    }
                }
                if (games.isEmpty()) item { BaseWidget(title = if (state.loading) "正在读取游戏库" else if (state.currentGames.isEmpty()) "当前空间尚未导入游戏" else "没有匹配游戏",
                    description = if (state.currentGames.isEmpty()) "使用上方导入入口添加你有权使用的游戏；不会伪造兼容或授权状态。" else "尝试其他名称或包名。", iconPlaceholder = false) }
                items(games, key = { it.scopeKey }) { game ->
                    ElevatedCard(onClick = { navigator.push(Route.Game(game.userId, game.packageName)) }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text(game.label) }, supportingContent = { Text(gtpGameSummary(game)) }, leadingContent = {
                            game.icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp)) }
                                ?: Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(48.dp))
                        })
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

internal fun gtpLoadingStatus(state: GtpHostState): String = when {
    state.loading -> "正在读取真实安装记录…"
    state.busy -> "操作进行中，请等待结果。"
    else -> "已读取 · 点击手动刷新"
}

private fun gtpGameSummary(game: GtpGame): String =
    "${game.versionName} (${game.versionCode}) · ${if (game.running) "运行中" else "未运行"}\n" +
        "游戏翻译：${if (!game.officialTranslation) "未开启" else if (game.packKeys.isEmpty()) "待选择翻译包" else if (game.supported) "已开启，启动时检查兼容性" else "已开启，翻译包待取回或目标不匹配"}\n${game.packageName}"

private fun gtpDirectGameSummary(game: GtpDirectGame): String =
    "${game.versionName} (${game.versionCode}) · 宿主机原版\n" +
        "直连翻译：${if (!game.enabled) "未开启" else if (game.packKeys.isEmpty()) "待选择翻译包" else if (game.supported) "已开启（${game.packKeys.size} 个翻译包），重启游戏生效" else "已开启，翻译包待取回或目标不匹配"}\n${game.packageName}"
