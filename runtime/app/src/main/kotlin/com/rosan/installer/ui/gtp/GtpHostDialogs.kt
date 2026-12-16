// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rosan.installer.ui.page.main.widget.setting.BaseWidget
import com.rosan.installer.ui.page.miuix.widgets.MiuixCheckboxWidget
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.basic.TextField as MiuixTextField
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun GtpHostDialogs(useMiuix: Boolean) {
    val vm = LocalGtpHostViewModel.current
    val state by vm.state.collectAsStateWithLifecycle()
    // A failed initial load must remain readable; never accept consent while loading.
    when {
        state.error != null || state.message != null -> GtpNoticeDialog(
            useMiuix, state.error?.let { "操作未完成" } ?: "操作结果",
            state.error ?: state.message.orEmpty(), vm::clearNotice,
        )
        !state.loading && !state.consentAccepted -> GtpConsentDialog(useMiuix, state.busy, vm::acceptConsent)
        state.artifactImportPreview != null -> GtpArtifactInstallDialog(
            useMiuix, state.artifactImportPreview!!, state.busy, vm::confirmArtifactImport, vm::dismissArtifactImport,
        )
        state.restorePreview != null -> GtpRestoreDialog(
            useMiuix, state.restorePreview!!, state.busy, vm::confirmRestore, vm::dismissRestore,
        )
    }
}

@Composable
private fun GtpConsentDialog(useMiuix: Boolean, busy: Boolean, onAccept: () -> Unit) {
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    val text = "GTP 是独立的游戏运行与社区扩展项目，界面沿用 InstallerX Revived 和 Miuix。\n\n" +
        "仅导入你有权使用的游戏与制品，并自行承担模块启用、来源信任与数据风险。模块可以携带 DEX、native 或脚本；平台未提供独立脚本引擎。作用域仅决定加载路由，同 UID 或进程不构成安全隔离。\n\n" +
        "当前固定支持范围为 Android 16 / arm64。D3 验证没有证明许可、账号、ownership 或 Integrity；游戏翻译开关也不代表已经翻译、登录或取得授权。APK 不内置游戏翻译，翻译包需要手动安装和选择。\n\n" +
        "恢复配置不会自动下载缺失制品或启用模块；待恢复作用域需要再次确认。现有存档、包和证书不应被重置。"
    if (useMiuix) {
        WindowDialog(show = true, title = "首次使用责任说明", onDismissRequest = null) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    MiuixText(text)
                    MiuixCheckboxWidget(title = "我已阅读并理解以上责任", checked = acknowledged,
                        enabled = !busy, onCheckedChange = { acknowledged = it })
                }
                Spacer(Modifier.height(16.dp))
                MiuixTextButton(text = "接受并继续", modifier = Modifier.fillMaxWidth(),
                    enabled = acknowledged && !busy, colors = ButtonDefaults.textButtonColorsPrimary(), onClick = onAccept)
            }
        }
    } else {
        AlertDialog(onDismissRequest = {}, title = { Text("首次使用责任说明") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(text)
                BaseWidget(title = "我已阅读并理解以上责任", iconPlaceholder = false, enabled = !busy,
                    onClick = { acknowledged = !acknowledged }, trailingContent = {
                        Checkbox(checked = acknowledged, enabled = !busy, onCheckedChange = { acknowledged = it })
                    })
            }
        }, confirmButton = {
            TextButton(onClick = onAccept, enabled = acknowledged && !busy, modifier = Modifier.fillMaxWidth()) { Text("接受并继续") }
        })
    }
}

@Composable
internal fun GtpNoticeDialog(useMiuix: Boolean, title: String, text: String, onDismiss: () -> Unit) {
    if (useMiuix) {
        WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                MiuixText(text, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                Spacer(Modifier.height(16.dp))
                MiuixTextButton(text = "关闭", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
            Text(text, modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()))
        }, confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("关闭") } })
    }
}

@Composable
private fun GtpRestoreDialog(useMiuix: Boolean, preview: GtpRestorePreview, busy: Boolean,
    onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val text = buildString {
        append(preview.summary)
        append("\n\n恢复 v2 配置仅应用显示偏好、来源、固定 pin 与有序翻译包选择，不导入游戏存档、不下载缺失制品、不自动安装最新版，也不会启用模块。旧 v1 配置会迁移；待恢复作用域仍需逐个确认。")
        if (preview.conflicts.isNotEmpty()) append("\n\n冲突与提醒：\n" + preview.conflicts.joinToString("\n"))
        append("\n\n配置预览：\n" + preview.content)
    }
    GtpActionConfirmationDialog(useMiuix, "v2 配置恢复预览", text, "确认恢复", busy, onConfirm, onDismiss)
}

/** Business confirmations only: controls are native in each style, never a substitute page shell. */
@Composable
internal fun GtpActionConfirmationDialog(useMiuix: Boolean, title: String, text: String,
    confirmText: String, busy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    if (useMiuix) {
        WindowDialog(show = true, title = title, onDismissRequest = if (busy) null else onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                MiuixText(text, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", modifier = Modifier.weight(1f), enabled = !busy, onClick = onDismiss)
                    MiuixTextButton(text = confirmText, modifier = Modifier.weight(1f), enabled = !busy,
                        colors = ButtonDefaults.textButtonColorsPrimary(), onClick = onConfirm)
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(title) }, text = {
            Text(text, modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()))
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = onConfirm, enabled = !busy, modifier = Modifier.weight(1f)) { Text(confirmText) }
            }
        })
    }
}

@Composable
internal fun GtpSourceUrlDialog(useMiuix: Boolean, source: GtpSource?, busy: Boolean,
    onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var url by rememberSaveable(source?.id) { mutableStateOf("") }
    val title = if (source == null) "新增 HTTPS 来源" else "补填来源地址"
    val description = if (source == null) "填写完整 HTTPS 索引地址。来源由你自行信任，不设官方白名单。" else
        "保留来源 ID：${source.id}。补填后仍保持停用；不会自动联网，请另行启用和刷新。"
    val privacy = "带查询参数或用户名凭据的地址不会写入诊断与备份；页面概览会遮掩这些内容。"
    if (useMiuix) {
        WindowDialog(show = true, title = title, onDismissRequest = if (busy) null else onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MiuixText(description)
                    MiuixTextField(value = url, onValueChange = { url = it }, label = "完整 HTTPS 地址", enabled = !busy, modifier = Modifier.fillMaxWidth())
                    MiuixText(privacy)
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", enabled = !busy, modifier = Modifier.weight(1f), onClick = onDismiss)
                    MiuixTextButton(text = "保存", enabled = !busy && url.isNotBlank(), modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(), onClick = { onSave(url.trim()) })
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(title) }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(description)
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("完整 HTTPS 地址") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Text(privacy)
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = { onSave(url.trim()) }, enabled = !busy && url.isNotBlank(), modifier = Modifier.weight(1f)) { Text("保存") }
            }
        })
    }
}

@Composable
internal fun GtpDeviceImportDialog(useMiuix: Boolean, userId: Int, state: GtpHostState,
    onReload: () -> Unit, onImport: (String, Int) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable(userId) { mutableStateOf("") }
    var selected by rememberSaveable(userId) { mutableStateOf<String?>(null) }
    val apps = state.deviceApps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val status = when {
        state.deviceAppsLoading -> "正在读取设备已安装应用…"
        !state.deviceAppsLoaded -> "尚未成功读取设备应用。可重试，失败详情将显示在操作结果中。"
        state.deviceApps.isEmpty() -> "未发现可导入的设备应用。"
        apps.isEmpty() -> "没有匹配的设备应用。"
        else -> "选择应用后导入空间 $userId；将读取真实 base / split。"
    }
    val enabled = !state.busy && !state.deviceAppsLoading && state.deviceAppsLoaded &&
        state.deviceApps.any { it.packageName == selected }
    if (useMiuix) {
        WindowDialog(show = true, title = "从设备导入 · 空间 $userId", onDismissRequest = onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    MiuixTextField(value = query, onValueChange = { query = it }, label = "搜索名称或包名", modifier = Modifier.fillMaxWidth())
                    MiuixText(status, modifier = Modifier.padding(vertical = 12.dp))
                    MiuixTextButton(text = "重新读取", enabled = !state.busy, onClick = onReload)
                    apps.forEach { app ->
                        MiuixCheckboxWidget(title = app.label, description = "${app.versionName} · ${app.splitCount} 个 split\n${app.packageName}",
                            enabled = !state.busy && state.deviceAppsLoaded, checked = selected == app.packageName,
                            onCheckedChange = { selected = if (it) app.packageName else null })
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
                    MiuixTextButton(text = "导入", enabled = enabled, modifier = Modifier.weight(1f), onClick = { selected?.let { onImport(it, userId) } })
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text("从设备导入 · 空间 $userId") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("搜索名称或包名") }, modifier = Modifier.fillMaxWidth())
                Text(status, modifier = Modifier.padding(vertical = 12.dp))
                TextButton(onClick = onReload, enabled = !state.busy) { Text("重新读取") }
                apps.forEach { app ->
                    BaseWidget(title = app.label, description = "${app.versionName} · ${app.splitCount} 个 split\n${app.packageName}", iconPlaceholder = false,
                        enabled = !state.busy && state.deviceAppsLoaded, onClick = { selected = if (selected == app.packageName) null else app.packageName },
                        trailingContent = { Checkbox(checked = selected == app.packageName, enabled = !state.busy,
                            onCheckedChange = { selected = if (it) app.packageName else null }) })
                }
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = { selected?.let { onImport(it, userId) } }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("导入") }
            }
        })
    }
}

@Composable
internal fun GtpDirectAppPickerDialog(useMiuix: Boolean, state: GtpHostState,
    onReload: () -> Unit, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val apps = state.deviceApps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    val status = when {
        state.deviceAppsLoading -> "正在读取宿主机已安装应用…"
        !state.deviceAppsLoaded -> "尚未成功读取宿主机应用，可点击下方按钮重试。"
        state.deviceApps.isEmpty() -> "未发现可配置的宿主机应用。"
        apps.isEmpty() -> "没有匹配的宿主机应用。"
        else -> "选择宿主机已安装游戏进行 Root / Xposed 直连翻译配置（不复制 APK，直接使用原版安装与存档）。"
    }
    val enabled = !state.busy && !state.deviceAppsLoading && state.deviceAppsLoaded &&
        state.deviceApps.any { it.packageName == selected }
    if (useMiuix) {
        WindowDialog(show = true, title = "选择宿主机游戏（直连模式）", onDismissRequest = onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    MiuixTextField(value = query, onValueChange = { query = it }, label = "搜索名称或包名", modifier = Modifier.fillMaxWidth())
                    MiuixText(status, modifier = Modifier.padding(vertical = 12.dp))
                    MiuixTextButton(text = "重新读取", enabled = !state.busy, onClick = onReload)
                    apps.forEach { app ->
                        MiuixCheckboxWidget(title = app.label, description = "${app.versionName} · ${app.splitCount} 个 split\n${app.packageName}",
                            enabled = !state.busy && state.deviceAppsLoaded, checked = selected == app.packageName,
                            onCheckedChange = { selected = if (it) app.packageName else null })
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
                    MiuixTextButton(text = "配置", enabled = enabled, modifier = Modifier.weight(1f), onClick = { selected?.let(onPick) })
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text("选择宿主机游戏（直连模式）") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("搜索名称或包名") }, modifier = Modifier.fillMaxWidth())
                Text(status, modifier = Modifier.padding(vertical = 12.dp))
                TextButton(onClick = onReload, enabled = !state.busy) { Text("重新读取") }
                apps.forEach { app ->
                    BaseWidget(title = app.label, description = "${app.versionName} · ${app.splitCount} 个 split\n${app.packageName}", iconPlaceholder = false,
                        enabled = !state.busy && state.deviceAppsLoaded, onClick = { selected = if (selected == app.packageName) null else app.packageName },
                        trailingContent = { Checkbox(checked = selected == app.packageName, enabled = !state.busy,
                            onCheckedChange = { selected = if (it) app.packageName else null }) })
                }
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = { selected?.let(onPick) }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("配置") }
            }
        })
    }
}

@Composable
internal fun GtpPackSelectionDialog(useMiuix: Boolean, game: GtpGame, state: GtpHostState,
    onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    GtpPackSelectionDialog(useMiuix, game.scopeKey, game.packageName, game.packKeys, state, onSave, onDismiss)
}

@Composable
internal fun GtpPackSelectionDialog(useMiuix: Boolean, selectionId: String, packageName: String,
    currentPackKeys: List<String>, state: GtpHostState,
    onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val available = state.installed.filter {
        it.type == "translation-pack" && packageName in it.targets && !it.missing && it.validationError.isEmpty()
    }
    var selected by rememberSaveable(selectionId, currentPackKeys) { mutableStateOf(currentPackKeys) }
    val additions = available.filterNot { it.key in selected }
    val explanation = "翻译包按下方顺序、再按包内规则顺序应用；空选择表示不加载任何翻译。这里只列出已安装且包名匹配的候选，保存和启动时仍会复核签名、版本、build 与引擎契约。推荐模块不会自动安装或启用。"
    fun remove(key: String) { selected = selected.filterNot { it == key } }
    fun move(index: Int, direction: Int) {
        val target = index + direction
        if (index in selected.indices && target in selected.indices) {
            selected = selected.toMutableList().apply { add(target, removeAt(index)) }
        }
    }
    val save = { onSave(selected.toList()) }
    if (useMiuix) {
        WindowDialog(show = true, title = "翻译包选择与顺序", onDismissRequest = onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    MiuixText(explanation)
                    if (selected.isEmpty()) MiuixText(gtpNoPackSelection)
                    selected.forEachIndexed { index, key ->
                        val artifact = state.artifact(key)
                        MiuixText("${index + 1}. ${artifact?.name ?: "待取回翻译包"}")
                        MiuixText(artifact?.let(::gtpArtifactListSummary) ?: "$key\n固定 pin 待取回，暂不加载。")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiuixTextButton(text = "上移", enabled = !state.busy && index > 0, modifier = Modifier.weight(1f), onClick = { move(index, -1) })
                            MiuixTextButton(text = "下移", enabled = !state.busy && index < selected.lastIndex, modifier = Modifier.weight(1f), onClick = { move(index, 1) })
                            MiuixTextButton(text = "移除", enabled = !state.busy, modifier = Modifier.weight(1f), onClick = { remove(key) })
                        }
                    }
                    MiuixText("添加已安装翻译包")
                    if (additions.isEmpty()) MiuixText("没有其他已安装的匹配候选。可到来源页刷新并安装，或导入本地翻译包 ZIP。")
                    additions.forEach { artifact ->
                        MiuixText(artifact.name)
                        MiuixText(gtpArtifactListSummary(artifact))
                        MiuixTextButton(text = "添加", enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                            onClick = { selected = selected + artifact.key })
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
                    MiuixTextButton(text = "保存", enabled = !state.busy, modifier = Modifier.weight(1f), onClick = save)
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text("翻译包选择与顺序") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(explanation)
                if (selected.isEmpty()) Text(gtpNoPackSelection)
                selected.forEachIndexed { index, key ->
                    val artifact = state.artifact(key)
                    Text("${index + 1}. ${artifact?.name ?: "待取回翻译包"}")
                    Text(artifact?.let(::gtpArtifactListSummary) ?: "$key\n固定 pin 待取回，暂不加载。")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { move(index, -1) }, enabled = !state.busy && index > 0, modifier = Modifier.weight(1f)) { Text("上移") }
                        TextButton(onClick = { move(index, 1) }, enabled = !state.busy && index < selected.lastIndex, modifier = Modifier.weight(1f)) { Text("下移") }
                        TextButton(onClick = { remove(key) }, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text("移除") }
                    }
                }
                Text("添加已安装翻译包")
                if (additions.isEmpty()) Text("没有其他已安装的匹配候选。可到来源页刷新并安装，或导入本地翻译包 ZIP。")
                additions.forEach { artifact ->
                    Text(artifact.name)
                    Text(gtpArtifactListSummary(artifact))
                    TextButton(onClick = { selected = selected + artifact.key }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("添加") }
                }
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = save, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text("保存") }
            }
        })
    }
}

@Composable
internal fun GtpArtifactInstallDialog(useMiuix: Boolean, artifact: GtpArtifact, busy: Boolean,
    onConfirm: () -> Unit, onDismiss: () -> Unit) {
    GtpActionConfirmationDialog(useMiuix, "安装 ${artifact.name}",
        gtpArtifactIdentity(artifact) + "\n" +
            gtpArtifactInformation(artifact).joinToString("\n") { (label, value) -> "$label：$value" } +
            "\n\n仅安装此来源的固定版本与摘要；不会自动选择翻译包、安装推荐模块或启用模块。翻译包需到游戏页选择，模块需单独确认作用域并启用。",
        "确认安装", busy, onConfirm, onDismiss)
}

@Composable
internal fun GtpModuleScopeDialog(useMiuix: Boolean, artifact: GtpArtifact, state: GtpHostState,
    restorePending: Boolean, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var selected by rememberSaveable(artifact.key, restorePending) {
        mutableStateOf((if (restorePending) artifact.pendingScope else artifact.scope).orEmpty())
    }
    val keys = (state.games.map { it.scopeKey } + selected).distinct()
    val description = if (restorePending) "此操作明确确认待恢复作用域（包括空集合）。不会开启模块；启用仍需单独选择。" else
        "跨全部真实空间选择游戏。空作用域不加载；同 UID / 进程不构成安全隔离。下一次 guest 启动生效。"
    if (useMiuix) {
        WindowDialog(show = true, title = if (restorePending) "确认待恢复作用域" else "模块作用域", onDismissRequest = onDismiss) {
            Column(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    MiuixText(description)
                    if (keys.isEmpty()) MiuixText("没有已安装的游戏。可保存空作用域，不会加载模块。")
                    keys.forEach { key ->
                        val game = state.games.firstOrNull { it.scopeKey == key }
                        MiuixCheckboxWidget(title = game?.let { "空间 ${it.userId} · ${it.label}" } ?: "游戏待恢复",
                            description = game?.packageName ?: key, checked = key in selected,
                            enabled = game != null || key in selected,
                            onCheckedChange = { selected = if (it) selected + key else selected.filterNot { item -> item == key } })
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiuixTextButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
                    MiuixTextButton(text = "确认作用域", enabled = !state.busy, modifier = Modifier.weight(1f), onClick = { onSave(selected.toList()) })
                }
            }
        }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(if (restorePending) "确认待恢复作用域" else "模块作用域") }, text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(description)
                if (keys.isEmpty()) Text("没有已安装的游戏。可保存空作用域，不会加载模块。")
                keys.forEach { key ->
                    val game = state.games.firstOrNull { it.scopeKey == key }
                    BaseWidget(title = game?.let { "空间 ${it.userId} · ${it.label}" } ?: "游戏待恢复", description = game?.packageName ?: key,
                        iconPlaceholder = false, enabled = game != null || key in selected,
                        onClick = { selected = if (key in selected) selected.filterNot { it == key } else selected + key },
                        trailingContent = { Checkbox(checked = key in selected, enabled = game != null || key in selected,
                            onCheckedChange = { selected = if (it) selected + key else selected.filterNot { item -> item == key } }) })
                }
            }
        }, confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                TextButton(onClick = { onSave(selected.toList()) }, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text("确认作用域") }
            }
        })
    }
}

internal fun gtpArtifactIdentity(artifact: GtpArtifact): String =
    "${artifact.id} · ${artifact.version}\n来源：${artifact.sourceName} (${artifact.sourceId})\nSHA-256：${artifact.sha256}" +
        when {
            artifact.validationError.isNotEmpty() -> "\n校验失败：${artifact.validationError}"
            artifact.missing -> "\n待取回（并未安装）"
            else -> ""
        }
