package com.rye0115.railpilot.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Local logging: an in-memory ring buffer for the UI plus date-stamped files
 * under filesDir/logs (kept `keepDays` days). Every line passes Redact first.
 */
class AppLog(
    private val context: Context,
    private val capacity: Int = 400,
    private val keepDays: Int = 3,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val buffer = ArrayDeque<String>()
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> get() = _lines
    private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    fun log(level: String, message: String) {
        val safe = Redact.text(message)
        val line = "${LocalDateTime.now(ZoneOffset.ofHours(8)).format(stamp)} [$level] $safe"
        synchronized(lock) {
            buffer.addLast(line)
            while (buffer.size > capacity) buffer.removeFirst()
            _lines.value = buffer.toList()
        }
        scope.launch { appendFile(line) }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _lines.value = emptyList()
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                File(context.filesDir, "logs").deleteRecursively()
            }
        }
    }

    fun close() = scope.cancel()

    private suspend fun appendFile(line: String) = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            val today = LocalDate.now(ZoneOffset.ofHours(8))
            File(dir, "railpilot-$today.log").appendText(line + "\n")
            val cutoff = today.minusDays(keepDays.toLong())
            dir.listFiles()?.forEach { f ->
                val m = Regex("railpilot-(\\d{4}-\\d{2}-\\d{2})\\.log").find(f.name) ?: return@forEach
                val day = runCatching { LocalDate.parse(m.groupValues[1]) }.getOrNull()
                if (day != null && day.isBefore(cutoff)) f.delete()
            }
        } catch (_: Exception) {
        }
    }
}
