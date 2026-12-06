package com.rye0115.railpilot.core

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Official endpoints and queryG row parsing.
 * Mirrors railpilot/rail/selectors.py and the parsing in rail/adapter.py.
 * Selectors change; keep them here so a page update is a one-file fix.
 */
object Protocol12306 {
    const val BASE = "https://kyfw.12306.cn"
    const val LOGIN_URL = "$BASE/otn/resources/login.html"
    const val LEFT_TICKET_URL = "$BASE/otn/leftTicket/init"
    const val STATION_JS_URL = "$BASE/otn/resources/js/framework/station_name.js"
    const val CHECK_USER_URL = "$BASE/otn/login/checkUser"

    val CN: ZoneOffset = ZoneOffset.ofHours(8)

    val SEAT_NAMES = listOf(
        "商务座", "特等座", "一等座", "二等座",
        "高级软卧", "软卧", "动卧", "硬卧", "软座", "硬座", "无座",
    )

    // Row indexes in the official queryG pipe-separated result.
    // Verified by the desktop project against 2026-11 responses.
    val SEAT_INDEX: Map<String, Int> = linkedMapOf(
        "商务座" to 32,
        "特等座" to 25,
        "一等座" to 31,
        "二等座" to 30,
        "高级软卧" to 21,
        "软卧" to 23,
        "动卧" to 33,
        "硬卧" to 28,
        "软座" to 24,
        "硬座" to 29,
        "无座" to 26,
    )

    fun today(): LocalDate = LocalDate.now(CN)

    /** 15-day presale window, mirrors adapter.validate_presale_date. */
    fun validatePresaleDate(date: String) {
        val target = try {
            LocalDate.parse(date)
        } catch (_: Exception) {
            throw RailError("日期须为 YYYY-MM-DD")
        }
        val delta = ChronoUnit.DAYS.between(today(), target)
        if (delta < 0) throw RailError("日期已过去")
        if (delta > 14) throw RailError("日期超出 15 天预售期")
    }

    /** Parse official queryG pipe rows into available-seat candidates. Mirrors adapter.parse_query_rows. */
    fun parseQueryRows(
        rows: List<String>,
        date: String,
        fromStation: String,
        toStation: String,
        fromCode: String,
        toCode: String,
    ): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for (row in rows) {
            val parts = row.split("|")
            if (parts.size < 34) continue
            if (parts[6] != fromCode || parts[7] != toCode) continue
            val trainNo = parts[3]
            val depart = parts[8]
            val arrive = parts[9]
            val duration = parts[10]
            if (parts[11] != "Y") continue
            for ((seat, index) in SEAT_INDEX) {
                val available = if (index < parts.size) parts[index] else ""
                if (available in setOf("", "无", "--", "*")) continue
                out += Candidate(
                    date = date,
                    trainNo = trainNo,
                    fromStation = fromStation,
                    toStation = toStation,
                    seat = seat,
                    priority = 100,
                    seatPriority = 0,
                    departTime = depart,
                    arriveTime = arrive,
                    duration = duration,
                    available = available,
                )
            }
        }
        return out
    }
}
