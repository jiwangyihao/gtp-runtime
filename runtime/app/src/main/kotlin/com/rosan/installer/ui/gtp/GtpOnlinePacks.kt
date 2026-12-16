// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rosan.installer.ui.navigation.LocalNavigator
import com.rosan.installer.ui.navigation.Route
import com.rosan.installer.ui.page.main.widget.setting.DropDownMenuWidget
import com.rosan.installer.ui.page.miuix.widgets.ProgressButton
import com.rosan.installer.ui.page.miuix.widgets.ProgressButtonDefaults
import io.github.community.gtp.runtime.GtpPackStore
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.basic.TextField as MiuixTextField
import top.yukonga.miuix.kmp.preference.WindowSpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

internal fun LazyGridScope.gtpOnlinePacks(
    useMiuix: Boolean, state: GtpHostState, online: GtpOnlineState, source: GtpSource?,
    packs: List<GtpArtifact>, filtered: Boolean,
) {
    val enabled = state.consentAccepted && !state.loading && !state.busy && !online.refreshing && online.progress == null
    val mirrorCache = source?.name?.startsWith("[镜像索引] ") == true && online.mirrorPrefix.isEmpty()
    item(key = "online-header", span = { GridItemSpan(maxLineSpan) }) {
        val vm = LocalGtpHostViewModel.current
        var configure by remember { mutableStateOf(false) }
        PackCard(useMiuix) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PackText(useMiuix, "在线译包", PackStyle.TITLE)
                    val title = when {
                        state.loading -> "正在读取来源…"
                        source == null -> "请选择已启用的来源，或恢复官方来源"
                        mirrorCache -> "当前为镜像缓存，请刷新直连索引"
                        else -> gtpSourceTitle(source)
                    }
                    PackText(useMiuix, title + if (online.mirrorPrefix.isNotBlank()) " · 已启用镜像" else "", PackStyle.ACCENT)
                }
                PackButton(useMiuix, if (online.refreshing) "刷新中…" else "刷新", enabled && source != null,
                    primary = true, onClick = { vm.refreshOnlinePacks() })
            }
            PackButton(useMiuix, "切换 / 添加来源 · 设置镜像", enabled, Modifier.fillMaxWidth()) { configure = true }
            when {
                online.error.isNotBlank() -> PackText(useMiuix, displayLine(online.error), PackStyle.ERROR, maxLines = 4)
                online.notice.isNotBlank() -> PackText(useMiuix, displayLine(online.notice), PackStyle.ACCENT, maxLines = 3)
                source != null && packs.isEmpty() && !online.refreshing && !state.loading ->
                    PackText(useMiuix, if (filtered) "暂无匹配的在线译包" else "此来源暂无译包，请刷新或切换来源。")
            }
            val transfer = online.progress
            if (transfer != null && remember(packs, transfer.key) { packs.none { it.key == transfer.key } }) {
                TransferActions(useMiuix, transfer)
            }
        }
        if (configure) SourceDialog(useMiuix, state.sources, source, online.mirrorPrefix, enabled,
            onSave = { id, url, mirror -> vm.configureOnlineSource(id, url, mirror); configure = false },
            onDismiss = { configure = false })
    }
    items(packs, key = { "online:${it.key}" }, span = { GridItemSpan(if (packs.size == 1) maxLineSpan else 1) }) { pack ->
        val status = remember(pack, state.installed) { gtpOnlineStatus(pack, state.installed) }
        OnlinePackCard(useMiuix, pack, status, enabled && !mirrorCache, online.progress?.takeIf { it.key == pack.key })
    }
}

private val address = Regex("""(?i)https?://\S+""")
private fun displayLine(text: String): String = address.replace(text.take(400), "[地址已隐藏]").trim()

@Composable
private fun OnlinePackCard(useMiuix: Boolean, pack: GtpArtifact, status: GtpOnlineStatus, enabled: Boolean, transfer: GtpTransfer?) {
    val vm = LocalGtpHostViewModel.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val label = when (status) {
        GtpOnlineStatus.INSTALLED -> "已安装"
        GtpOnlineStatus.UPDATE -> "可更新"
        GtpOnlineStatus.AVAILABLE -> "未安装"
    }
    val details: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "查看译包详情") { navigator.push(Route.Artifact(pack.key)) },
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PackText(useMiuix, displayLine(pack.name.ifBlank { pack.id }), PackStyle.TITLE)
            val size = if (pack.byteLength > 0) " · ${Formatter.formatFileSize(context, pack.byteLength)}" else ""
            PackText(useMiuix, "$label · 版本 ${displayLine(pack.version)}$size", PackStyle.ACCENT)
            PackText(useMiuix, displayLine(pack.description).ifBlank { "来源未提供简介" }, maxLines = 3)
            val targets = pack.targets.joinToString("、", limit = 3, truncated = "…") { displayLine(it) }
            val version = displayLine(pack.targetVersion)
            PackText(useMiuix, "适用游戏：${targets.ifBlank { "未标注" }}${if (version.isEmpty()) "" else " · $version"}")
        }
    }
    val actions: @Composable () -> Unit = {
        if (transfer != null) TransferActions(useMiuix, transfer, pack.byteLength)
        else {
            val action = when (status) {
                GtpOnlineStatus.INSTALLED -> "重新下载校验"
                GtpOnlineStatus.UPDATE -> "更新"
                GtpOnlineStatus.AVAILABLE -> "下载并安装"
            }
            PackButton(useMiuix, action, enabled, Modifier.fillMaxWidth(), primary = status != GtpOnlineStatus.INSTALLED) {
                vm.downloadTranslation(pack.key)
            }
        }
    }
    PackCard(useMiuix) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 640.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.weight(1f)) { details() }
                    Column(Modifier.width(230.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { actions() }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                details()
                actions()
            }
        }
    }
}

@Composable
private fun TransferActions(useMiuix: Boolean, transfer: GtpTransfer, expected: Long = 0) {
    val vm = LocalGtpHostViewModel.current
    val context = LocalContext.current
    val total = transfer.total.takeIf { it > 0 } ?: expected
    val fraction = if (total > 0) (transfer.received.toDouble() / total).coerceIn(0.0, 1.0) else 0.0
    val received = Formatter.formatFileSize(context, transfer.received)
    val amount = if (total > 0) "${(fraction * 100).toInt()}% · $received / ${Formatter.formatFileSize(context, total)}" else received
    val phase = when {
        transfer.verifying -> "正在校验并安装"
        transfer.cancelling -> "正在取消"
        else -> "正在下载"
    }
    PackText(useMiuix, "$phase · $amount", PackStyle.ACCENT)
    val cancellable = !transfer.verifying && !transfer.cancelling
    val button = if (cancellable) "取消下载" else "$phase…"
    val cancel = { vm.cancelTranslationDownload() }
    if (useMiuix) {
        ProgressButton(progress = fraction.toFloat(), enabled = cancellable, onClick = cancel, modifier = Modifier.fillMaxWidth(),
            colors = ProgressButtonDefaults.progressButtonColors(progressColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.25f))) {
            MiuixText(button, color = MiuixTheme.colorScheme.onSurface)
        }
    } else {
        if (total > 0) LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        FilledTonalButton(onClick = cancel, enabled = cancellable, modifier = Modifier.fillMaxWidth()) { Text(button) }
    }
}

@Composable
private fun SourceDialog(
    useMiuix: Boolean, sources: List<GtpSource>, source: GtpSource?, mirrorPrefix: String, enabled: Boolean,
    onSave: (String, String, String) -> Unit, onDismiss: () -> Unit,
) {
    val active = remember(sources) { sources.filter { it.enabled && !it.requiresUrl } }
    val official = remember(sources) { sources.firstOrNull { it.url == GtpPackStore.OFFICIAL_INDEX } }
    val labels = remember(active, official) {
        buildList {
            active.forEach { add(if (it.url == GtpPackStore.OFFICIAL_INDEX) "官方来源" else gtpSourceTitle(it).take(48)) }
            if (official == null) add("官方来源（恢复并启用）")
            add("添加自定义 HTTPS 来源")
        }
    }
    var choice by remember(active, official, source?.id) { mutableIntStateOf(active.indexOfFirst { it.id == source?.id }.coerceAtLeast(0)) }
    val adding = choice == labels.lastIndex
    val restoring = official == null && choice == active.size
    val selected = active.getOrNull(choice)
    var url by remember { mutableStateOf("") }
    var editMirror by remember { mutableStateOf(mirrorPrefix.isBlank()) }
    var mirror by remember { mutableStateOf("") }
    val body: @Composable () -> Unit = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (useMiuix) WindowSpinnerPreference(title = "选择来源", items = labels.map { DropdownItem(it) },
                selectedIndex = choice, onSelectedIndexChange = { choice = it })
            else DropDownMenuWidget(title = "选择来源", description = labels[choice], choice = choice, data = labels, onChoiceChange = { choice = it })
            if (official != null && (!official.enabled || official.requiresUrl)) {
                PackText(useMiuix, "官方来源已停用。如需使用，请先在来源页启用。", maxLines = 3)
            }
            if (adding) {
                UrlField(useMiuix, "HTTPS 索引地址", url) { url = it }
                PackText(useMiuix, "仅添加可信来源，例如 https://example.org/index.json", maxLines = 3)
            }
            if (editMirror) {
                UrlField(useMiuix, "HTTPS 镜像前缀（可选）", mirror) { mirror = it }
                PackText(useMiuix, "如 https://mirror.example/，留空直连。仅使用你信任的镜像，镜像可看到原始地址。", maxLines = 4)
            } else {
                PackButton(useMiuix, "已启用镜像 · 更换或关闭", enabled, Modifier.fillMaxWidth()) { editMirror = true }
            }
        }
    }
    val actions: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PackButton(useMiuix, "取消", true, Modifier.weight(1f), onClick = onDismiss)
            PackButton(useMiuix, if (restoring) "恢复并启用" else "保存",
                enabled && (!adding || url.isNotBlank()), Modifier.weight(1f), primary = true) {
                val newUrl = when {
                    adding -> url.trim()
                    restoring -> GtpPackStore.OFFICIAL_INDEX
                    else -> ""
                }
                onSave(selected?.id.orEmpty(), newUrl, if (editMirror) mirror.trim() else mirrorPrefix)
            }
        }
    }
    if (useMiuix) WindowDialog(show = true, title = "来源与镜像", onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f, fill = false)) { body() }
            actions()
        }
    } else AlertDialog(onDismissRequest = onDismiss, title = { Text("来源与镜像") }, text = body, confirmButton = actions)
}

@Composable
private fun UrlField(useMiuix: Boolean, label: String, value: String, onChange: (String) -> Unit) {
    if (useMiuix) MiuixTextField(value = value, onValueChange = onChange, label = label, singleLine = true, modifier = Modifier.fillMaxWidth())
    else OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PackCard(useMiuix: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val body = @Composable { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
    if (useMiuix) Card { body() } else ElevatedCard(Modifier.fillMaxWidth()) { body() }
}

@Composable
private fun PackButton(useMiuix: Boolean, text: String, enabled: Boolean, modifier: Modifier = Modifier,
    primary: Boolean = false, onClick: () -> Unit) {
    when {
        useMiuix && primary -> MiuixTextButton(text = text, modifier = modifier, enabled = enabled, onClick = onClick,
            colors = ButtonDefaults.textButtonColorsPrimary())
        useMiuix -> MiuixTextButton(text = text, modifier = modifier, enabled = enabled, onClick = onClick)
        primary -> Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
        else -> FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
    }
}

private enum class PackStyle { TITLE, DETAIL, ACCENT, ERROR }

@Composable
private fun PackText(useMiuix: Boolean, text: String, style: PackStyle = PackStyle.DETAIL, maxLines: Int = 2) {
    if (useMiuix) {
        val colors = MiuixTheme.colorScheme
        val color = when (style) {
            PackStyle.TITLE -> colors.onSurface
            PackStyle.DETAIL -> colors.onSurfaceVariantSummary
            PackStyle.ACCENT -> colors.primary
            PackStyle.ERROR -> colors.error
        }
        MiuixText(text, color = color, style = if (style == PackStyle.TITLE) MiuixTheme.textStyles.title3 else MiuixTheme.textStyles.subtitle,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    } else {
        val colors = MaterialTheme.colorScheme
        val color = when (style) {
            PackStyle.TITLE -> colors.onSurface
            PackStyle.DETAIL -> colors.onSurfaceVariant
            PackStyle.ACCENT -> colors.primary
            PackStyle.ERROR -> colors.error
        }
        Text(text, color = color, style = if (style == PackStyle.TITLE) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}
