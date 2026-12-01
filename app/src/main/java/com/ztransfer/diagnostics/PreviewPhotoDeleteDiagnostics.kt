package com.ztransfer.diagnostics

import com.ztransfer.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

internal object PreviewPhotoDeleteDiagnostics {
    private const val MAX_LINES = 120
    private val nextAttempt = AtomicInteger()
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    fun begin(summary: String): (String) -> Unit {
        if (!BuildConfig.DEBUG) return {}
        val attempt = nextAttempt.incrementAndGet()
        val startedAt = System.nanoTime()
        val record: (String) -> Unit = { event ->
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            _lines.update { (it + "#$attempt +${elapsedMs}ms $event").takeLast(MAX_LINES) }
        }
        record(summary)
        return record
    }

    /** Catalog-order evidence shares the delete log so testers export a single file. */
    fun note(event: String) {
        if (!BuildConfig.DEBUG) return
        _lines.update { lines ->
            val line = "[scan] $event"
            if (lines.lastOrNull() == line) lines else (lines + line).takeLast(MAX_LINES)
        }
    }

    fun report(): String = _lines.value.joinToString("\n")
        .ifEmpty { "暂无删除诊断。请在照片预览中操作一次后返回查看。" }

    fun clear() {
        _lines.value = emptyList()
    }
}
