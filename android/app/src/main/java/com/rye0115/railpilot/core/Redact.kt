package com.rye0115.railpilot.core

import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Redaction helpers for logs, notifications and diagnostics.
 * Mirrors railpilot/security/redact.py: never log a cookie, token,
 * full ID number, phone number or full order number.
 */
object Redact {

    private val COOKIE: Pattern =
        Pattern.compile("(?i)(\\b(?:set-cookie|cookie)\\b[\"']?\\s*[:=]\\s*)[^\\r\\n]+")

    private val SECRET_KEYS = listOf(
        "access_token", "authorization", "cookie", "rail_deviceid", "rail_expiration",
        "refresh_token", "sessionid", "set-cookie", "tk", "token", "uamtk",
    )

    private val TOKEN: Pattern = Pattern.compile(
        "(?i)(\\b(?:" + SECRET_KEYS.joinToString("|") { Pattern.quote(it) } +
            ")\\b[\"']?\\s*[:=]\\s*[\"']?)(?:(?:Bearer|Basic)\\s+)?[^\"'\\s;,}]+"
    )

    private val MAINLAND_ID: Pattern = Pattern.compile("(?<!\\d)(\\d{6})\\d{8}(\\d{3}[\\dXx])(?!\\d)")
    private val PHONE: Pattern = Pattern.compile("(?<!\\d)(1\\d{2})\\d{4}(\\d{4})(?!\\d)")
    private val ORDER_NO: Pattern = Pattern.compile("\\b([Ee])\\d{8,}\\b")

    fun maskName(name: String?): String {
        val n = (name ?: "").trim()
        if (n.isEmpty()) return ""
        if (n.length == 1) return n + "*"
        return n[0] + "*".repeat(n.length - 1)
    }

    fun maskOrderNo(orderNo: String?): String {
        val v = (orderNo ?: "").trim()
        if (v.isEmpty()) return ""
        if (v.length <= 5) return "*".repeat(v.length)
        return v.take(2) + "*".repeat(v.length - 6) + v.takeLast(4)
    }

    fun text(value: String?): String {
        var t = value ?: return ""
        if (t.isEmpty()) return t
        t = replace(t, COOKIE) { m -> m.group(1) + "<redacted>" }
        t = replace(t, TOKEN) { m -> m.group(1) + "<redacted>" }
        t = replace(t, MAINLAND_ID) { m -> m.group(1) + "********" + m.group(2) }
        t = replace(t, PHONE) { m -> m.group(1) + "****" + m.group(2) }
        t = replace(t, ORDER_NO) { m -> m.group(1) + "********" + m.group(0).takeLast(4) }
        return t
    }

    private fun replace(text: String, pattern: Pattern, transform: (Matcher) -> String): String {
        val m = pattern.matcher(text)
        val sb = StringBuffer()
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(transform(m)))
        m.appendTail(sb)
        return sb.toString()
    }
}
