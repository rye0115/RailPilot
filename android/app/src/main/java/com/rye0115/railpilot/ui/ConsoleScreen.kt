package com.rye0115.railpilot.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.rye0115.railpilot.core.Candidate
import com.rye0115.railpilot.core.Journey
import com.rye0115.railpilot.core.Protocol12306
import com.rye0115.railpilot.core.RailError
import com.rye0115.railpilot.core.TaskState
import com.rye0115.railpilot.core.parsePassengers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private data class TrainView(
    val trainNo: String,
    val depart: String,
    val arrive: String,
    val duration: String,
    val seats: List<Pair<String, String>>,
)

@Composable
fun ConsoleScreen(scope: AppScope, onOpenWeb: () -> Unit) {
    val engine = scope.engine
    val context = LocalContext.current

    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(Protocol12306.today().toString()) }
    var passengers by rememberSaveable { mutableStateOf("") }
    var latest by rememberSaveable { mutableStateOf("") }
    var watchMinutes by rememberSaveable { mutableStateOf(15) }

    val journey by engine.journey.collectAsState()
    val plan by engine.plan.collectAsState()
    val results by engine.lastQueryResults.collectAsState()
    val taskState by engine.taskState.collectAsState()
    val cs = rememberCoroutineScope()

    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var addFor by remember { mutableStateOf<TrainView?>(null) }
    var showDateDialog by remember { mutableStateOf(false) }
    var showPlanDialog by remember { mutableStateOf(false) }
    var querying by remember { mutableStateOf(false) }
    var prefilled by remember { mutableStateOf(false) }

    val busy = taskState is TaskState.Watching || taskState is TaskState.Submitting

    LaunchedEffect(journey) {
        val j = journey ?: return@LaunchedEffect
        if (!prefilled && from.isBlank() && j.choices.isNotEmpty()) {
            from = j.choices.first().fromStation
            to = j.choices.first().toStation
            passengers = j.passengers.joinToString("，")
            latest = j.latest
            prefilled = true
        }
    }

    val trains: List<TrainView> = remember(results) {
        val map = linkedMapOf<String, TrainView>()
        results.forEach { c ->
            val cur = map[c.trainNo]
            if (cur == null) {
                map[c.trainNo] = TrainView(c.trainNo, c.departTime, c.arriveTime, c.duration, listOf(c.seat to c.available))
            } else {
                map[c.trainNo] = cur.copy(seats = cur.seats + (c.seat to c.available))
            }
        }
        map.values.toList()
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) info = "未授予通知权限；命中时将只有应用内提醒。"
    }

    fun maybeRequestPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun doQuery() {
        cs.launch {
            querying = true
            try {
                engine.queryAndShow(date, from.trim(), to.trim())
                info = "查询完成：共 ${engine.lastQueryResults.value.size} 条有席位记录"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "查询失败"
            } finally {
                querying = false
            }
        }
    }

    fun doSave() {
        try {
            if (from.isBlank() || to.isBlank()) throw RailError("请填写出发站和到达站。")
            val pax = parsePassengers(passengers)
            engine.updateJourney { old ->
                Journey(choices = old?.choices ?: emptyList(), passengers = pax, latest = latest.trim())
            }
            info = "行程与乘车人已保存（加密存储）"
        } catch (e: Exception) {
            error = e.message ?: "保存失败"
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("行程", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = from, onValueChange = { from = it },
                            label = { Text("出发站") }, singleLine = true, modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = to, onValueChange = { to = it },
                            label = { Text("到达站") }, singleLine = true, modifier = Modifier.weight(1f),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = date, onValueChange = {}, readOnly = true,
                            label = { Text("出发日期") }, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { showDateDialog = true }) { Text("选日期") }
                    }
                    OutlinedTextField(
                        value = passengers, onValueChange = { passengers = it },
                        label = { Text("乘车人（逗号分隔，1-19 人，仅存姓名）") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = latest, onValueChange = { latest = it },
                        label = { Text("当日最晚到达（HH:MM，可空）") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { doSave() }) { Text("保存行程") }
                        OutlinedButton(onClick = { doQuery() }, enabled = !querying) {
                            Text(if (querying) "查询中…" else "查询余票")
                        }
                    }
                }
            }
        }

        if (trains.isNotEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("查票结果（${trains.size} 车次有席位）", style = MaterialTheme.typography.titleMedium)
                        trains.forEach { t ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${t.trainNo}  ${t.depart} — ${t.arrive}", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        t.seats.joinToString("   ") { (s, a) -> "$s $a" },
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                TextButton(onClick = { addFor = t }) { Text("加入行程") }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("我的行程", style = MaterialTheme.typography.titleMedium)
                    val j = journey
                    if (j == null || j.choices.isEmpty()) {
                        Text("暂无候选车次。先在上方查票并「加入行程」。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        j.choices.forEachIndexed { i, c ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${i + 1}. ${c.trainNo} · ${c.seat} · ${c.date}", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${c.fromStation} → ${c.toStation}  ${c.departTime}-${c.arriveTime}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                TextButton(onClick = { engine.removeChoice(i) }) { Text("移除") }
                            }
                        }
                        Text(
                            "乘车人：${j.passengers.joinToString("、").ifEmpty { "未填写" }}" +
                                if (j.latest.isNotEmpty()) " · 最晚到达 ${j.latest}" else "",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Button(
                        enabled = (journey?.choices?.isNotEmpty() == true),
                        onClick = { showPlanDialog = true },
                    ) { Text("生成候补计划") }
                }
            }
        }

        val currentPlan = engine.plan.value
        if (currentPlan != null) {
            val p = currentPlan
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("候补计划（本地编排）", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${p.orders.size} 单 / ${p.totalCombos} 组合 · 截止 ${p.cutoffAt}" +
                                if (p.acceptNewTrains) " · 接受新增列车" else " · 不接受新增列车",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        p.orders.forEach { o ->
                            Text(
                                "#${o.index} 日期 ${o.dates.joinToString("/")} · ${o.combos.size} 组合 · 乘车人 ${o.passengers.joinToString("、")}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        p.warnings.forEach {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                        Text(
                            "候补需在官方渠道人工提交；本应用只做本地编排，不代提候补。",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        TextButton(onClick = { engine.clearPlan() }) { Text("清除计划") }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("有票时提交一次", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "按行程优先顺序每 30 秒低频查票；命中后在官方页面核对日期、车次、区间、乘车人与席别，全部一致才提交一次。" +
                            "支付与验证码由你人工完成；超时、重启或重复点击都不会自动重发。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("等待 ${watchMinutes} 分钟")
                        Slider(
                            value = watchMinutes.toFloat(),
                            onValueChange = { watchMinutes = it.toInt().coerceIn(1, 180) },
                            valueRange = 1f..180f,
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = {
                            maybeRequestPermission()
                            engine.startWatch(watchMinutes)
                        }) { Text("启动监控") }
                        OutlinedButton(enabled = busy, onClick = { engine.stopWatch() }) { Text("停止") }
                        TextButton(onClick = {
                            cs.launch {
                                try {
                                    val ok = engine.checkUser()
                                    info = if (ok) "checkUser 通过，已登录" else "未登录或已过期，请先扫码"
                                } catch (e: Exception) {
                                    error = e.message
                                }
                            }
                        }) { Text("检测登录") }
                    }
                    TaskStatusView(taskState)
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { engine.openInWeb(Protocol12306.LOGIN_URL); onOpenWeb() },
                        modifier = Modifier.weight(1f),
                    ) { Text("扫码登录") }
                    OutlinedButton(
                        onClick = { engine.openInWeb(Protocol12306.LEFT_TICKET_URL); onOpenWeb() },
                        modifier = Modifier.weight(1f),
                    ) { Text("查票页") }
                    OutlinedButton(
                        onClick = { engine.clearLoginData() },
                        modifier = Modifier.weight(1f),
                    ) { Text("清除登录态") }
                }
                Text(
                    "登录态仅存于 WebView，退出应用自动清除；所有网络请求仅放行 *.12306.cn。",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }

    if (showDateDialog) {
        DatePickDialog(
            current = date,
            onPick = { date = it; showDateDialog = false },
            onDismiss = { showDateDialog = false },
        )
    }

    if (showPlanDialog) {
        PlanDialog(
            onGenerate = { cutoff, acceptNew ->
                showPlanDialog = false
                try {
                    engine.generatePlan(cutoff, acceptNew)
                    info = "候补计划已生成"
                } catch (e: Exception) {
                    error = e.message ?: "生成失败"
                }
            },
            onDismiss = { showPlanDialog = false },
        )
    }

    addFor?.let { t ->
        AddSeatsDialog(
            t = t,
            onConfirm = { seats ->
                try {
                    seats.forEach { (seat, avail) ->
                        engine.addChoice(
                            Candidate(
                                date = date,
                                trainNo = t.trainNo,
                                fromStation = from.trim(),
                                toStation = to.trim(),
                                seat = seat,
                                departTime = t.depart,
                                arriveTime = t.arrive,
                                duration = t.duration,
                                available = avail,
                            ),
                        )
                    }
                    info = "已加入 ${seats.size} 个席别"
                } catch (e: Exception) {
                    error = e.message ?: "加入失败"
                }
                addFor = null
            },
            onDismiss = { addFor = null },
        )
    }

    error?.let { msg ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("操作失败") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("知道了") } },
        )
    }

    info?.let { msg ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("提示") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { info = null }) { Text("知道了") } },
        )
    }
}

@Composable
private fun TaskStatusView(taskState: TaskState) {
    val busy = taskState is TaskState.Watching || taskState is TaskState.Submitting
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(busy) {
        while (busy) {
            delay(1000)
            now = SystemClock.elapsedRealtime()
        }
    }
    val (text, color) = when (val t = taskState) {
        is TaskState.Watching -> {
            val remain = ((t.deadlineAt - now) / 1000).coerceAtLeast(0)
            val next = ((t.nextQueryAt - now) / 1000).coerceAtLeast(0)
            "监控中 · 剩余 ${remain / 60} 分 ${remain % 60} 秒 · 下轮 ${next} 秒\n${t.note}" to
                MaterialTheme.colorScheme.primary
        }
        TaskState.Submitting -> "正在核对官方表单并提交一次…" to MaterialTheme.colorScheme.primary
        is TaskState.Hit -> t.summary to MaterialTheme.colorScheme.primary
        is TaskState.Stopped -> t.reason to MaterialTheme.colorScheme.error
        TaskState.Idle -> "空闲：保存行程并加入候选车次后，可启动监控。" to Color.Unspecified
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val initial = runCatching {
        LocalDate.parse(current).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
    }.getOrNull()
    val state = rememberDatePickerState(initialSelectedDateMillis = initial)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val millis = state.selectedDateMillis
                if (millis != null) {
                    val d = Instant.ofEpochMilli(millis).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
                    onPick(d.toString())
                } else {
                    onDismiss()
                }
            }) { Text("确定") }
        },
    ) {
        DatePicker(state = state)
    }
}

@Composable
private fun PlanDialog(onGenerate: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var cutoff by remember {
        mutableStateOf(LocalDate.now(Protocol12306.CN).plusDays(1).toString() + "T18:00:00+08:00")
    }
    var acceptNew by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("生成候补计划") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "官方限额：6 单 × 3 日期 × 60 组合 × 19 人。计划仅本地编排，请到官方渠道人工提交候补。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = cutoff,
                    onValueChange = { cutoff = it },
                    label = { Text("截止时间（ISO8601，含 +08:00）") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("接受新增列车")
                    Switch(checked = acceptNew, onCheckedChange = { acceptNew = it })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onGenerate(cutoff.trim(), acceptNew) }) { Text("生成") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AddSeatsDialog(t: TrainView, onConfirm: (List<Pair<String, String>>) -> Unit, onDismiss: () -> Unit) {
    var selected by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入行程：${t.trainNo}") },
        text = {
            Column {
                Text("${t.depart} — ${t.arrive}（${t.duration}）", style = MaterialTheme.typography.labelSmall)
                t.seats.forEach { (seat, avail) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = seat in selected,
                            onCheckedChange = { b -> selected = if (b) selected + seat else selected - seat },
                        )
                        Text("$seat（$avail）")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = { onConfirm(t.seats.filter { it.first in selected }) }) {
                Text("加入")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
