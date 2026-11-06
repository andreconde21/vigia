package com.outsmartis.vigia

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings, the cached snapshot and the refresh. There is no background job: the app and the
 * launcher refresh when they look (see [refreshIfStale]), so Vigia uses no battery when unseen.
 */
class Store private constructor(private val context: Context) {

    private val prefs = context.getSharedPreferences("vigia", Context.MODE_PRIVATE)
    private val running = AtomicBoolean(false)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    var baseUrl: String
        get() = prefs.getString("url", "") ?: ""
        set(v) = prefs.edit().putString("url", v.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = prefs.getString("key", "") ?: ""
        set(v) = prefs.edit().putString("key", v.trim()).apply()

    /** The key is optional: a Kuma with "Disable Auth" on serves /metrics without one. */
    val configured get() = baseUrl.isNotEmpty()

    val refreshing get() = running.get()

    @Volatile
    private var cached: Snapshot? = null

    fun snapshot(): Snapshot = cached ?: load().also { cached = it }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    /** Refreshes in the background when the data is older than [maxAgeMs]. Returns whether it started. */
    fun refreshIfStale(maxAgeMs: Long = AUTO_REFRESH_MS): Boolean {
        val s = snapshot()
        val last = maxOf(s.fetchedAt, s.errorAt)
        if (!configured || System.currentTimeMillis() - last < maxAgeMs) return false
        return refresh()
    }

    /** Starts a refresh in the background unless one is running. */
    fun refresh(): Boolean {
        if (!configured || !running.compareAndSet(false, true)) return false
        changed()
        io.execute { fetchAndStore(FETCH_CONNECT_MS, FETCH_READ_MS) }
        return true
    }

    /**
     * For the launcher's provider calls: refreshes on the calling thread when the data is older than
     * [maxAgeMs], with short timeouts. A background thread would not do: Android freezes Vigia's
     * cached process as soon as the provider call returns, and the fetch would hang until it times out.
     */
    fun refreshNowIfStale(maxAgeMs: Long = AUTO_REFRESH_MS) {
        val s = snapshot()
        if (!configured || System.currentTimeMillis() - maxOf(s.fetchedAt, s.errorAt) < maxAgeMs) return
        if (!running.compareAndSet(false, true)) return
        fetchAndStore(PROVIDER_CONNECT_MS, PROVIDER_READ_MS, notify = false)
    }

    private fun fetchAndStore(connectMs: Int, readMs: Int, notify: Boolean = true) {
        try {
            val now = System.currentTimeMillis()
            val prev = snapshot()
            val next = try {
                val monitors = MetricsParser.parse(fetch(baseUrl, apiKey, connectMs, readMs))
                if (monitors.isEmpty()) prev.copy(error = "Kuma sent no monitors", errorAt = now)
                else Snapshot(monitors, now, Summary.downSince(prev.downSince, monitors, now))
            } catch (e: Exception) {
                prev.copy(error = describe(e), errorAt = now)
            }
            cached = next
            save(next)
        } finally {
            running.set(false)
            if (notify) changed() else listeners.forEach { it() }
        }
    }

    /** Checks a URL and key without touching the saved snapshot: null when it works, else why not. */
    fun test(url: String, key: String): String? = UrlCheck.problem(url, BuildConfig.DEBUG) ?: try {
        val n = MetricsParser.parse(fetch(url.trim().trimEnd('/'), key.trim())).size
        if (n == 0) "Connected, but Kuma sent no monitors" else null
    } catch (e: Exception) {
        describe(e)
    }

    fun forgetData() {
        cached = Snapshot(emptyList(), 0L)
        prefs.edit().remove("snapshot").apply()
        changed()
    }

    private fun changed() {
        listeners.forEach { it() }
        context.contentResolver.notifyChange(DetailsProvider.BASE_URI, null)
    }

    private fun load(): Snapshot = try {
        prefs.getString("snapshot", null)?.let { fromJson(JSONObject(it)) } ?: Snapshot(emptyList(), 0L)
    } catch (_: Exception) {
        Snapshot(emptyList(), 0L)
    }

    private fun save(s: Snapshot) = prefs.edit().putString("snapshot", toJson(s).toString()).apply()

    companion object {
        const val AUTO_REFRESH_MS = 2 * 60 * 1000L
        private val io = Executors.newSingleThreadExecutor()

        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store =
            instance ?: synchronized(this) { instance ?: Store(context.applicationContext).also { instance = it } }

        private const val FETCH_CONNECT_MS = 10_000
        private const val FETCH_READ_MS = 20_000
        private const val PROVIDER_CONNECT_MS = 4_000
        private const val PROVIDER_READ_MS = 6_000

        fun fetch(base: String, key: String, connectMs: Int = FETCH_CONNECT_MS, readMs: Int = FETCH_READ_MS): String {
            // Re-checked on every call: the key must never go out over plain http.
            UrlCheck.problem(base, BuildConfig.DEBUG)?.let { throw HttpError(it) }
            val conn = URL("$base/metrics").openConnection() as HttpURLConnection
            try {
                // A redirect could carry the Authorization header to another host: refuse it instead.
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectMs
                conn.readTimeout = readMs
                if (key.isNotEmpty()) {
                    val auth = Base64.encodeToString(":$key".toByteArray(), Base64.NO_WRAP)
                    conn.setRequestProperty("Authorization", "Basic $auth")
                }
                conn.setRequestProperty("Accept", "text/plain")
                val code = conn.responseCode
                if (code in 300..399) throw HttpError("Kuma answered with a redirect ($code): enter the final address")
                if (code == 401) throw HttpError(if (key.isEmpty()) "Kuma wants an API key (401)" else "The API key was refused (401)")
                if (code == 403) throw HttpError("Not allowed (403): is the phone on the network that can reach Kuma (VPN, Tailscale)?")
                if (code != 200) throw HttpError("Kuma answered HTTP $code")
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }

        fun describe(e: Exception): String = when (e) {
            is HttpError -> e.message ?: "HTTP error"
            is java.net.UnknownHostException -> "Can't find the server: check the address and the connection"
            is java.net.SocketTimeoutException -> "The server took too long to answer"
            is java.net.ConnectException -> "Can't connect to the server"
            is java.net.MalformedURLException -> "That address isn't a valid URL"
            else -> e.message ?: e.javaClass.simpleName
        }

        fun monitorUrl(base: String, id: String): Uri = Uri.parse("$base/dashboard/$id")

        fun toJson(s: Snapshot) = JSONObject().apply {
            put("fetchedAt", s.fetchedAt)
            put("error", s.error ?: JSONObject.NULL)
            put("errorAt", s.errorAt)
            put("downSince", JSONObject().apply { s.downSince.forEach { (k, v) -> put(k, v) } })
            put("monitors", JSONArray().apply {
                s.monitors.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id); put("name", m.name); put("type", m.type); put("url", m.url)
                        put("status", m.status.wire); put("tags", JSONArray(m.tags))
                        put("responseMs", m.responseMs ?: JSONObject.NULL)
                        put("uptime24h", m.uptime24h ?: JSONObject.NULL)
                        put("certDays", m.certDaysRemaining ?: JSONObject.NULL)
                    })
                }
            })
        }

        fun fromJson(o: JSONObject): Snapshot {
            val ms = o.getJSONArray("monitors")
            val monitors = (0 until ms.length()).map { i ->
                val m = ms.getJSONObject(i)
                val tags = m.getJSONArray("tags")
                Monitor(
                    id = m.getString("id"), name = m.getString("name"), type = m.optString("type"), url = m.optString("url"),
                    status = Status.of(m.getInt("status").toDouble()),
                    tags = (0 until tags.length()).map { tags.getString(it) },
                    responseMs = if (m.isNull("responseMs")) null else m.getInt("responseMs"),
                    uptime24h = if (m.isNull("uptime24h")) null else m.getDouble("uptime24h"),
                    certDaysRemaining = if (m.isNull("certDays")) null else m.getInt("certDays"),
                )
            }
            val ds = o.optJSONObject("downSince")
            val downSince = ds?.keys()?.asSequence()?.associateWith { ds.getLong(it) }.orEmpty()
            return Snapshot(
                monitors, o.getLong("fetchedAt"), downSince,
                if (o.isNull("error")) null else o.getString("error"), o.optLong("errorAt"),
            )
        }
    }

    class HttpError(message: String) : Exception(message)
}
