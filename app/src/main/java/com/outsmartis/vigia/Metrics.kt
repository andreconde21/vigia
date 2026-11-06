package com.outsmartis.vigia

/** Kuma's monitor_status values. */
enum class Status(val wire: Int) {
    Down(0), Up(1), Pending(2), Maintenance(3), Unknown(-1);

    companion object {
        fun of(value: Double?): Status = entries.firstOrNull { value != null && it.wire.toDouble() == value } ?: Unknown
    }
}

data class Monitor(
    val id: String,
    val name: String,
    val type: String,
    val url: String,
    val status: Status,
    /** Tag names on the monitor, sorted (Kuma exports each tag as a label). */
    val tags: List<String>,
    /** Last response time in ms, or null when Kuma has none (-1). */
    val responseMs: Int?,
    /** 0..1 over the last 24 h, or null. */
    val uptime24h: Double?,
    val certDaysRemaining: Int?,
)

/**
 * Parses Uptime Kuma's Prometheus `/metrics` text into monitors. Pure, so it is unit tested.
 * Only the monitor_* families are read; the process metrics around them are skipped.
 */
object MetricsParser {

    private val BASE_LABELS = setOf("monitor_id", "monitor_name", "monitor_type", "monitor_url", "monitor_hostname", "monitor_port", "window")

    private data class Sample(val name: String, val labels: Map<String, String>, val value: Double?)

    fun parse(text: String): List<Monitor> {
        val samples = text.lineSequence().mapNotNull { parseLine(it) }.filter { it.name.startsWith("monitor_") }.toList()
        val byId = LinkedHashMap<String, MutableList<Sample>>()
        for (s in samples) {
            val id = s.labels["monitor_id"] ?: continue
            byId.getOrPut(id) { mutableListOf() } += s
        }
        return byId.mapNotNull { (id, rows) ->
            val status = rows.firstOrNull { it.name == "monitor_status" } ?: return@mapNotNull null
            val l = status.labels
            Monitor(
                id = id,
                name = l["monitor_name"].orEmpty().ifBlank { "Monitor $id" },
                type = l["monitor_type"].orEmpty(),
                url = l["monitor_url"].orEmpty().takeUnless { it == "null" || it == "https://" }.orEmpty(),
                status = Status.of(status.value),
                tags = l.keys.filter { it !in BASE_LABELS }.sorted(),
                responseMs = rows.firstOrNull { it.name == "monitor_response_time" }?.value?.takeIf { it >= 0 }?.toInt(),
                uptime24h = rows.firstOrNull { it.name == "monitor_uptime_ratio" && it.labels["window"] == "1d" }?.value
                    ?.takeIf { it in 0.0..1.0 },
                certDaysRemaining = rows.firstOrNull { it.name == "monitor_cert_days_remaining" }?.value?.toInt(),
            )
        }
    }

    /** `name{a="b",c="d"} 1` or `name 1`; null for comments, blanks and anything malformed. */
    private fun parseLine(raw: String): Sample? {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return null
        val brace = line.indexOf('{')
        val name: String
        val labels: Map<String, String>
        val rest: String
        if (brace >= 0) {
            name = line.substring(0, brace)
            val (map, end) = parseLabels(line, brace + 1) ?: return null
            labels = map
            rest = line.substring(end).trim()
        } else {
            val sp = line.indexOf(' ').takeIf { it > 0 } ?: return null
            name = line.substring(0, sp)
            labels = emptyMap()
            rest = line.substring(sp + 1).trim()
        }
        val value = rest.split(' ').firstOrNull()?.let {
            when (it) { "NaN" -> null; "+Inf" -> Double.POSITIVE_INFINITY; "-Inf" -> Double.NEGATIVE_INFINITY; else -> it.toDoubleOrNull() }
        }
        return Sample(name, labels, value)
    }

    /** Reads `a="b",c="d"}` from [start]; returns the labels and the index after `}`. */
    private fun parseLabels(s: String, start: Int): Pair<Map<String, String>, Int>? {
        val out = LinkedHashMap<String, String>()
        var i = start
        while (i < s.length) {
            while (i < s.length && (s[i] == ',' || s[i] == ' ')) i++
            if (i < s.length && s[i] == '}') return out to i + 1
            val eq = s.indexOf('=', i).takeIf { it > 0 } ?: return null
            val key = s.substring(i, eq).trim()
            if (eq + 1 >= s.length || s[eq + 1] != '"') return null
            val sb = StringBuilder()
            var j = eq + 2
            while (j < s.length && s[j] != '"') {
                if (s[j] == '\\' && j + 1 < s.length) {
                    j++
                    sb.append(when (s[j]) { 'n' -> '\n'; else -> s[j] })
                } else sb.append(s[j])
                j++
            }
            if (j >= s.length) return null
            out[key] = sb.toString()
            i = j + 1
        }
        return null
    }
}
