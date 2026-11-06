package com.outsmartis.vigia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsParserTest {

    // Shaped like Uptime Kuma 2.2's /metrics (labels, "null" strings, tag labels, process metrics around).
    private val sample = """
        # HELP process_cpu_user_seconds_total Total user CPU time spent in seconds.
        # TYPE process_cpu_user_seconds_total counter
        process_cpu_user_seconds_total 12.5
        # HELP monitor_cert_days_remaining The number of days remaining until the certificate expires
        # TYPE monitor_cert_days_remaining gauge
        monitor_cert_days_remaining{monitor_id="1",monitor_name="Shop - Web",monitor_type="http",monitor_url="https://shop.example",monitor_hostname="null",monitor_port="null"} 58
        monitor_uptime_ratio{monitor_id="1",monitor_name="Shop - Web",monitor_type="http",monitor_url="https://shop.example",monitor_hostname="null",monitor_port="null",window="1d"} 0.9997
        monitor_uptime_ratio{monitor_id="1",monitor_name="Shop - Web",monitor_type="http",monitor_url="https://shop.example",monitor_hostname="null",monitor_port="null",window="30d"} 0.95
        monitor_response_time{monitor_id="1",monitor_name="Shop - Web",monitor_type="http",monitor_url="https://shop.example",monitor_hostname="null",monitor_port="null"} 54
        monitor_status{monitor_id="1",monitor_name="Shop - Web",monitor_type="http",monitor_url="https://shop.example",monitor_hostname="null",monitor_port="null"} 1
        monitor_status{dev="",monitor_id="7",monitor_name="API \"v2\" (DEV)",monitor_type="http",monitor_url="null",monitor_hostname="null",monitor_port="null"} 0
        monitor_response_time{dev="",monitor_id="7",monitor_name="API \"v2\" (DEV)",monitor_type="http",monitor_url="null",monitor_hostname="null",monitor_port="null"} -1
        monitor_status{backup="",cron="nightly",monitor_id="9",monitor_name="prod / backup",monitor_type="push",monitor_url="",monitor_hostname="",monitor_port="null"} 2
        monitor_status{monitor_id="10",monitor_name="Mail",monitor_type="port",monitor_url="",monitor_hostname="mail.example",monitor_port="993"} 3
        monitor_response_time{monitor_id="11",monitor_name="No status yet",monitor_type="http",monitor_url="",monitor_hostname="",monitor_port="null"} 3
        garbage line without value
    """.trimIndent()

    @Test fun readsEveryMonitorThatHasAStatus() {
        val ms = MetricsParser.parse(sample)
        assertEquals(listOf("1", "7", "9", "10"), ms.map { it.id })
    }

    @Test fun readsStatusAndDetails() {
        val m = MetricsParser.parse(sample).associateBy { it.id }
        assertEquals(Status.Up, m["1"]!!.status)
        assertEquals(54, m["1"]!!.responseMs)
        assertEquals(0.9997, m["1"]!!.uptime24h!!, 1e-9)
        assertEquals(58, m["1"]!!.certDaysRemaining)
        assertEquals("https://shop.example", m["1"]!!.url)
        assertEquals(Status.Down, m["7"]!!.status)
        assertNull(m["7"]!!.responseMs)
        assertEquals("", m["7"]!!.url)
        assertEquals(Status.Pending, m["9"]!!.status)
        assertEquals(Status.Maintenance, m["10"]!!.status)
    }

    @Test fun unescapesNames() {
        assertEquals("API \"v2\" (DEV)", MetricsParser.parse(sample).first { it.id == "7" }.name)
    }

    @Test fun tagsAreTheExtraLabels() {
        val m = MetricsParser.parse(sample).associateBy { it.id }
        assertEquals(emptyList<String>(), m["1"]!!.tags)
        assertEquals(listOf("dev"), m["7"]!!.tags)
        assertEquals(listOf("backup", "cron"), m["9"]!!.tags)
    }

    @Test fun emptyOrJunkGivesNothing() {
        assertTrue(MetricsParser.parse("").isEmpty())
        assertTrue(MetricsParser.parse("<html>login</html>").isEmpty())
        assertTrue(MetricsParser.parse("monitor_status{monitor_id=\"1\" 1").isEmpty())
    }
}
