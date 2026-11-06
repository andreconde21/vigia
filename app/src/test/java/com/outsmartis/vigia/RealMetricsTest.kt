package com.outsmartis.vigia

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Runs only with VIGIA_METRICS_FILE pointing at a saved /metrics reply (never committed: it names real hosts). */
class RealMetricsTest {
    @Test fun parsesARealReply() {
        val path = System.getenv("VIGIA_METRICS_FILE")
        assumeTrue(path != null && File(path).exists())
        val ms = MetricsParser.parse(File(path!!).readText())
        val groups = ms.groupBy { Summary.group(it) }
        println("VIGIA real: ${ms.size} monitors, ${ms.count { it.status == Status.Down }} down, ${groups.size} groups")
        println("VIGIA groups: " + groups.entries.sortedByDescending { it.value.size }.joinToString { "${it.key ?: "Other"}=${it.value.size}" })
        assertTrue(ms.isNotEmpty())
    }
}
