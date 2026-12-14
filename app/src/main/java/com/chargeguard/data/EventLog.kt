package com.chargeguard.data

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 事件环形缓冲 + JSONL 落盘（02 文档 §2、08 文档 §5）。
 *
 * - 容量 300 条，超出覆盖最旧；内存环形缓冲为真源，落盘是它的快照。
 * - 字段 `ts`（ISO8601 带偏移的本地时间）/ `code` / `level`（info|warn|error）/ `detail`。
 * - 写盘由**单写线程**串行执行，调用方只做内存追加，不阻塞状态机。
 * - 文件为 null 时只保留内存缓冲（JVM 测试与 P2 无文件场景）。
 */
class EventLog(
    private val file: File? = null,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val zone: ZoneId = ZoneId.systemDefault()
) {

    enum class Level(val wire: String) {
        INFO("info"),
        WARN("warn"),
        ERROR("error")
    }

    data class Entry(val at: Instant, val code: String, val level: Level, val detail: String?)

    private val buffer = ArrayDeque<Entry>()
    private val lock = Any()

    private val writer: ExecutorService? = file?.let {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, WRITER_THREAD_NAME).apply { isDaemon = true }
        }
    }

    fun append(at: Instant, code: String, level: Level = Level.INFO, detail: String? = null) {
        val limit = capacity.coerceAtLeast(1)
        synchronized(lock) {
            while (buffer.size >= limit) buffer.removeFirst()
            buffer.addLast(Entry(at, code, level, detail))
        }
        writer?.execute { write() }
    }

    fun snapshot(): List<Entry> = synchronized(lock) { buffer.toList() }

    fun clear() {
        synchronized(lock) { buffer.clear() }
        writer?.execute { write() }
    }

    /** 等待已提交的写盘任务全部完成（测试断言与 onDestroy 收尾用） */
    fun awaitIdle(timeoutMillis: Long = 5000L): Boolean {
        val executor = writer ?: return true
        val future = executor.submit { write() }
        return runCatching {
            future.get(timeoutMillis, TimeUnit.MILLISECONDS)
            true
        }.getOrDefault(false)
    }

    fun shutdown() {
        writer?.shutdown()
    }

    private fun write() {
        val target = file ?: return
        val lines = synchronized(lock) { buffer.toList() }.map(::toLine)
        runCatching {
            target.parentFile?.mkdirs()
            target.bufferedWriter(Charsets.UTF_8).use { out ->
                lines.forEach { line ->
                    out.write(line)
                    out.newLine()
                }
            }
        }
    }

    private fun toLine(entry: Entry): String = buildString {
        append("{\"ts\":\"").append(ISO.format(entry.at.atZone(zone))).append("\",")
        append("\"code\":\"").append(escape(entry.code)).append("\",")
        append("\"level\":\"").append(entry.level.wire).append("\",")
        append("\"detail\":").append(entry.detail?.let { "\"${escape(it)}\"" } ?: "null")
        append("}")
    }

    private fun escape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    companion object {
        const val DEFAULT_CAPACITY: Int = 300
        private const val WRITER_THREAD_NAME = "event-log-writer"
        private val ISO: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    }
}