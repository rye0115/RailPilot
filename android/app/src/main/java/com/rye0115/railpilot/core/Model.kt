package com.rye0115.railpilot.core

import org.json.JSONArray
import org.json.JSONObject

class RailError(message: String) : Exception(message)

/** Parse "HH:MM" into minutes since midnight; null when invalid. Mirrors planner.parse_hhmm. */
fun parseHhmm(value: String): Int? {
    val v = value.trim()
    if (v.isEmpty()) return null
    val m = Regex("^(\\d{1,2}):(\\d{2})$").find(v) ?: return null
    val h = m.groupValues[1].toIntOrNull() ?: return null
    val mi = m.groupValues[2].toIntOrNull() ?: return null
    if (h !in 0..23 || mi !in 0..59) return null
    return h * 60 + mi
}

/** Parse comma-separated passenger names. Mirrors journey.passenger_names. */
fun parsePassengers(text: String): List<String> {
    val names = text.split(',', '，', '、', ';', '；', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    if (names.isEmpty() || names.size > 19 || names.toSet().size != names.size)
        throw RailError("请填写 1 至 19 个不同的乘车人姓名，以逗号分隔。")
    return names
}

data class Candidate(
    val date: String,
    val trainNo: String,
    val fromStation: String,
    val toStation: String,
    val seat: String,
    val priority: Int = 100,
    val seatPriority: Int = 0,
    val departTime: String = "",
    val arriveTime: String = "",
    val duration: String = "",
    val available: String = "",
) {
    val key: String get() = "$date|$trainNo|$fromStation|$toStation|$seat"

    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date)
        put("train_no", trainNo)
        put("from_station", fromStation)
        put("to_station", toStation)
        put("seat", seat)
        put("priority", priority)
        put("seat_priority", seatPriority)
        put("depart_time", departTime)
        put("arrive_time", arriveTime)
        put("duration", duration)
        put("available", available)
    }

    companion object {
        fun fromJson(o: JSONObject): Candidate = Candidate(
            date = o.optString("date"),
            trainNo = o.optString("train_no"),
            fromStation = o.optString("from_station"),
            toStation = o.optString("to_station"),
            seat = o.optString("seat"),
            priority = o.optInt("priority", 100),
            seatPriority = o.optInt("seat_priority", 0),
            departTime = o.optString("depart_time"),
            arriveTime = o.optString("arrive_time"),
            duration = o.optString("duration"),
            available = o.optString("available"),
        )
    }
}

data class Journey(
    val choices: List<Candidate> = emptyList(),
    val passengers: List<String> = emptyList(),
    val latest: String = "",
) {
    /** Mirrors Journey.add: same route only, dedupe by key. */
    fun add(candidate: Candidate): Journey {
        choices.firstOrNull()?.let { first ->
            if (first.fromStation != candidate.fromStation || first.toStation != candidate.toStation)
                throw IllegalArgumentException("同一行程的出发站和到达站须一致。")
        }
        if (choices.any { it.key == candidate.key }) return this
        return copy(choices = choices + candidate)
    }

    /** Mirrors Journey.availability: returns (enough tickets, human message). */
    fun availability(candidate: Candidate, live: Candidate?): Pair<Boolean, String> {
        if (live == null || live.key != candidate.key) return false to "尚未查到此席别的余票"
        if (latest.isNotEmpty()) {
            val limit = parseHhmm(latest) ?: return false to "请按 HH:MM 填写最晚到达时间"
            val arrival = parseHhmm(live.arriveTime) ?: return false to "到达时间待核实"
            val departure = parseHhmm(live.departTime) ?: return false to "到达时间待核实"
            if (!Regex("^\\d+:\\d{2}$").matches(live.duration)) return false to "到达时间待核实"
            val parts = live.duration.split(":")
            val hours = parts[0].toInt()
            val minutes = parts[1].toInt()
            if (minutes >= 60 || departure + hours * 60 + minutes >= 1440 || arrival > limit)
                return false to "超出出发当日的到达时限"
        }
        val count = passengers.size
        if (count == 0) return false to "请填写乘车人"
        if (live.available == "有") return true to "有票，具体张数以官方确认为准"
        if (live.available.isNotEmpty() && live.available.all { it.isDigit() }) {
            val tickets = live.available.toInt()
            return (tickets >= count) to "余 $tickets 张，需 $count 张"
        }
        return false to "官方显示：${live.available.ifEmpty { "待核实" }}"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("choices", JSONArray().apply { choices.forEach { put(it.toJson()) } })
        put("passengers", JSONArray(passengers))
        put("latest", latest)
    }

    companion object {
        fun fromJson(o: JSONObject): Journey = Journey(
            choices = o.optJSONArray("choices")?.let { a ->
                (0 until a.length()).map { Candidate.fromJson(a.getJSONObject(it)) }
            } ?: emptyList(),
            passengers = o.optJSONArray("passengers")?.let { a ->
                (0 until a.length()).map { a.getString(it) }
            } ?: emptyList(),
            latest = o.optString("latest"),
        )
    }
}

data class WaitlistCombo(val date: String, val trainNo: String, val seat: String, val priority: Int)

data class WaitlistOrder(
    val index: Int,
    val dates: List<String>,
    val combos: List<WaitlistCombo>,
    val passengers: List<String>,
)

data class WaitlistPlan(
    val orders: List<WaitlistOrder>,
    val totalCombos: Int,
    val cutoffAt: String,
    val acceptNewTrains: Boolean,
    val warnings: List<String>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("orders", JSONArray().apply {
            orders.forEach { o ->
                put(JSONObject().apply {
                    put("index", o.index)
                    put("dates", JSONArray(o.dates))
                    put("combos", JSONArray().apply {
                        o.combos.forEach { c ->
                            put(JSONObject().apply {
                                put("date", c.date)
                                put("train_no", c.trainNo)
                                put("seat", c.seat)
                                put("priority", c.priority)
                            })
                        }
                    })
                    put("passengers", JSONArray(o.passengers))
                })
            }
        })
        put("total_combos", totalCombos)
        put("cutoff_at", cutoffAt)
        put("accept_new_trains", acceptNewTrains)
        put("warnings", JSONArray(warnings))
    }

    companion object {
        fun fromJson(o: JSONObject): WaitlistPlan = WaitlistPlan(
            orders = o.optJSONArray("orders")?.let { a ->
                (0 until a.length()).map { i ->
                    val oo = a.getJSONObject(i)
                    WaitlistOrder(
                        index = oo.optInt("index"),
                        dates = oo.optJSONArray("dates")?.let { d ->
                            (0 until d.length()).map { d.getString(it) }
                        } ?: emptyList(),
                        combos = oo.optJSONArray("combos")?.let { cc ->
                            (0 until cc.length()).map { k ->
                                val c = cc.getJSONObject(k)
                                WaitlistCombo(
                                    c.optString("date"), c.optString("train_no"),
                                    c.optString("seat"), c.optInt("priority", 100),
                                )
                            }
                        } ?: emptyList(),
                        passengers = oo.optJSONArray("passengers")?.let { p ->
                            (0 until p.length()).map { p.getString(it) }
                        } ?: emptyList(),
                    )
                }
            } ?: emptyList(),
            totalCombos = o.optInt("total_combos", 0),
            cutoffAt = o.optString("cutoff_at"),
            acceptNewTrains = o.optBoolean("accept_new_trains", true),
            warnings = o.optJSONArray("warnings")?.let { w ->
                (0 until w.length()).map { w.getString(it) }
            } ?: emptyList(),
        )
    }
}
