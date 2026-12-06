package com.rye0115.railpilot.core

import java.net.URI

/**
 * Network allowlist: official 12306 hosts only.
 * Mirrors railpilot/security/allowlist.py. Applied by the WebView guard and
 * before every scripted navigation.
 */
object UrlPolicy {
    private const val ALLOWED_SUFFIX = ".12306.cn"
    private const val ALLOWED_EXACT = "12306.cn"
    private val LOCAL_SCHEMES = listOf("about:", "data:", "blob:")

    @JvmStatic
    fun isAllowedHost(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        return host == ALLOWED_EXACT || host.endsWith(ALLOWED_SUFFIX)
    }

    @JvmStatic
    fun isAllowedUrl(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        if (LOCAL_SCHEMES.any { url.startsWith(it) }) return true
        val uri = try { URI(url) } catch (_: Exception) { return false }
        if (uri.scheme != "https") return false
        return isAllowedHost(uri.host)
    }
}
