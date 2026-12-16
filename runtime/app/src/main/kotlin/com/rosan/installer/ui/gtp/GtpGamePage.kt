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
fun GtpGamePage(userId: Int, packageName: String, useMiuix: Boolean, useBlur: Boolean) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val game = state.game(userId, packageName)
    var uninstall by remember(userId, packageName) { mutableStateOf<GtpGame?>(null) }
    var packs by remember(userId, packageName) { mutableStateOf<GtpGame?>(null) }
    if (useMiuix) MiuixGamePage(game, state, useBlur,
        onLaunch = { vm.launchGame(userId, packageName) }, onStop = { vm.stopGame(userId, packageName) },
        onTranslation = { vm.setOfficialTranslation(userId, packageName, it) },
        onUninstall = { uninstall = game }, onPacks = { packs = game })
    else MaterialGamePage(game, state, useBlur,
        onLaunch = { vm.launchGame(userId, packageName) }, onStop = { vm.stopGame(userId, packageName) },
        onTranslation = { vm.setOfficialTranslation(userId, packageName, it) },
        onUninstall = { uninstall = game }, onPacks = { packs = game })
    uninstall?.let { target -> GtpActionConfirmationDialog(useMiuix, "卸载当前空间的游戏",
        "将卸载空间 ${target.userId} 中的 ${target.label}（${target.packageName}），并删除该空间的游戏数据。\n\n不会卸载其他空间、其他游戏或平台 microG。此操作无法撤销。",
        "确认卸载", state.busy,
        onConfirm = { vm.uninstallGame(target.userId, target.packageName); uninstall = null }, onDismiss = { uninstall = null }) }
    packs?.let { target -> GtpPackSelectionDialog(useMiuix, target, state,
        onSave = { vm.selectTranslationPacks(target.userId, target.packageName, it); packs = null }, onDismiss = { packs = null }) }
}

@Composable
private fun MiuixGamePage(game: GtpGame?, state: GtpHostState, useBlur: Boolean,
    onLaunch: () -> Unit, onStop: () -> Unit, onTranslation: (Boolean) -> Unit,
    onUninstall: () -> Unit, onPacks: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(title = game?.label ?: "游戏详情", scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMiuixBlurEffect(backdrop), color = backdrop.getMiuixAppBarColor(),
            navigationIcon = { MiuixBackButton(onClick = { navigator.pop() }) })
    }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
            .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 12.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 12.dp,
                top = inner.calculateTopPadding() + 12.dp, bottom = inner.calculateBottomPadding() + 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), overscrollEffect = null) {
            if (game == null) item { Card {
                BasicComponent(title = if (state.loading) "正在读取安装记录" else "此空间未安装该游戏",
                    summary = "详情始终使用打开时的空间与包名，不随当前空间选择变化。")
                BasicComponent(title = "返回", onClick = { navigator.pop() })
            } } else {
                item { Card {
                    BasicComponent(title = "空间 ${game.userId} · ${if (game.running) "运行中" else "未运行"}", summary = game.packageName)
                    BasicComponent(title = "启动游戏", summary = "按该空间固定安装记录启动", enabled = !state.busy && !state.loading, onClick = onLaunch)
                    BasicComponent(title = "停止游戏", summary = "停止该空间中的游戏进程", enabled = !state.busy && !state.loading, onClick = onStop)
                    MiuixSwitchWidget(title = "游戏翻译", description = gtpTranslationDescription(game), checked = game.officialTranslation,
                        enabled = !state.busy && !state.loading, onCheckedChange = onTranslation)
                } }
                item { Card {
                    BasicComponent(title = "翻译包选择与顺序", summary = gtpPacksDescription(game, state), enabled = !state.busy, onClick = onPacks)
                } }
                item { Card { gtpGameInformation(game).forEach { (label, value) -> BasicComponent(title = label, summary = value) } } }
                item { Card {
                    BasicComponent(title = "卸载当前空间的游戏", summary = "仅卸载空间 ${game.userId}；需明确确认，不影响其他游戏与 microG", enabled = !state.busy, onClick = onUninstall)
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialGamePage(game: GtpGame?, state: GtpHostState, useBlur: Boolean,
    onLaunch: () -> Unit, onStop: () -> Unit, onTranslation: (Boolean) -> Unit,
    onUninstall: () -> Unit, onPacks: () -> Unit) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer, topBar = {
            LargeFlexibleTopAppBar(title = { Text(game?.label ?: "游戏详情") }, scrollBehavior = scrollBehavior,
                navigationIcon = { IconButton(onClick = { navigator.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
                modifier = Modifier.installerMaterial3BlurEffect(backdrop), colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = backdrop.getMaterial3AppBarColor(), scrolledContainerColor = backdrop.getMaterial3AppBarColor()))
        }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + safe, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (game == null) item { SegmentedColumn {
                item { BaseWidget(title = if (state.loading) "正在读取安装记录" else "此空间未安装该游戏",
                    description = "详情始终使用打开时的空间与包名，不随当前空间选择变化。", iconPlaceholder = false) }
                item { BaseWidget(title = "返回", iconPlaceholder = false, onClick = { navigator.pop() }) }
            } } else {
                item { SegmentedColumn(title = "空间 ${game.userId} · ${if (game.running) "运行中" else "未运行"}") {
                    item { BaseWidget(title = "包名", description = game.packageName, iconPlaceholder = false) }
                    item { BaseWidget(title = "启动游戏", description = "按该空间固定安装记录启动", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onLaunch) }
                    item { BaseWidget(title = "停止游戏", description = "停止该空间中的游戏进程", iconPlaceholder = false, enabled = !state.busy && !state.loading, onClick = onStop) }
                    item { SwitchWidget(title = "游戏翻译", description = gtpTranslationDescription(game), checked = game.officialTranslation,
                        iconPlaceholder = false, enabled = !state.busy && !state.loading, onCheckedChange = onTranslation) }
                } }
                item { SegmentedColumn(title = "游戏翻译包") {
                    item { BaseWidget(title = "翻译包选择与顺序", description = gtpPacksDescription(game, state), iconPlaceholder = false, enabled = !state.busy, onClick = onPacks) }
                } }
                item { SegmentedColumn(title = "真实安装记录") {
                    gtpGameInformation(game).forEach { (label, value) -> item { BaseWidget(title = label, description = value, iconPlaceholder = false) } }
                } }
                item { SegmentedColumn {
                    item { BaseWidget(title = "卸载当前空间的游戏", description = "仅卸载空间 ${game.userId}；需明确确认，不影响其他游戏与 microG",
                        iconPlaceholder = false, enabled = !state.busy, onClick = onUninstall) }
                } }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

private fun gtpTranslationDescription(game: GtpGame): String = when {
    game.packKeys.isEmpty() -> gtpNoPackSelection
    game.supported -> "已选翻译包与此安装的包名、签名及版本约束匹配；启动时继续检查引擎、build 与接口契约。开关下次启动生效，不代表已验证兼容、已翻译或已取得授权。"
    else -> "已选翻译包尚未安装或目标不匹配，暂不加载翻译。可调整选择或取回固定版本；开关选择会保留，启动时仍会复核兼容性。"
}

internal const val gtpNoPackSelection = "尚未选择翻译包。APK 不内置游戏翻译；请在“来源”页刷新“官方示例来源”，手动安装适用的翻译包后在此选择，也可使用其他来源或本地 ZIP。"

private fun gtpPacksDescription(game: GtpGame, state: GtpHostState): String =
    if (game.packKeys.isEmpty()) gtpNoPackSelection else game.packKeys.mapIndexed { index, key ->
        "${index + 1}. " + (state.artifact(key)?.let {
            "${it.name} · ${it.version}" + if (!it.installed || it.missing) "（待取回）" else ""
        } ?: "$key（待取回）")
    }.joinToString("\n")

private fun gtpGameInformation(game: GtpGame): List<Pair<String, String>> = listOf(
    "版本" to "${game.versionName} (${game.versionCode})",
    "签名 SHA-256 摘要" to game.signatures.joinToString("\n").ifEmpty { "安装记录未提供签名摘要" },
    "安装器归属" to game.installer.ifEmpty { "安装记录未声明" },
    "导入来源" to game.origin.ifEmpty { "安装记录未声明" },
    "base APK" to game.basePath.ifEmpty { "安装记录未提供" },
    "split APK 记录" to game.splitPaths.mapIndexed { index, path -> "${game.splitNames.getOrNull(index) ?: "split ${index + 1}"}\n$path" }.joinToString("\n\n").ifEmpty { "无 split 记录" },
    "虚拟 UID" to game.virtualUid.toString(),
    "数据目录" to game.dataDir.ifEmpty { "安装记录未提供" },
)

@Composable
fun GtpDirectGamePage(packageName: String, useMiuix: Boolean, useBlur: Boolean) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    val game = state.directGame(packageName)
    var packs by remember(packageName) { mutableStateOf<GtpDirectGame?>(null) }
    if (useMiuix) MiuixDirectGamePage(
        game, packageName, state, useBlur,
        onLaunch = { vm.launchDirectGame(packageName) },
        onEnabled = { vm.setDirectEnabled(packageName, it) },
        onPacks = { packs = game },
        onSync = vm::syncXposedConfig,
    ) else MaterialDirectGamePage(
        game, packageName, state, useBlur,
        onLaunch = { vm.launchDirectGame(packageName) },
        onEnabled = { vm.setDirectEnabled(packageName, it) },
        onPacks = { packs = game },
        onSync = vm::syncXposedConfig,
    )
    packs?.let { target ->
        GtpPackSelectionDialog(
            useMiuix, "direct:${target.packageName}", target.packageName, target.packKeys, state,
            onSave = { vm.selectDirectTranslationPacks(target.packageName, it); packs = null },
            onDismiss = { packs = null },
        )
    }
}

@Composable
private fun MiuixDirectGamePage(
    game: GtpDirectGame?,
    packageName: String,
    state: GtpHostState,
    useBlur: Boolean,
    onLaunch: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onPacks: () -> Unit,
    onSync: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberMiuixBlurBackdrop(useBlur)
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    MiuixScaffold(modifier = Modifier.fillMaxSize(), topBar = {
        MiuixTopAppBar(
            title = game?.label ?: "直连游戏详情",
            scrollBehavior = scrollBehavior,
            modifier = Modifier.installerMiuixBlurEffect(backdrop),
            color = backdrop.getMiuixAppBarColor(),
            navigationIcon = { MiuixBackButton(onClick = { navigator.pop() }) },
        )
    }) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)
                .scrollEndHaptic().overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = inner.calculateStartPadding(direction) + safe.calculateStartPadding(direction) + 12.dp,
                end = inner.calculateEndPadding(direction) + safe.calculateEndPadding(direction) + 12.dp,
                top = inner.calculateTopPadding() + 12.dp,
                bottom = inner.calculateBottomPadding() + 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            overscrollEffect = null,
        ) {
            if (game == null) {
                item {
                    Card {
                        BasicComponent(
                            title = if (state.loading) "正在读取宿主机安装记录" else "宿主机未安装该游戏",
                            summary = packageName,
                        )
                        BasicComponent(title = "返回", onClick = { navigator.pop() })
                    }
                }
            } else {
                item {
                    Card {
                        BasicComponent(title = "Root / Xposed 直连模式", summary = game.packageName)
                        BasicComponent(
                            title = "启动原版游戏",
                            summary = "先同步 Xposed 配置与翻译包读取授权，然后直接启动宿主机原版游戏（保留原版账号与存档）",
                            enabled = !state.busy && !state.loading,
                            onClick = onLaunch,
                        )
                        MiuixSwitchWidget(
                            title = "直连模式游戏翻译",
                            description = gtpDirectTranslationDescription(game, state),
                            checked = game.enabled,
                            enabled = !state.busy && !state.loading,
                            onCheckedChange = onEnabled,
                        )
                    }
                }
                item {
                    Card {
                        BasicComponent(
                            title = "翻译包选择与顺序",
                            summary = gtpPackKeysDescription(game.packKeys, state),
                            enabled = !state.busy,
                            onClick = onPacks,
                        )
                        BasicComponent(
                            title = "立即同步 Xposed 配置",
                            summary = if (state.xposedActive) "LSPosed 已激活 (API ${state.xposedFrameworkVersion})；请确认已在 LSPosed 作用域中勾选 ${game.packageName}"
                            else "LSPosed 未激活；请先在 LSPosed 中启用 GTP Runtime 并仅勾选 ${game.packageName}",
                            enabled = !state.busy,
                            onClick = onSync,
                        )
                    }
                }
                item {
                    Card {
                        gtpDirectGameInformation(game).forEach { (label, value) ->
                            BasicComponent(title = label, summary = value)
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun MaterialDirectGamePage(
    game: GtpDirectGame?,
    packageName: String,
    state: GtpHostState,
    useBlur: Boolean,
    onLaunch: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onPacks: () -> Unit,
    onSync: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val backdrop = rememberMaterial3BlurBackdrop(useBlur)
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(game?.label ?: "直连游戏详情") },
                scrollBehavior = scrollBehavior,
                navigationIcon = { IconButton(onClick = { navigator.pop() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
                modifier = Modifier.installerMaterial3BlurEffect(backdrop),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = backdrop.getMaterial3AppBarColor(),
                    scrolledContainerColor = backdrop.getMaterial3AppBarColor(),
                ),
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier),
            contentPadding = PaddingValues(16.dp) + inner + safe,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (game == null) {
                item {
                    SegmentedColumn {
                        item {
                            BaseWidget(
                                title = if (state.loading) "正在读取宿主机安装记录" else "宿主机未安装该游戏",
                                description = packageName,
                                iconPlaceholder = false,
                            )
                        }
                        item { BaseWidget(title = "返回", iconPlaceholder = false, onClick = { navigator.pop() }) }
                    }
                }
            } else {
                item {
                    SegmentedColumn(title = "Root / Xposed 直连模式") {
                        item { BaseWidget(title = "包名", description = game.packageName, iconPlaceholder = false) }
                        item {
                            BaseWidget(
                                title = "启动原版游戏",
                                description = "先同步 Xposed 配置与翻译包读取授权，然后直接启动宿主机原版游戏（保留原版账号与存档）",
                                iconPlaceholder = false,
                                enabled = !state.busy && !state.loading,
                                onClick = onLaunch,
                            )
                        }
                        item {
                            SwitchWidget(
                                title = "直连模式游戏翻译",
                                description = gtpDirectTranslationDescription(game, state),
                                checked = game.enabled,
                                iconPlaceholder = false,
                                enabled = !state.busy && !state.loading,
                                onCheckedChange = onEnabled,
                            )
                        }
                    }
                }
                item {
                    SegmentedColumn(title = "翻译包与 LSPosed 同步") {
                        item {
                            BaseWidget(
                                title = "翻译包选择与顺序",
                                description = gtpPackKeysDescription(game.packKeys, state),
                                iconPlaceholder = false,
                                enabled = !state.busy,
                                onClick = onPacks,
                            )
                        }
                        item {
                            BaseWidget(
                                title = "立即同步 Xposed 配置",
                                description = if (state.xposedActive) "LSPosed 已激活 (API ${state.xposedFrameworkVersion})；请确认已在 LSPosed 作用域中勾选 ${game.packageName}"
                                else "LSPosed 未激活；请先在 LSPosed 中启用 GTP Runtime 并仅勾选 ${game.packageName}",
                                iconPlaceholder = false,
                                enabled = !state.busy,
                                onClick = onSync,
                            )
                        }
                    }
                }
                item {
                    SegmentedColumn(title = "宿主机安装信息") {
                        gtpDirectGameInformation(game).forEach { (label, value) ->
                            item { BaseWidget(title = label, description = value, iconPlaceholder = false) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

private fun gtpDirectTranslationDescription(game: GtpDirectGame, state: GtpHostState): String = when {
    game.packKeys.isEmpty() -> gtpNoPackSelection
    !state.xposedActive -> "已选翻译包已保存；请在 LSPosed 中启用 GTP Runtime 模块并勾选 ${game.packageName} 后重启游戏生效。"
    game.supported -> "已选翻译包与宿主机原版安装的包名、签名及版本约束匹配；重启游戏时由 LSPosed 注入独立引擎 libgtp_engine.so。"
    else -> "已选翻译包尚未安装或与当前宿主机安装不匹配，暂不加载翻译。"
}

private fun gtpPackKeysDescription(packKeys: List<String>, state: GtpHostState): String =
    if (packKeys.isEmpty()) gtpNoPackSelection else packKeys.mapIndexed { index, key ->
        "${index + 1}. " + (state.artifact(key)?.let {
            "${it.name} · ${it.version}" + if (!it.installed || it.missing) "（待取回）" else ""
        } ?: "$key（待取回）")
    }.joinToString("\n")

private fun gtpDirectGameInformation(game: GtpDirectGame): List<Pair<String, String>> = listOf(
    "版本" to "${game.versionName} (${game.versionCode})",
    "签名 SHA-256 摘要" to game.signatures.joinToString("\n").ifEmpty { "系统未返回签名摘要" },
    "base APK" to game.basePath.ifEmpty { "系统未返回路径" },
    "split APK 记录" to game.splitPaths.joinToString("\n\n").ifEmpty { "无 split APK" },
)
