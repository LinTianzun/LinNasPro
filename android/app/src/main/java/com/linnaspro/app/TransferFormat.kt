package com.linnaspro.app

import java.util.Locale

/**
 * 传输进度的统一文案:详细到「已完成 / 总量」和速度,
 * 例如 `5.0 MB / 100.0 MB · 12.3 MB/s`。
 * 纯逻辑,便于单元测试。
 */
object TransferFormat {

    /** A-17:体积文案只有一份实现 —— 见 [FileFormat.size]。 */
    fun size(bytes: Long): String = FileFormat.size(bytes)

    fun speed(bytesPerSec: Long): String =
        if (bytesPerSec <= 0) "--" else size(bytesPerSec) + "/s"

    /** 详细进度:`5.0 MB / 100.0 MB · 42%`。 */
    fun progress(done: Long, total: Long): String {
        if (total <= 0) return size(done)
        val pct = ((done.toDouble() / total) * 100).toInt().coerceIn(0, 100)
        return "${size(done)} / ${size(total)} · $pct%"
    }

    /** 带速度的详细进度:`5.0 MB / 100.0 MB · 12.3 MB/s`。 */
    fun progressWithSpeed(done: Long, total: Long, bytesPerSec: Long): String {
        val base = progress(done, total)
        return if (bytesPerSec > 0) "$base · ${speed(bytesPerSec)}" else base
    }
}
