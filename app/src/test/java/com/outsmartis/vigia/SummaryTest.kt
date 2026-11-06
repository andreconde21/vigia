package com.outsmartis.vigia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SummaryTest {

    private fun m(id: String, status: Status, name: String = "M$id", tags: List<String> = emptyList()) =
        Monitor(id, name, "http", "", status, tags, 100, 0.999, null)

    private val now = 10_000_000L
    private val snap = Snapshot(
        listOf(m("1", Status.Up, "b"), m("2", Status.Down, "z"), m("3", Status.Pending), m("4", Status.Maintenance), m("5", Status.Down, "a")),
        fetchedAt = now - 1000, downSince = mapOf("2" to now - 600_000),
    )

    @Test fun counts() {
        assertEquals(2, snap.down); assertEquals(1, snap.pending); assertEquals(3, snap.problems)
        assertEquals("1 up · 2 down · 1 pending · 1 maintenance", Summary.line(snap))
    }

    @Test fun levels() {
        assertEquals(Level.Alert, Summary.level(snap, now))
        assertEquals(Level.Warn, Summary.level(Snapshot(listOf(m("3", Status.Pending)), now), now))
        assertEquals(Level.Ok, Summary.level(Snapshot(listOf(m("1", Status.Up)), now), now))
        assertEquals(Level.Stale, Summary.level(snap, now + Summary.STALE_MS + 1))
        assertEquals(Level.Stale, Summary.level(Snapshot(emptyList(), 0L), now))
    }

    @Test fun orderPutsDownFirstThenByName() {
        assertEquals(listOf("5", "2", "3", "4", "1"), Summary.order(snap.monitors).map { it.id })
    }

    @Test fun downSinceKeepsTheFirstSightingAndForgetsRecovered() {
        val next = Summary.downSince(mapOf("2" to 5L, "1" to 7L), snap.monitors, now)
        assertEquals(mapOf("2" to 5L, "3" to now, "5" to now), next)
    }

    @Test fun groups() {
        assertEquals("Loocal", Summary.group(m("1", Status.Up, "Loocal - Web")))
        assertEquals("prod", Summary.group(m("1", Status.Up, "prod / server-health (systemd)")))
        assertEquals("dev", Summary.group(m("1", Status.Up, "Agrella", listOf("dev"))))
        assertNull(Summary.group(m("1", Status.Up, "Mail")))
        assertNull(Summary.group(m("1", Status.Up, "half-dash-name")))
        assertEquals("Mindboard", Summary.group(m("1", Status.Up, "Mindboard Website")))
        assertEquals("FactoryPlay", Summary.group(m("1", Status.Up, "FactoryPlay dev API")))
        assertEquals("FactoryPlay", Summary.group(m("1", Status.Up, "FactoryPlay Website .com")))
        assertNull(Summary.group(m("1", Status.Up, "codigopro.pt")))
        assertNull(Summary.group(m("1", Status.Up, "Website")))
    }

    @Test fun detailAndPercent() {
        assertEquals("Up · 100 ms · 99.9% 24h", Summary.detail(m("1", Status.Up)))
        assertEquals("Down", Summary.detail(m("1", Status.Down)))
        assertEquals("100%", Summary.percent(1.0))
        assertEquals("95.0%", Summary.percent(0.95))
    }

    @Test fun providerSummaryRow() {
        val row = ProviderRows.summary(snap, configured = true, now = now)
        val cols = ProviderRows.SUMMARY_COLUMNS.zip(row.toList()).toMap()
        assertEquals(1, cols["monitoring"]); assertEquals(3, cols["badge_count"]); assertEquals("alert", cols["badge_level"])
        assertEquals(4, cols["contract_version"])
        assertEquals("1 up · 2 down · 1 pending · 1 maintenance", cols["summary_text"])
    }

    @Test fun providerSummaryWhenNotSetUp() {
        val cols = ProviderRows.SUMMARY_COLUMNS.zip(ProviderRows.summary(snap, false, now).toList()).toMap()
        assertEquals(0, cols["monitoring"]); assertEquals("stale", cols["badge_level"])
    }

    @Test fun providerSummaryShowsAFailedCheck() {
        val failed = snap.copy(error = "Can't connect to the server", errorAt = now)
        val cols = ProviderRows.SUMMARY_COLUMNS.zip(ProviderRows.summary(failed, true, now).toList()).toMap()
        assertEquals("1 up · 2 down · 1 pending · 1 maintenance · last check failed: Can't connect to the server", cols["summary_text"])
    }

    @Test fun providerItems() {
        val rows = ProviderRows.items(snap, "https://kuma.example").map { ProviderRows.ITEM_COLUMNS.zip(it.toList()).toMap() }
        val first = rows.first()
        assertEquals("5", first["id"]); assertEquals("blocked", first["state"]); assertEquals(1, first["active"])
        assertEquals(snap.fetchedAt, first["updated_at"]) // first seen now: no earlier sighting
        assertEquals(now - 600_000, rows[1]["updated_at"])
        assertEquals("https://kuma.example/dashboard/5", first["deep_link"])
        val up = rows.first { it["id"] == "1" }
        assertEquals("finished", up["state"]); assertEquals(0, up["active"]); assertEquals(0L, up["updated_at"])
        assertEquals("needsInput", rows.first { it["id"] == "3" }["state"])
        assertEquals("idle", rows.first { it["id"] == "4" }["state"])
    }
}
