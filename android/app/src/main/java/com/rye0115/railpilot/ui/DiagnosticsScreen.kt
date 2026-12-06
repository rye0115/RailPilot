package com.rye0115.railpilot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rye0115.railpilot.core.CheckResult
import com.rye0115.railpilot.core.Doctor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagnosticsScreen(scope: AppScope) {
    var checks by remember { mutableStateOf<List<CheckResult>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var claims by remember { mutableStateOf(-1) }
    var clearClaimsConfirm by remember { mutableStateOf(false) }
    val blocked by scope.web.blockedHosts.collectAsState()
    val logs by scope.log.lines.collectAsState()
    val cs = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        running = true
        checks = Doctor.runChecks(scope.context, scope.store, scope.web.guardActive, blocked.size)
        claims = withContext(Dispatchers.IO) { scope.store.submitClaimCount() }
        running = false
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            "安全自检（runtime 项已实际验证，设计项由代码结构保证）",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !running,
                            onClick = {
                                cs.launch {
                                    running = true
                                    checks = Doctor.runChecks(scope.context, scope.store, scope.web.guardActive, blocked.size)
                                    running = false
                                }
                            },
                        ) { Text(if (running) "检测中…" else "重新自检") }
                    }
                    checks.forEach { c ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                if (c.ok) "✓" else "✗",
                                color = if (c.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(
                                    c.name + if (c.runtimeVerified) "" else "（设计保证）",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (c.detail.isNotBlank()) {
                                    Text(c.detail, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    if (checks.isEmpty() && running) {
                        Text("自检运行中…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("已拦截的外部域名（仅记录主机名）", style = MaterialTheme.typography.titleMedium)
                    if (blocked.isEmpty()) {
                        Text("暂无：当前仅有 *.12306.cn 的请求被放行。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        blocked.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("提交记录（防重复下单）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (claims < 0) "读取中…"
                        else "当前设备已记录 $claims 次单次提交指纹；有记录的行程不会再次自动提交。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (claims > 0) {
                        TextButton(onClick = { clearClaimsConfirm = true }) { Text("清除提交记录（确认订单已核对后）") }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row {
                        Text("本地日志（已自动脱敏）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        val clipboard = LocalClipboardManager.current
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(logs.joinToString("\n")))
                        }) { Text("复制") }
                        TextButton(onClick = { scope.log.clear() }) { Text("清除") }
                    }
                    val listState = rememberLazyListState()
                    LaunchedEffect(logs.size) {
                        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().height(340.dp),
                    ) {
                        items(logs) { line ->
                            Text(
                                line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                "RailPilot Android v0.2.0 · 单账号 · 仅扫码登录 · 不自动支付 · 不绕过验证码 · " +
                    "登录态仅存于 WebView（退出自动清除）· 本地数据经 Android Keystore 加密 · 无遥测",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }

    if (clearClaimsConfirm) {
        AlertDialog(
            onDismissRequest = { clearClaimsConfirm = false },
            title = { Text("清除提交记录？") },
            text = { Text("请先在 12306 核对订单：无未支付订单或已确认后，再清除。清除后同行程可重新启动监控。") },
            confirmButton = {
                TextButton(onClick = {
                    cs.launch {
                        withContext(Dispatchers.IO) { scope.store.clearSubmitClaims() }
                        claims = withContext(Dispatchers.IO) { scope.store.submitClaimCount() }
                    }
                    clearClaimsConfirm = false
                }) { Text("确认清除") }
            },
            dismissButton = { TextButton(onClick = { clearClaimsConfirm = false }) { Text("取消") } },
        )
    }
}
