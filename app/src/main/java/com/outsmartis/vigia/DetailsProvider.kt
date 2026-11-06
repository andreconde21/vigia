package com.outsmartis.vigia

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Process
import java.security.MessageDigest

/**
 * Yoke's "launcher details" contract (the same one Conductore serves): `/summary` feeds the dot on
 * Yoke's home screen and the sheet's header, `/items` the monitors in the sheet. Only callers signed
 * with a key in [TRUSTED_CERTS] get data; monitor names are not for every app on the phone.
 */
class DetailsProvider : ContentProvider() {

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val ctx = context ?: return null
        if (!trusted()) throw SecurityException("Vigia shares its monitors only with trusted launchers")
        val store = Store.get(ctx)
        store.refreshNowIfStale()
        val snap = store.snapshot()
        val now = System.currentTimeMillis()
        return when (uri.lastPathSegment) {
            "summary" -> MatrixCursor(ProviderRows.SUMMARY_COLUMNS).apply {
                addRow(ProviderRows.summary(snap, store.configured, now))
            }
            "items" -> MatrixCursor(ProviderRows.ITEM_COLUMNS).apply {
                ProviderRows.items(snap, store.baseUrl).forEach { addRow(it) }
            }
            else -> null
        }.also { it?.setNotificationUri(ctx.contentResolver, BASE_URI) }
    }

    private fun trusted(): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return true
        val pm = context?.packageManager ?: return false
        val pkgs = pm.getPackagesForUid(uid).orEmpty()
        return pkgs.any { pkg -> certsOf(pm, pkg).any { it in TRUSTED_CERTS } }
    }

    @Suppress("DEPRECATION")
    private fun certsOf(pm: PackageManager, pkg: String): List<String> = try {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        }
        sigs.orEmpty().map { sha256(it.toByteArray()) }
    } catch (_: Exception) {
        emptyList()
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "com.outsmartis.vigia.details"
        val BASE_URI: Uri = Uri.parse("content://$AUTHORITY/")

        /** SHA-256 of the signing certificates allowed to read: Yoke's release key. */
        val TRUSTED_CERTS = setOf(
            "c1c53f01f674494483aa0cb16b0190c4ccbe736840580c383c18bc88510ad4da", // Yoke
        )

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/** The rows the provider sends, kept free of Android types so they are unit tested. */
object ProviderRows {

    const val CONTRACT_VERSION = 4

    val SUMMARY_COLUMNS = arrayOf(
        "monitoring", "attention_count", "updated_at", "contract_version",
        "badge_count", "badge_level", "summary_text", "empty_text",
    )

    val ITEM_COLUMNS = arrayOf(
        "id", "title", "subtitle", "state", "progress", "updated_at", "deep_link", "project", "active", "answerable",
    )

    fun summary(s: Snapshot, configured: Boolean, now: Long): Array<Any?> {
        if (!configured) {
            return arrayOf(0, 0, 0L, CONTRACT_VERSION, 0, Level.Stale.wire, "Not set up", "Open Vigia to add your Uptime Kuma server.")
        }
        val level = Summary.level(s, now)
        val text = buildList {
            if (s.fetchedAt > 0) add(Summary.line(s))
            if (s.error != null && s.errorAt >= s.fetchedAt) add("last check failed: ${s.error}")
        }.joinToString(" · ").ifEmpty { "Checking…" }
        return arrayOf(
            if (s.fetchedAt > 0) 1 else 0, s.problems, s.fetchedAt, CONTRACT_VERSION,
            s.problems, level.wire, text,
            if (s.fetchedAt > 0) "Every monitor is up." else (s.error ?: "Checking…"),
        )
    }

    fun items(s: Snapshot, baseUrl: String): List<Array<Any?>> = Summary.order(s.monitors).map { m ->
        val problem = m.status == Status.Down || m.status == Status.Pending
        arrayOf(
            m.id,
            m.name,
            Summary.detail(m),
            when (m.status) {
                Status.Down -> "blocked"
                Status.Pending -> "needsInput"
                Status.Up -> "finished"
                Status.Maintenance -> "idle"
                Status.Unknown -> "unknown"
            },
            -1,
            if (problem) s.downSince[m.id] ?: s.fetchedAt else 0L,
            "$baseUrl/dashboard/${m.id}",
            Summary.group(m),
            if (problem) 1 else 0,
            0,
        )
    }
}
