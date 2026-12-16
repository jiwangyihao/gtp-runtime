// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import io.github.community.gtp.runtime.GtpPackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GtpOnlineStateTest {
    private val offer = GtpArtifact("net", "game.zh", "translation-pack", "中文", "2026.12.16.5",
        "official", "official", "a".repeat(64), targets = listOf("org.example.game"))
    private val local = offer.copy(key = "local", sourceId = "local-123", installed = true)
    private val older = local.copy(version = "2026.12.14.4", sha256 = "b".repeat(64))

    @Test fun exactLocalInstallWinsEvenWithOlderVersionsRetained() {
        assertEquals(GtpOnlineStatus.INSTALLED, gtpOnlineStatus(offer, listOf(older, local)))
        assertEquals(GtpOnlineStatus.UPDATE, gtpOnlineStatus(offer, listOf(older)))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, emptyList()))
    }

    @Test fun differentBytesOrInvalidInstallCannotClaimAnExactMatch() {
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(local.copy(sha256 = older.sha256))))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(local.copy(validationError = "bad"))))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(local.copy(missing = true))))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(older.copy(targets = listOf("org.other.game")))))
    }

    @Test fun dottedVersionOrderNeverPromotesADowngradeOrOpaqueVersion() {
        val ten = offer.copy(version = "2026.12.16.10")
        assertEquals(GtpOnlineStatus.UPDATE, gtpOnlineStatus(ten, listOf(local.copy(version = "2026.12.16.9"))))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(older, ten.copy(installed = true))))
        assertEquals(GtpOnlineStatus.AVAILABLE, gtpOnlineStatus(offer, listOf(local.copy(version = "preview"))))
    }

    @Test fun onlyTrustedEndpointIsOfficialAndDisabledSourcesStayOff() {
        val custom = GtpSource("community", "官方来源", "https://example.org/private?key=hidden", true)
        val official = GtpSource("default", "old name", GtpPackStore.OFFICIAL_INDEX, true)
        val state = GtpHostState(sources = listOf(custom, official))
        assertEquals(official, gtpOnlineSource(state, GtpOnlineState()))
        assertEquals(custom, gtpOnlineSource(state, GtpOnlineState(sourceId = custom.id)))
        assertEquals("社区来源 · example.org", gtpSourceTitle(custom))
        assertFalse(gtpSourceTitle(custom).contains("hidden"))
        assertNull(gtpOnlineSource(state.copy(sources = listOf(official.copy(enabled = false))), GtpOnlineState()))
        assertNull(gtpOnlineSource(state, GtpOnlineState(sourceId = "removed")))
    }
}
