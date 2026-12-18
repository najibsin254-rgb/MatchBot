package com.felo.matchpair

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

class PairService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PairService? = null
        private const val POLL_MS = 700L
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null

    @Volatile
    private var running = false

    @Volatile
    private var busy = false

    // state below is only touched from the worker thread (or reset while stopped)
    private var candKey: String? = null
    private var candSig: FloatArray? = null
    private var lastActKey: String? = null
    private var lastActSig: FloatArray? = null
    private var lastActTime = 0L
    private var btnSeen = 0
    private var lastBtnTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        addBubble()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopBot()
        removeBubble()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        instance = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ bubble

    private fun addBubble() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val dm = resources.displayMetrics
        val size = (52 * dm.density).toInt()

        val tv = TextView(this)
        tv.text = "OFF"
        tv.setTextColor(Color.WHITE)
        tv.textSize = 12f
        tv.gravity = Gravity.CENTER

        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 0
        lp.y = (dm.heightPixels * 0.45f).toInt()

        tv.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var ox = 0
            var oy = 0
            var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX
                        sy = e.rawY
                        ox = lp.x
                        oy = lp.y
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - sx).toInt()
                        val dy = (e.rawY - sy).toInt()
                        if (abs(dx) > 12 || abs(dy) > 12) moved = true
                        if (moved) {
                            lp.x = ox + dx
                            lp.y = oy + dy
                            wm.updateViewLayout(v, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) toggle()
                    }
                }
                return true
            }
        })

        bubble = tv
        paintBubble()
        wm.addView(tv, lp)
    }

    private fun removeBubble() {
        val v = bubble
        if (v != null) {
            try {
                windowManager?.removeView(v)
            } catch (e: Exception) {
            }
        }
        bubble = null
    }

    private fun paintBubble() {
        val tv = bubble ?: return
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(if (running) Color.parseColor("#E61B5E20") else Color.parseColor("#E6B71C1C"))
        tv.background = bg
        tv.text = if (running) "ON" else "OFF"
    }

    private fun toggle() {
        if (running) stopBot() else startBot()
    }

    // --------------------------------------------------------------- loop

    private fun startBot() {
        candKey = null
        candSig = null
        lastActKey = null
        lastActSig = null
        lastActTime = 0L
        btnSeen = 0
        lastBtnTime = 0L
        running = true
        paintBubble()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun stopBot() {
        running = false
        main.removeCallbacks(tick)
        paintBubble()
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            if (!busy) {
                busy = true
                capture()
            }
            main.postDelayed(this, POLL_MS)
        }
    }

    private fun capture() {
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                worker,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        handleShot(result)
                    }

                    override fun onFailure(errorCode: Int) {
                        busy = false
                    }
                }
            )
        } catch (e: Exception) {
            busy = false
        }
    }

    private fun handleShot(result: AccessibilityService.ScreenshotResult) {
        try {
            val hb = result.hardwareBuffer
            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
            hb.close()
            hw?.recycle()
            if (bmp == null) return
            val fw = bmp.width
            val fh = bmp.height
            val full = IntArray(fw * fh)
            bmp.getPixels(full, 0, fw, 0, 0, fw, fh)
            bmp.recycle()
            val tw = Detector.W
            val th = fh * tw / fw
            val px = Detector.downscale(full, fw, fh, tw, th)
            val scale = fw / tw.toFloat()
            val found = Detector.analyze(px, tw, th)
            decide(found, scale)
        } catch (e: Throwable) {
            // ignore this frame
        } finally {
            busy = false
        }
    }

    private fun decide(f: Detector.Found?, scale: Float) {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        if (f == null) {
            candKey = null
            candSig = null
            btnSeen = 0
            return
        }
        if (f.kind == Detector.PAIR) {
            btnSeen = 0
            val cs = candSig
            val stable = f.key == candKey && cs != null && Detector.rms(f.sig, cs) < 12f
            candKey = f.key
            candSig = f.sig
            if (!stable) return // need the same board in two polls in a row

            val ls = lastActSig
            val sameBoard = f.key == lastActKey && ls != null && Detector.rms(f.sig, ls) < 12f
            if (sameBoard && now - lastActTime < 5000L) return // waiting for the next round

            lastActKey = f.key
            lastActSig = f.sig
            lastActTime = now
            tapOne(f.x1 * scale, f.y1 * scale) // only one tile of the pair
        } else {
            candKey = null
            candSig = null
            btnSeen++
            if (btnSeen < 2 || now - lastBtnTime < 2500L) return
            btnSeen = 0
            lastBtnTime = now
            tapOne(f.x1 * scale, f.y1 * scale)
        }
    }

    // ------------------------------------------------------------- taps

    private fun tapTwo(x1: Float, y1: Float, x2: Float, y2: Float) {
        val p1 = Path()
        p1.moveTo(x1, y1)
        val p2 = Path()
        p2.moveTo(x2, y2)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 60L))
            .addStroke(GestureDescription.StrokeDescription(p2, 240L, 60L))
            .build()
        main.post { dispatchGesture(g, null, null) }
    }

    private fun tapOne(x: Float, y: Float) {
        val p = Path()
        p.moveTo(x, y)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0L, 60L))
            .build()
        main.post { dispatchGesture(g, null, null) }
    }
}
