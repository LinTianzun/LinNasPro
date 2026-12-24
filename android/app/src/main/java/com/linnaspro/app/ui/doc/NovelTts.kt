package com.linnaspro.app.ui.doc

import androidx.compose.runtime.mutableIntStateOf

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

enum class NovelTtsState { Initializing, Ready, Unavailable }

/**
 * 听书用的系统 TTS 封装(TextToSpeech,不是在线音源)。
 * 所有状态用 Compose State 暴露;回调统一切回主线程,避免在 binder 线程改状态。
 */
@Stable
class NovelTtsEngine(context: Context) {
    var state by mutableStateOf(NovelTtsState.Initializing)
        private set
    var speaking by mutableStateOf(false)
        private set
    /** 当前朗读到段内的字符偏移(绝对位置,已包含起始偏移),用于 ±15 秒精确跳转。 */
    var charOffset by mutableIntStateOf(0)
        private set
    var onDone: (() -> Unit)? = null
    var onError: (() -> Unit)? = null

    private val appCtx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var activeId: String? = null
    private var seq = 0L
    private var started = false
    private var baseOffset = 0

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post {
                if (utteranceId != null && utteranceId == activeId) speaking = true
            }
        }

        /** API 26+ 的朗读范围回调,给出本次朗读文本中的实际字符位置(相对起始偏移需加上 baseOffset)。 */
        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            main.post {
                if (utteranceId != null && utteranceId == activeId && start >= 0) {
                    charOffset = baseOffset + start
                }
            }
        }

        override fun onDone(utteranceId: String?) {
            main.post {
                if (utteranceId != null && utteranceId == activeId) {
                    activeId = null
                    speaking = false
                    onDone?.invoke()
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            main.post {
                if (utteranceId != null && utteranceId == activeId) {
                    activeId = null
                    speaking = false
                    onError?.invoke()
                }
            }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            main.post {
                if (utteranceId != null && utteranceId == activeId) {
                    activeId = null
                    speaking = false
                    onError?.invoke()
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        try {
            tts = TextToSpeech(appCtx) { status ->
                main.post {
                    if (status == TextToSpeech.SUCCESS) {
                        tts?.setOnUtteranceProgressListener(listener)
                        state = NovelTtsState.Ready
                    } else {
                        state = NovelTtsState.Unavailable
                    }
                }
            }
        } catch (_: Exception) {
            state = NovelTtsState.Unavailable
        }
    }

    /**
     * 朗读一段文字;中文优先跟随设置,引擎不支持所选语言时回退中文。
     * [startOffset] 为这段文字在所属段落内的起始字符偏移,用于暂停续播 / ±15 秒跳转。
     */
    fun speak(text: String, rate: Float, zhOnly: Boolean, startOffset: Int = 0): Boolean {
        val engine = tts
        if (engine == null || state != NovelTtsState.Ready || text.isBlank()) return false
        return try {
            engine.setSpeechRate(rate.coerceIn(0.4f, 3.0f))
            val wanted = if (zhOnly) Locale.CHINA else Locale.getDefault()
            val res = engine.setLanguage(wanted)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallback = engine.setLanguage(Locale.CHINA)
                if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                    state = NovelTtsState.Unavailable
                    return false
                }
            }
            val id = "novel-" + (++seq).toString()
            activeId = id
            speaking = true
            baseOffset = startOffset.coerceAtLeast(0)
            charOffset = baseOffset
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 停止朗读但保留当前字符位置,便于暂停后从原位置续播。 */
    fun stop() {
        activeId = null
        speaking = false
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    /** 彻底停止并回到段首(退出听书 / 手动停止时调用)。 */
    fun resetPosition() {
        charOffset = 0
        baseOffset = 0
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        started = false
        state = NovelTtsState.Unavailable
    }
}