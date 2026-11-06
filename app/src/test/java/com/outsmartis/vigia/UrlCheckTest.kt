package com.outsmartis.vigia

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UrlCheckTest {
    @Test fun acceptsHttps() {
        assertNull(UrlCheck.problem("https://kuma.example.com"))
        assertNull(UrlCheck.problem(" https://kuma.example.com:3001/ "))
    }

    @Test fun refusesEverythingElse() {
        assertNotNull(UrlCheck.problem(""))
        assertNotNull(UrlCheck.problem("kuma.example.com"))
        assertNotNull(UrlCheck.problem("http://kuma.example.com"))
        assertNotNull(UrlCheck.problem("ftp://kuma.example.com"))
        assertNotNull(UrlCheck.problem("https://user:pw@kuma.example.com"))
        assertNotNull(UrlCheck.problem("https://"))
    }

    @Test fun httpOnlyWhenAllowed() {
        assertNull(UrlCheck.problem("http://10.0.2.2:18080", allowHttp = true))
    }
}
