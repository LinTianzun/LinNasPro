package com.linnaspro.app.ui.player

import android.content.Context
import android.media.AudioManager
import android.view.GestureDetector
import android.view.MotionEvent

/**
 * 视频区手势控制器(C③ 从 `PlayerController` 抽出,行为 1:1)。
 *
 * 负责:单击/双击/长按识别(交给 [GestureDetector])、上下滑动调音量/亮度、
 * 左右滑动预览进度并在松手时提交。它不持有播放器与 View,所有副作用都由外部回调完成,
 * 因此可以单独构造与阅读;判定与换算本身的纯计算在 `PlayerGestureMath.kt`。
 */
internal class PlayerGestureController(
    context: Context,
    private val isLandscape: () -> Boolean,
    private val videoWidth: () -> Int,
    private val videoHeight: () -> Int,
    private val sensitivity: () -> Float,
    private val brightSensitivity: () -> Float,
    private val startVolume: () -> Int,
    private val maxVolume: () -> Int,
    private val setVolume: (Int) -> Unit,
    private val startBrightness: () -> Float,
    private val setBrightness: (Float) -> Unit,
    private val positionMs: () -> Long,
    private val durationMs: () -> Long,
    private val onSeekCommit: (Long) -> Unit,
    private val onHint: (String) -> Unit,
    private val onSingleTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onLongPressStart: () -> Unit,
    private val onLongPressEnd: () -> Unit,
    private val onTouchEnd: () -> Unit,
) {
    private val detector: GestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                touchDownX = e.x
                touchDownY = e.y
                touchMode = 0
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                onDoubleTap()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                onLongPressStart()
            }
        },
    )

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchStartVol = 0
    private var touchStartBright = 0f
    private var touchMode = 0 // 0 未判定 1 音量 2 亮度 3 水平拖动
    private var seekPreview: Long? = null

    /** 由 Compose 的 `pointerInteropFilter` 原样转交 MotionEvent(视频区局部坐标)。 */
    fun onTouch(ev: MotionEvent): Boolean {
        detector.onTouchEvent(ev)
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                touchStartVol = startVolume()
                touchStartBright = startBrightness()
                touchMode = 0
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - touchDownX
                val dy = ev.y - touchDownY
                // v1.8.1:竖屏也支持左右滑动调进度(左右滑动优先于上下滑动)
                if (portraitVerticalIgnored(dx, dy, isLandscape())) return true
                if (touchMode == 0) touchMode = gestureModeFor(dx, dy, touchDownX, videoWidth())
                val areaH = videoHeight().coerceAtLeast(1).toFloat()
                val areaW = videoWidth().coerceAtLeast(1).toFloat()
                when (touchMode) {
                    1 -> { // 音量
                        val max = maxVolume()
                        val nv = volumeTarget(touchStartVol, dy, areaH, max, sensitivity())
                        setVolume(nv)
                        onHint("音量 $nv / $max")
                    }

                    2 -> { // 亮度
                        val nb = brightnessTarget(touchStartBright, dy, areaH, brightSensitivity())
                        setBrightness(nb)
                        onHint("亮度 ${(nb * 100).toInt()}%")
                    }

                    3 -> { // 水平拖动进度(松手生效)
                        val total = durationMs().coerceAtLeast(1)
                        val rawDeltaMs = (dx / areaW * total).toLong()
                        val target = seekTargetFor(positionMs(), dx, areaW, total)
                        // v1.8.1:提示同时给出目标时间与偏移量,滑动时一目了然
                        onHint(seekHintFor(target, rawDeltaMs, formatClock(target)))
                        seekPreview = target
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onLongPressEnd()
                if (touchMode == 3) {
                    seekPreview?.let { target ->
                        onSeekCommit(target)
                        seekPreview = null
                    }
                }
                touchMode = 0
                onTouchEnd()
            }
        }
        return true
    }
}
