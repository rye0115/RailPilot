package com.rye0115.railpilot.core

import java.time.OffsetDateTime

/**
 * Waitlist plan builder.
 * Mirrors railpilot/core/waitlist.py: official limits are
 * 6 orders x 3 dates x 60 combos x 19 passengers.
 */
object WaitlistBuilder {

    class WaitlistError(message: String) : Exception(message)

    /** Mirrors planner.feasible: latest-arrival filter only. */
    fun feasible(candidate: Candidate, latestArrival: String): Boolean {
        if (latestArrival.isNotEmpty()) {
            val arrive = parseHhmm(candidate.arriveTime)
            val latest = parseHhmm(latestArrival)
            if (arrive != null && latest != null && arrive > latest) return false
        }
        return true
    }

    fun buildPlan(
        candidates: List<Candidate>,
        passengers: List<String>,
        cutoffAt: String,
        acceptNewTrains: Boolean = true,
        maxOrders: Int = 6,
        maxDatesPerOrder: Int = 3,
        maxCombosPerOrder: Int = 60,
        maxPassengersPerOrder: Int = 19,
        latestArrival: String = "",
    ): WaitlistPlan {
        if (passengers.isEmpty()) throw WaitlistError("at least one passenger is required")
        try {
            OffsetDateTime.parse(cutoffAt)
        } catch (_: Exception) {
            throw WaitlistError("截止时间须为含时区的日期时间，例如 2027-02-10T18:00:00+08:00")
        }
        if (maxOrders < 1 || maxDatesPerOrder < 1 || maxCombosPerOrder < 1) throw WaitlistError("limits must be positive")

        val clean = candidates.distinctBy { it.key }.filter { feasible(it, latestArrival) }
        if (clean.isEmpty()) throw WaitlistError("no feasible candidates")

        val sorted = clean.sortedWith(
            compareBy(
                { it.priority },
                { it.seatPriority },
                { it.date },
                { it.departTime.ifEmpty { "99:99" } },
                { it.trainNo },
                { it.seat },
            )
        )
        val dates = sorted.map { it.date }.distinct().sorted()
        val passengerGroups = passengers.chunked(maxPassengersPerOrder)

        val orders = mutableListOf<WaitlistOrder>()
        val warnings = mutableListOf<String>()
        outer@ for (dateGroup in dates.chunked(maxDatesPerOrder)) {
            val dateSet = dateGroup.toSet()
            val group = sorted.filter { it.date in dateSet }
            for (comboGroup in group.chunked(maxCombosPerOrder)) {
                for (paxGroup in passengerGroups) {
                    orders += WaitlistOrder(
                        index = orders.size + 1,
                        dates = comboGroup.map { it.date }.distinct().sorted(),
                        combos = comboGroup.map { WaitlistCombo(it.date, it.trainNo, it.seat, it.priority) },
                        passengers = paxGroup,
                    )
                    if (orders.size >= maxOrders) break@outer
                }
            }
        }

        if (orders.isEmpty()) throw WaitlistError("no orders could be built from candidates")
        val totalCombos = orders.sumOf { it.combos.size }
        val dropped = clean.size * passengerGroups.size - totalCombos
        if (dropped > 0) warnings += "已达 $maxOrders 单上限，有 $dropped 个乘客组与车次席别组合未纳入计划。"
        val plan = WaitlistPlan(orders.toList(), totalCombos, cutoffAt, acceptNewTrains, warnings.toList())
        validatePlan(plan, maxOrders, maxDatesPerOrder, maxCombosPerOrder, maxPassengersPerOrder)
        return plan
    }

    fun validatePlan(
        plan: WaitlistPlan,
        maxOrders: Int = 6,
        maxDatesPerOrder: Int = 3,
        maxCombosPerOrder: Int = 60,
        maxPassengersPerOrder: Int = 19,
    ) {
        if (plan.orders.isEmpty()) throw WaitlistError("plan has no orders")
        if (plan.orders.size > maxOrders) throw WaitlistError("too many orders: ${plan.orders.size} > $maxOrders")
        for (order in plan.orders) {
            if (order.dates.size > maxDatesPerOrder) throw WaitlistError("order ${order.index}: too many dates")
            if (order.combos.size > maxCombosPerOrder) throw WaitlistError("order ${order.index}: too many combos")
            if (order.passengers.size > maxPassengersPerOrder) throw WaitlistError("order ${order.index}: too many passengers")
            if (order.combos.isEmpty() || order.passengers.isEmpty()) throw WaitlistError("order ${order.index}: empty combos/passengers")
            val comboDates = order.combos.map { it.date }.toSet()
            if (!order.dates.toSet().containsAll(comboDates)) throw WaitlistError("order ${order.index}: combo date not listed")
        }
    }
}
