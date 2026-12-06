package com.rye0115.railpilot.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rye0115.railpilot.core.Protocol12306
import com.rye0115.railpilot.core.TaskState
import kotlinx.coroutines.delay

@Composable
fun AppRoot(scope: AppScope, keepScreenOn: (Boolean) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val taskState by scope.engine.taskState.collectAsState()
    val login by scope.engine.loginState.collectAsState()
    val blocked by scope.web.blockedHosts.collectAsState()

    val busy = taskState is TaskState.Watching || taskState is TaskState.Submitting
    LaunchedEffect(busy) { keepScreenOn(busy) }
    LaunchedEffect(taskState) {
        if (taskState is TaskState.Submitting || taskState is TaskState.Hit) tab = 1
    }

    val webView = scope.web.webView
    BackHandler(enabled = tab == 1 && webView.canGoBack()) { webView.goBack() }

    Scaffold(
        topBar = {
            Column {
                StatusRow(login = login, taskState = taskState, blockedCount = blocked.size)
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("控制台") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("12306") })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("自检与日志") })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            // Always attached (JS keeps polling while other tabs are shown);
            // hidden behind an opaque overlay when another tab is active.
            AndroidView(
                factory = { scope.web.webView },
                modifier = Modifier.fillMaxSize().alpha(if (tab == 1) 1f else 0f),
            )
            if (tab != 1) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (tab) {
                        0 -> ConsoleScreen(scope, onOpenWeb = { tab = 1 })
                        else -> DiagnosticsScreen(scope)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    WebViewBar(scope)
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StatusRow(login: String, taskState: TaskState, blockedCount: Int) {
    val busy = taskState is TaskState.Watching || taskState is TaskState.Submitting
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(busy) {
        while (busy) {
            delay(1000)
            now = SystemClock.elapsedRealtime()
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("登录：$login", style = MaterialTheme.typography.labelSmall)
            Text("白名单已拦截域名：$blockedCount", style = MaterialTheme.typography.labelSmall)
        }
        Text(
            taskSummary(taskState, now),
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
        )
    }
}

private fun taskSummary(taskState: TaskState, now: Long): String = when (val t = taskState) {
    is TaskState.Watching -> {
        val remain = ((t.deadlineAt - now) / 1000).coerceAtLeast(0)
        val next = ((t.nextQueryAt - now) / 1000).coerceAtLeast(0)
        "监控中 · 剩余 ${remain / 60} 分 ${remain % 60} 秒 · 下轮 ${next} 秒 · ${t.note}"
    }
    TaskState.Submitting -> "正在核对官方表单并提交一次…"
    is TaskState.Hit -> t.summary
    is TaskState.Stopped -> t.reason
    TaskState.Idle -> "空闲"
}

@Composable
private fun WebViewBar(scope: AppScope) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = { scope.engine.openInWeb(Protocol12306.LEFT_TICKET_URL) }) { Text("查票页") }
            TextButton(onClick = { scope.engine.openInWeb(Protocol12306.LOGIN_URL) }) { Text("扫码登录") }
            TextButton(onClick = { scope.web.webView.reload() }) { Text("刷新") }
            TextButton(onClick = { scope.engine.clearLoginData() }) { Text("清除登录态") }
        }
    }
}
