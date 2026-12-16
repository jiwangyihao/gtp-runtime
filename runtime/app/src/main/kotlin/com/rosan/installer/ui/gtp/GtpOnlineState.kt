// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import io.github.community.gtp.runtime.GtpPackStore
import java.net.URI

/** One active download is shared by the extensions page across configuration changes. */
data class GtpTransfer(
    val key: String,
    val received: Long = 0,
    val total: Long = 0,
    val verifying: Boolean = false,
    val cancelling: Boolean = false,
)

data class GtpOnlineState(
    val sourceId: String = "",
    val mirrorPrefix: String = "",
    val refreshing: Boolean = false,
    val progress: GtpTransfer? = null,
    val notice: String = "",
    val error: String = "",
)

internal enum class GtpOnlineStatus { INSTALLED, UPDATE, AVAILABLE }

internal fun gtpOnlineSource(state: GtpHostState, online: GtpOnlineState): GtpSource? =
    state.sources.firstOrNull { source ->
        source.enabled && !source.requiresUrl && source.url.isNotBlank() &&
            if (online.sourceId.isEmpty()) source.url == GtpPackStore.OFFICIAL_INDEX else source.id == online.sourceId
    }

// Never use the name advertised by a community index to identify an official source.
internal fun gtpSourceTitle(source: GtpSource): String =
    if (source.url == GtpPackStore.OFFICIAL_INDEX) "官方来源"
    else "社区来源 · ${URI(source.url).host}"

internal fun gtpOnlineStatus(artifact: GtpArtifact, installed: List<GtpArtifact>): GtpOnlineStatus {
    var older = false
    var newerOrUnknown = false
    for (pin in installed) {
        if (pin.type != artifact.type || pin.id != artifact.id || pin.targets != artifact.targets ||
            pin.validationError.isNotEmpty() || pin.missing) continue
        if (pin.version == artifact.version && pin.sha256 == artifact.sha256) return GtpOnlineStatus.INSTALLED
        if (isNewer(artifact.version, pin.version)) older = true else newerOrUnknown = true
    }
    return if (older && !newerOrUnknown) GtpOnlineStatus.UPDATE else GtpOnlineStatus.AVAILABLE
}

// Pack versions may be opaque. Only a strictly greater dotted numeric version is an update.
private fun isNewer(candidate: String, current: String): Boolean {
    val a = candidate.split('.')
    val b = current.split('.')
    if (a.any { it.isEmpty() || !it.all { c -> c in '0'..'9' } } ||
        b.any { it.isEmpty() || !it.all { c -> c in '0'..'9' } }) return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val left = a.getOrNull(i).orEmpty().trimStart('0')
        val right = b.getOrNull(i).orEmpty().trimStart('0')
        if (left.length != right.length) return left.length > right.length
        if (left != right) return left > right
    }
    return false
}
