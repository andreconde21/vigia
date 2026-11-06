package com.outsmartis.vigia

import java.net.URI

/** Validates the Kuma address before the API key is ever sent to it. Pure, so it is unit tested. */
object UrlCheck {

    /** Null when [raw] is a usable https address; otherwise what is wrong. [allowHttp] only in debug builds. */
    fun problem(raw: String, allowHttp: Boolean = false): String? {
        val url = raw.trim().trimEnd('/')
        if (url.isEmpty()) return "Enter your Kuma address"
        val uri = try { URI(url) } catch (_: Exception) { return "That address isn't a valid URL" }
        val scheme = uri.scheme?.lowercase()
        if (scheme == null || uri.host.isNullOrBlank()) return "Enter the full address, e.g. https://kuma.example.com"
        if (scheme == "http" && !allowHttp) return "Use https: the API key must not travel unencrypted"
        if (scheme != "https" && scheme != "http") return "Use an https:// address"
        if (uri.userInfo != null) return "Leave the user name and password out of the address"
        return null
    }
}
