package com.rye0115.railpilot.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.rye0115.railpilot.MainActivity
import com.rye0115.railpilot.R
import com.rye0115.railpilot.web.RailWebView
import com.rye0115.railpilot.web.Scripts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

sealed interface TaskState {
    data object Idle : TaskState
    data class Watching(val deadlineAt: Long, val nextQueryAt: Long, val note: String) : TaskState
    data object Submitting : TaskState
    data class Hit(val summary: String, val at: Long) : TaskState
    data class Stopped(val reason: String) : TaskState
}

/**
 * Orchestrates the official-pages flow inside the WebView:
 * low-frequency query -> availability match -> one confirmed submission on
 * the visible official form. Mirrors core/booking.py + rail/checkout.py.
 */
class RailEngine(
    private val context: Context,
    val store: SecureStore,
    val log: AppLog,
    val web: RailWebView,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val taskState = MutableStateFlow<TaskState>(TaskState.Idle)
    val loginState = MutableStateFlow("未检测")
    val journey = MutableStateFlow<Journey?>(null)
    val plan = MutableStateFlow<WaitlistPlan?>(null)
    val lastQueryResults = MutableStateFlow<List<Candidate>>(emptyList())

    private var stationMap: Map<String, String>? = null
    private var watchJob: Job? = null

    private val channel = "ticket_hits"

    init {
        createNotificationChannel()
        scope.launch(Dispatchers.IO) {
            journey.value = store.loadJourney()
            plan.value = store.loadPlan()
            log.log("INFO", "RailPilot 已启动：加密配置加载完成。")
        }
    }

    // ---------- journey / plan state ----------

    fun updateJourney(transform: (Journey?) -> Journey) {
        val j = transform(journey.value)
        journey.value = j
        store.saveJourney(j)
        log.log("INFO", "行程已保存：${j.choices.size} 个候选，${j.passengers.size} 位乘车人")
    }

    fun removeChoice(index: Int) {
        val j = journey.value ?: return
        if (index !in j.choices.indices) return
        val new = j.copy(choices = j.choices.filterIndexed { i, _ -> i != index })
        journey.value = new
        store.saveJourney(new)
    }

    fun addChoice(candidate: Candidate) {
        try {
            val new = (journey.value ?: Journey()).add(candidate)
            journey.value = new
            store.saveJourney(new)
            log.log("INFO", "已加入行程：${candidate.trainNo} ${candidate.seat} ${candidate.date}")
        } catch (e: IllegalArgumentException) {
            throw RailError(e.message ?: "无法加入行程")
        }
    }

    fun generatePlan(cutoffAt: String, acceptNewTrains: Boolean) {
        val j = journey.value ?: throw RailError("行程为空，请先添加车次。")
        val p = try {
            WaitlistBuilder.buildPlan(j.choices, j.passengers, cutoffAt, acceptNewTrains, latestArrival = j.latest)
        } catch (e: WaitlistBuilder.WaitlistError) {
            throw RailError(e.message ?: "候补计划生成失败")
        }
        plan.value = p
        store.savePlan(p)
        log.log("INFO", "候补计划已生成：${p.orders.size} 单 / ${p.totalCombos} 组合，截止 ${p.cutoffAt}")
    }

    fun clearPlan() {
        plan.value = null
        store.savePlan(null)
        log.log("INFO", "候补计划已清除")
    }

    // ---------- watch task ----------

    fun startWatch(minutes: Int) {
        val j = journey.value
        if (j == null || j.choices.isEmpty()) {
            taskState.value = TaskState.Stopped("行程为空：请先保存行程并加入候选车次。")
            return
        }
        if (j.passengers.isEmpty()) {
            taskState.value = TaskState.Stopped("请先填写乘车人并保存行程。")
            return
        }
        if (watchJob?.isActive == true) return
        if (j.choices.any { store.hasSubmitClaim(fingerprint(it, j.passengers)) }) {
            taskState.value = TaskState.Stopped("该行程已有一次提交记录，为避免重复下单已拒绝启动。请在 12306 核对订单；确认后可在「自检与日志」页清除提交记录。")
            return
        }
        watchJob = scope.launch {
            try {
                runWatch(j, minutes)
            } catch (e: CancellationException) {
                if (taskState.value !is TaskState.Hit) taskState.value = TaskState.Stopped("已停止等待。")
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e::class.java.simpleName
                taskState.value = TaskState.Stopped(msg)
                log.log("ERROR", "任务中止：$msg")
            }
        }
    }

    fun stopWatch() {
        val job = watchJob
        if (job != null && job.isActive) {
            job.cancel()
        } else {
            taskState.value = TaskState.Stopped("当前没有运行中的任务。")
        }
    }

    private suspend fun runWatch(trip: Journey, minutes: Int) {
        if (minutes !in 1..180) throw RailError("等待时长须为 1 至 180 分钟。")
        val loggedIn = try {
            checkUser()
        } catch (e: Exception) {
            throw RailError("登录检测失败：${e.message}")
        }
        if (!loggedIn) throw RailError("请先在「12306」页扫码登录，再启动单次占座。")

        val deadline = SystemClock.elapsedRealtime() + minutes * 60_000L
        log.log("INFO", "开始低频查票（30 秒一轮，共 $minutes 分钟）：${trip.choices.size} 个候选 × ${trip.passengers.size} 人")
        var round = 0
        while (SystemClock.elapsedRealtime() < deadline && coroutineContext.isActive) {
            round++
            taskState.value = TaskState.Watching(deadline, SystemClock.elapsedRealtime() + 30_000, "第 $round 轮查询中…")
            val live = inventory(trip)
            if (!coroutineContext.isActive) break
            val choice = trip.choices.firstOrNull { trip.availability(it, live[it.key]).first }
            if (choice != null) {
                taskState.value = TaskState.Submitting
                log.log("INFO", "命中：${choice.trainNo} ${choice.seat} ${choice.date}")
                try {
                    submitOnce(choice, trip.passengers) {
                        store.addSubmitClaim(fingerprint(choice, trip.passengers))
                    }
                    val summary = "${choice.date} ${choice.trainNo} ${choice.seat}"
                    taskState.value = TaskState.Hit("单次提交已发出：$summary。请尽快在 12306 完成支付。", SystemClock.elapsedRealtime())
                    log.log("INFO", "单次提交已发出：$summary")
                    notifyHit("RailPilot 有票提醒", "$summary 已发出单次提交，请尽快完成支付。")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message ?: e::class.java.simpleName
                    taskState.value = TaskState.Stopped("单次提交中止：$msg 请在 12306 窗口手动处理。")
                    log.log("WARN", "单次提交中止：$msg")
                    notifyHit("RailPilot 提交未完成", "${choice.trainNo} ${choice.seat}：$msg 请手动核对。")
                }
                return
            }
            val remain = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
            val note = "第 $round 轮没有符合人数与到达时限的余票"
            log.log("INFO", note)
            taskState.value = TaskState.Watching(deadline, SystemClock.elapsedRealtime() + 30_000, "$note，30 秒后再查")
            delay(minOf(30_000L, remain).coerceAtLeast(100L))
        }
        if (coroutineContext.isActive) taskState.value = TaskState.Stopped("已到等待截止时间。")
    }

    /** Mirrors BookingService.inventory: one query per distinct route, 5s apart. */
    private suspend fun inventory(trip: Journey): Map<String, Candidate> {
        val today = LocalDate.now(Protocol12306.CN).toString()
        val routes = trip.choices.filter { it.date >= today }
            .map { Triple(it.date, it.fromStation, it.toStation) }
            .distinct()
        if (routes.isEmpty()) throw RailError("当前行程没有可查询的出发日期，请先从查票页添加新的车次。")
        val live = mutableMapOf<String, Candidate>()
        routes.forEachIndexed { index, route ->
            Protocol12306.validatePresaleDate(route.first)
            if (index > 0) delay(5000)
            val records = query(route.first, route.second, route.third)
            for (r in records) live[r.key] = r
        }
        return live
    }

    // ---------- official page interactions ----------

    suspend fun queryAndShow(date: String, from: String, to: String): List<Candidate> {
        val r = query(date, from, to)
        lastQueryResults.value = r
        return r
    }

    suspend fun query(date: String, from: String, to: String): List<Candidate> {
        Protocol12306.validatePresaleDate(date)
        ensureOrigin()
        val fromCode = stationCode(from)
        val toCode = stationCode(to)
        drain(web.queryChannel)
        withContext(Dispatchers.Main) { web.webView.evaluateJavascript(Scripts.query(date, fromCode, toCode), null) }
        val raw = withTimeoutOrNull(25_000) { web.queryChannel.receive() }
            ?: throw RailError("余票查询无响应，请稍后重试")
        val obj = try { JSONObject(raw) } catch (_: Exception) { throw RailError("余票查询返回异常") }
        if (!obj.optBoolean("ok")) {
            val http = obj.optInt("http", 0)
            throw RailError(if (http > 0) "余票查询 HTTP $http（可能需要登录或稍后再试）" else "余票查询失败，请稍后重试")
        }
        val arr = obj.optJSONArray("result") ?: throw RailError("余票返回的数据不完整，无法确认结果")
        val rows = (0 until arr.length()).map { arr.getString(it) }
        if (rows.any { it.split("|").size < 34 }) throw RailError("余票记录格式异常，无法确认余票")
        return Protocol12306.parseQueryRows(rows, date, from, to, fromCode, toCode)
    }

    suspend fun checkUser(): Boolean {
        ensureOrigin()
        drain(web.checkUserChannel)
        withContext(Dispatchers.Main) { web.webView.evaluateJavascript(Scripts.checkUser(), null) }
        val raw = withTimeoutOrNull(15_000) { web.checkUserChannel.receive() }
        if (raw == null) {
            loginState.value = "检测无响应"
            return false
        }
        val flag = try { JSONObject(raw).optBoolean("flag", false) } catch (_: Exception) { false }
        loginState.value = if (flag) "已登录（checkUser 通过）" else "未登录或已过期"
        log.log("INFO", "checkUser: ${loginState.value}")
        return flag
    }

    private suspend fun stationCode(name: String): String {
        val map = stationMap ?: run {
            ensureOrigin()
            drain(web.stationChannel)
            withContext(Dispatchers.Main) { web.webView.evaluateJavascript(Scripts.station, null) }
            val raw = withTimeoutOrNull(25_000) { web.stationChannel.receive() }
                ?: throw RailError("车站列表获取失败，请稍后重试")
            val obj = try { JSONObject(raw) } catch (_: Exception) { throw RailError("车站列表返回异常") }
            if (!obj.optBoolean("ok")) throw RailError("车站列表获取失败，请稍后重试")
            val text = obj.optString("text")
            val m = mutableMapOf<String, String>()
            for (match in Regex("@([a-z]+)\\|([^|]+)\\|([A-Z]+)\\|").findAll(text)) {
                m[match.groupValues[2]] = match.groupValues[3]
            }
            if (m.isEmpty()) throw RailError("车站列表解析失败")
            stationMap = m
            m
        }
        return map[name.trim()] ?: throw RailError("未知车站：$name")
    }

    private suspend fun ensureOrigin() {
        val url = withContext(Dispatchers.Main) { web.webView.url ?: "" }
        if (UrlPolicy.isAllowedUrl(url)) return
        loadOfficial(Protocol12306.LEFT_TICKET_URL)
    }

    fun openInWeb(url: String) {
        scope.launch {
            try {
                loadOfficial(url)
            } catch (e: Exception) {
                log.log("WARN", "打开页面失败：${e.message}")
            }
        }
    }

    private suspend fun loadOfficial(url: String) {
        if (!UrlPolicy.isAllowedUrl(url)) throw RailError("拒绝打开非 12306 地址")
        withContext(Dispatchers.Main) { web.webView.loadUrl(url) }
        withTimeoutOrNull(25_000) {
            web.pageFinished.first { it.startsWith(url.substringBefore("?")) }
        } ?: throw RailError("官方页面打开超时，请检查网络后重试")
        delay(500)
    }

    // ---------- single confirmed submission (mirrors rail/checkout.py) ----------

    private suspend fun submitOnce(c: Candidate, passengers: List<String>, claim: () -> Unit) {
        Protocol12306.validatePresaleDate(c.date)
        val fromCode = stationCode(c.fromStation)
        val toCode = stationCode(c.toStation)
        val fs = "${URLEncoder.encode(c.fromStation, "UTF-8")},$fromCode"
        val ts = "${URLEncoder.encode(c.toStation, "UTF-8")},$toCode"
        val page = "${Protocol12306.LEFT_TICKET_URL}?linktypeid=dc&fs=$fs&ts=$ts&date=${c.date}&flag=N,N,Y"
        loadOfficial(page)

        val row = pollDom(10_000, Scripts.findTrainRow(c.trainNo)) { it.optBoolean("ok") }
            ?: throw RailError("官方页面未找到唯一匹配的车次，请手动核对。")
        val stations = row.optJSONArray("stations")
            ?.let { a -> (0 until a.length()).map { a.getString(it) } }
            ?: emptyList()
        if (stations != listOf(c.fromStation, c.toStation)) throw RailError("当前车次或区间与行程不一致。")

        val clicked = evaluateJson(Scripts.clickBook(c.trainNo))
            ?: throw RailError("未能点击官方预订按钮，请在 12306 窗口手动完成。")
        if (!clicked.optBoolean("ok")) throw RailError("未能点击官方预订按钮，请在 12306 窗口手动完成。")

        val atConfirm = pollUntil(15_000) {
            withContext(Dispatchers.Main) { web.webView.url ?: "" }.contains("/otn/confirmPassenger/initDc")
        }
        if (!atConfirm) throw RailError("未到达官方单程确认页面，请完成登录或核验后重试。")

        delay(1000)
        val head = pollDom(10_000, Scripts.confirmHeading()) { it.optBoolean("ok") }
            ?: throw RailError("官方确认页读取失败，请手动核对。")
        if (!matchesRoute(head.optString("text"), c)) throw RailError("官方订单表单的日期、车次或车站与选择不符。")

        val picked = evaluateJson(Scripts.pickPassengers(passengers))
            ?: throw RailError("乘车人选择失败。")
        if (!picked.optBoolean("ok")) throw RailError("乘车人姓名未能唯一匹配，请在官方页面核对。")

        val seats = evaluateJson(Scripts.seatRows(c.seat))
            ?: throw RailError("席别选择失败。")
        if (!seats.optBoolean("ok")) throw RailError("官方表单没有唯一可选的${c.seat}，请手动核对。")
        if (seats.optInt("n", 0) != passengers.size) throw RailError("官方表单的乘车人数与所选人数不符。")
        val names = seats.optJSONArray("names")
            ?.let { a -> (0 until a.length()).map { a.getString(it).trim() } }
            ?: emptyList()
        if (names.sorted() != passengers.sorted()) throw RailError("官方表单的乘车人与行程不符。")

        val urlNow = withContext(Dispatchers.Main) { web.webView.url ?: "" }
        if (!urlNow.contains("/otn/confirmPassenger/initDc")) throw RailError("已离开官方确认页面，停止提交。")

        claim()
        val submitted = evaluateJson(Scripts.clickSubmitOrder())
            ?: throw RailError("订单提交失败。")
        if (!submitted.optBoolean("ok")) throw RailError("未能点击官方提交按钮，请手动完成。")

        val recap = pollDom(12_000, Scripts.recap(passengers.first())) { it.optBoolean("ok") }
            ?: throw RailError("官方页面出现验证或提示（未自动处理），请在 12306 窗口手动完成。")
        val recapText = recap.optString("text") // verified in memory only, never logged
        if (!matchesRoute(recapText, c) || listOf("自动分配", "替换", "改为").any { recapText.contains(it) })
            throw RailError("请人工核对官方最终确认页，客户端已停止提交。")
        if (recap.optInt("rows", -1) != passengers.size)
            throw RailError("最终确认页的乘车人或席别未完全匹配，请在官方页面核对。")

        val final = evaluateJson(Scripts.clickQrSubmit())
            ?: throw RailError("最终确认失败，请手动完成。")
        if (!final.optBoolean("ok")) throw RailError("未能完成最终确认，请在 12306 窗口手动完成。")
        log.log("INFO", "官方确认对话框核对通过，最终确认已点击一次。")
    }

    // ---------- small helpers ----------

    private suspend fun pollDom(timeoutMs: Long, script: String, predicate: (JSONObject) -> Boolean): JSONObject? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val o = evaluateJson(script)
            if (o != null && predicate(o)) return o
            delay(400)
        }
        return null
    }

    private suspend fun evaluateJson(script: String): JSONObject? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            web.webView.evaluateJavascript(script) { value ->
                val o = try {
                    if (!value.isNullOrEmpty() && value != "null") JSONObject(value) else null
                } catch (_: Exception) { null }
                if (cont.isActive) cont.resume(o)
            }
        }
    }

    private suspend fun pollUntil(timeoutMs: Long, check: suspend () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (check()) return true
            delay(300)
        }
        return false
    }

    /** Mirrors checkout._matches_route. */
    private fun matchesRoute(text: String, c: Candidate): Boolean {
        if (c.date !in text) return false
        val service = Regex("(?<![A-Z0-9])${Regex.escape(c.trainNo)}(?![A-Z0-9])").containsMatchIn(text)
        if (!service) return false
        val route = Regex(
            "(?<![\\u4e00-\\u9fff])${Regex.escape(c.fromStation)}站?(?![\\u4e00-\\u9fff]).*?" +
                "(?<![\\u4e00-\\u9fff])${Regex.escape(c.toStation)}站?(?![\\u4e00-\\u9fff])",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        return route.containsMatchIn(text)
    }

    fun fingerprint(c: Candidate, passengers: List<String>): String {
        val raw = JSONArray().put(c.key).put(JSONArray(passengers.sorted())).toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun drain(channel: Channel<String>) {
        while (channel.tryReceive().isSuccess) { /* drop stale results */ }
    }

    // ---------- login state / cleanup ----------

    /** Clears cookies, DOM storage and cache: the "login stays in WebView, not on disk" default. */
    fun clearLoginData() {
        scope.launch {
            withContext(Dispatchers.Main) {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
                WebStorage.getInstance().deleteAllData()
                web.webView.clearCache(true)
                web.webView.clearHistory()
            }
            loginState.value = "已清除登录态"
            log.log("INFO", "已清除 WebView 登录态与本地缓存（登录态默认不落盘）。")
        }
    }

    private fun createNotificationChannel() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(channel) != null) return
        val ch = NotificationChannel(
            channel,
            context.getString(R.string.channel_hits),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 250, 400, 250, 800)
            description = "有票命中或提交需要人工处理时提醒"
        }
        nm.createNotificationChannel(ch)
    }

    private fun notifyHit(title: String, text: String) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) {
            log.log("WARN", "通知权限未授予，仅应用内提醒：$text")
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_rail)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            nm.notify(1001, n)
        } catch (_: SecurityException) {
        }
    }

    fun shutdown() {
        scope.cancel()
    }
}
