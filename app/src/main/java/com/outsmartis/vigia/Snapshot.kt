package com.outsmartis.vigia

/** What the last refresh saw. [downSince] maps monitor id to when Vigia first saw it not up. */
data class Snapshot(
    val monitors: List<Monitor>,
    val fetchedAt: Long,
    val downSince: Map<String, Long> = emptyMap(),
    /** The last refresh's error, or null when it worked. The monitors are then from [fetchedAt]. */
    val error: String? = null,
    val errorAt: Long = 0L,
) {
    val down get() = monitors.count { it.status == Status.Down }
    val pending get() = monitors.count { it.status == Status.Pending }
    val up get() = monitors.count { it.status == Status.Up }
    val maintenance get() = monitors.count { it.status == Status.Maintenance }

    /** Down or pending: what the home dot counts. */
    val problems get() = down + pending
}

enum class Level(val wire: String) { Ok("ok"), Warn("warn"), Alert("alert"), Stale("stale") }

object Summary {

    /** After this long without a good refresh the numbers are not trusted any more. */
    const val STALE_MS = 30 * 60 * 1000L

    fun stale(s: Snapshot, now: Long) = s.fetchedAt <= 0L || now - s.fetchedAt > STALE_MS

    fun level(s: Snapshot, now: Long): Level = when {
        stale(s, now) -> Level.Stale
        s.down > 0 -> Level.Alert
        s.pending > 0 -> Level.Warn
        else -> Level.Ok
    }

    /** "184 up · 2 down · 1 pending · 3 maintenance". */
    fun line(s: Snapshot): String = buildList {
        add("${s.up} up")
        if (s.down > 0) add("${s.down} down")
        if (s.pending > 0) add("${s.pending} pending")
        if (s.maintenance > 0) add("${s.maintenance} maintenance")
    }.joinToString(" · ")

    private val PREFIX = Regex("^(.+?)\\s+[-–/|:]\\s+\\S")

    /**
     * The group a monitor is listed under: the name's prefix ("Loocal - Web" → "Loocal",
     * "prod / backup" → "prod"), else the name before a role word ("Tabuaco API" → "Tabuaco"),
     * else its first tag, else null for "Other".
     */
    fun group(m: Monitor): String? =
        PREFIX.find(m.name)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: ROLE_SUFFIX.find(m.name)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: m.tags.firstOrNull()

    /** "Mindboard Website", "Tabuaco API", "FactoryPlay dev API" → the product name before the role word. */
    private val ROLE_SUFFIX = Regex(
        "^(.+?)\\s+(?:dev\\s+)?(?:website|web|backoffice|landing|api|app|admin)\\b.*$",
        RegexOption.IGNORE_CASE,
    )

    /** Down first, then pending, then the rest; by name inside each. */
    fun order(monitors: List<Monitor>): List<Monitor> = monitors.sortedWith(
        compareBy<Monitor> { rank(it.status) }.thenBy { it.name.lowercase() },
    )

    private fun rank(s: Status) = when (s) {
        Status.Down -> 0; Status.Pending -> 1; Status.Unknown -> 2; Status.Maintenance -> 3; Status.Up -> 4
    }

    /** Carries "first seen down" times over from [previous]; monitors that came back up drop out. */
    fun downSince(previous: Map<String, Long>, monitors: List<Monitor>, now: Long): Map<String, Long> =
        monitors.filter { it.status == Status.Down || it.status == Status.Pending }
            .associate { it.id to (previous[it.id] ?: now) }

    /** "Up · 120 ms · 99.8% 24h", "Down", "Pending", "Maintenance". */
    fun detail(m: Monitor): String = when (m.status) {
        Status.Up -> buildList {
            add("Up")
            m.responseMs?.let { add("$it ms") }
            m.uptime24h?.let { add(percent(it) + " 24h") }
        }.joinToString(" · ")
        Status.Down -> "Down"
        Status.Pending -> "Pending"
        Status.Maintenance -> "Maintenance"
        Status.Unknown -> "Unknown"
    }

    fun percent(ratio: Double): String {
        val p = ratio * 100
        return if (p >= 99.95 && p < 100) "99.9%" else if (p == 100.0) "100%" else String.format(java.util.Locale.ROOT, "%.1f%%", p)
    }

    /** "now", "5m", "3h", "2d". */
    fun ago(then: Long, now: Long): String {
        val s = ((now - then) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "now"
            s < 3600 -> "${s / 60}m"
            s < 86400 -> "${s / 3600}h"
            else -> "${s / 86400}d"
        }
    }
}
