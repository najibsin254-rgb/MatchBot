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
import android.widget.Toast
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

class PairService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PairService? = null
        private const val MIN_INTERVAL_MS = 335L   // Android limits screenshots to about 3 per second
        // screen positions (fractions of the screen) measured from the recording
        private const val PAUSE_X = 0.09f
        private const val PAUSE_Y = 0.07f
        private const val RETRY_MS = 900L         // board still there this long after a tap -> tap again
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("mp", MODE_PRIVATE) }

    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null
    private var awakeView: View? = null

    @Volatile
    private var running = false

    @Volatile
    private var busy = false

    @Volatile
    private var captureStart = 0L

    @Volatile
    private var status = ""

    // worker-thread state
    private var fullBuf = IntArray(0)
    private var candKey: String? = null
    private var candSig: FloatArray? = null
    private var lastActKey: String? = null
    private var lastActSig: FloatArray? = null
    private var lastActTime = 0L
    private var attempt = 0
    private var btnSeen = 0
    private var lastBtnTime = 0L

    // auto cycle: play N levels -> pause -> Save and Exit -> open the game again
    private var levels = 0
    private var winCounted = false
    private var noWin = 0
    private var phase = 0 // 0 playing, 1 wait for next board, 2 pause tapped, 3 Save and Exit tapped, 4 on home, 5 game card tapped
    private var phaseTime = 0L
    private var homeSeen = 0
    private var cardTry = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        if (prefs.getBoolean("bubble", true)) addBubble()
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

    // ----------------------------------------------- controls (used by the app)

    fun isRunning(): Boolean = running

    fun setRunning(on: Boolean) {
        if (on) startBot() else stopBot()
    }

    fun isBubbleVisible(): Boolean = bubble != null

    fun setBubbleVisible(visible: Boolean) {
        prefs.edit().putBoolean("bubble", visible).apply()
        if (visible) addBubble() else removeBubble()
    }

    // ------------------------------------------------------------ bubble

    private fun addBubble() {
        if (bubble != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val dm = resources.displayMetrics
        val size = (46 * dm.density).toInt()

        val tv = TextView(this)
        tv.text = "OFF"
        tv.setTextColor(Color.WHITE)
        tv.textSize = 11f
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
        lp.y = (dm.heightPixels * 0.20f).toInt()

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
                        if (!moved) {
                            if (e.eventTime - e.downTime >= 600L) {
                                main.post { hideByLongPress() }
                            } else {
                                toggle()
                            }
                        }
                    }
                }
                return true
            }
        })

        bubble = tv
        paintBubble()
        wm.addView(tv, lp)
    }

    /** Invisible 1px window with FLAG_KEEP_SCREEN_ON: the screen never sleeps while the bot is ON. */
    private fun keepAwake(on: Boolean) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        if (on) {
            if (awakeView != null) return
            val v = View(this)
            val lp = WindowManager.LayoutParams(
                1,
                1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            try {
                wm.addView(v, lp)
                awakeView = v
            } catch (e: Exception) {
            }
        } else {
            val v = awakeView
            awakeView = null
            if (v != null) {
                try {
                    wm.removeView(v)
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun removeBubble() {
        val v = bubble
        bubble = null
        if (v != null) {
            try {
                windowManager?.removeView(v)
            } catch (e: Exception) {
            }
        }
    }

    private fun hideByLongPress() {
        setBubbleVisible(false)
        Toast.makeText(this, "Bubble hidden. Show it again in the Match Pair Bot app.", Toast.LENGTH_LONG).show()
    }

    private fun paintBubble() {
        val tv = bubble ?: return
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(if (running) Color.parseColor("#E61B5E20") else Color.parseColor("#E6B71C1C"))
        tv.background = bg
        val st = status
        tv.text = if (running) (if (st.isEmpty()) "ON" else "ON\n" + st) else "OFF"
    }

    private fun setStatus(s: String) {
        if (s != status) {
            status = s
            main.post { paintBubble() }
        }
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
        attempt = 0
        btnSeen = 0
        lastBtnTime = 0L
        levels = 0
        winCounted = false
        noWin = 0
        phase = 0
        homeSeen = 0
        cardTry = 0
        status = ""
        running = true
        keepAwake(true)
        paintBubble()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun stopBot() {
        running = false
        keepAwake(false)
        main.removeCallbacks(tick)
        paintBubble()
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            if (busy && now - captureStart > 2500L) busy = false // lost callback watchdog
            if (!busy && now - captureStart >= MIN_INTERVAL_MS) {
                busy = true
                captureStart = now
                capture()
            }
            main.postDelayed(this, 20L)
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
            if (fullBuf.size != fw * fh) fullBuf = IntArray(fw * fh)
            bmp.getPixels(fullBuf, 0, fw, 0, 0, fw, fh)
            bmp.recycle()
            val tw = Detector.W
            val th = fh * tw / fw
            val px = Detector.downscale(fullBuf, fw, fh, tw, th)
            val scale = fw / tw.toFloat()
            val found = Detector.analyze(px, tw, th)
            val sc = Detector.screen(px, tw, th)
            decide(found, scale, sc, fw.toFloat(), fh.toFloat())
        } catch (e: Throwable) {
            // ignore this frame
        } finally {
            busy = false
        }
    }

    private fun decide(f: Detector.Found?, scale: Float, sc: Detector.Screen, fw: Float, fh: Float) {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        val target = prefs.getInt("levels", 20)

        if (sc.win) noWin = 0 else {
            noWin++
            if (noWin >= 2) winCounted = false
        }

        // reward-app home screen while the bot is ON: go back into the game
        if (phase == 0 && target > 0) {
            if (sc.home) {
                homeSeen++
                if (homeSeen >= 3) {
                    phase = 4
                    phaseTime = now
                }
            } else {
                homeSeen = 0
            }
        }

        if (phase != 0) {
            runCycle(sc, scale, fw, fh, now)
            return
        }

        if (f == null) {
            candKey = null
            candSig = null
            btnSeen = 0
            setStatus("")
            return
        }

        if (f.kind == Detector.UNSURE) {
            candKey = null
            candSig = null
            btnSeen = 0
            setStatus("" + levels + ":" + f.tiles + "?")
            return
        }

        if (f.kind == Detector.PAIR) {
            btnSeen = 0
            val cs = candSig
            val stable = f.key == candKey && cs != null && Detector.rms(f.sig, cs) < 12f
            candKey = f.key
            candSig = f.sig

            val ls = lastActSig
            val sameBoard = f.key == lastActKey && ls != null && Detector.rms(f.sig, ls) < 12f
            if (sameBoard) {
                if (now - lastActTime < RETRY_MS) return // give the tap time to work
                attempt++                                  // the tap did not work: try something else
            } else {
                if (!f.immediate && !stable) return        // not sure yet: wait for a second look
                attempt = 0
            }

            lastActKey = f.key
            lastActSig = f.sig
            lastActTime = now
            val x1 = f.x1 * scale
            val y1 = f.y1 * scale
            val x2 = f.x2 * scale
            val y2 = f.y2 * scale
            // 1st try: one tile. If that does not clear the board: the other tile, then both tiles.
            when (attempt % 3) {
                0 -> tapOne(x1, y1)
                1 -> tapOne(x2, y2)
                else -> tapTwo(x1, y1, x2, y2)
            }
            setStatus("" + levels + ":" + f.tiles + "*")
            return
        }

        // button (PLAY / NEXT)
        candKey = null
        candSig = null
        btnSeen++
        setStatus("btn")
        if (now - lastBtnTime < 900L) return
        val big = f.x2 >= Detector.W * 0.55f
        if (!big && btnSeen < 2) return
        btnSeen = 0
        lastBtnTime = now
        tapOne(f.x1 * scale, f.y1 * scale)
        if (sc.win && !winCounted) {
            winCounted = true
            levels++
            setStatus("L" + levels)
            if (target > 0 && levels >= target) {
                phase = 1
                phaseTime = now
            }
        }
    }

    /** The exit-and-relaunch routine. Runs instead of the normal logic while phase != 0. */
    private fun runCycle(sc: Detector.Screen, scale: Float, fw: Float, fh: Float, now: Long) {
        candKey = null
        candSig = null
        lastActKey = null
        lastActSig = null
        setStatus("p" + phase)
        when (phase) {
            1 -> { // 20th level done, next board is loading: open the pause menu
                if (sc.home) {
                    phase = 4
                    phaseTime = now
                } else if (!sc.win && now - phaseTime > 1600L) {
                    tapOne(PAUSE_X * fw, PAUSE_Y * fh)
                    phase = 2
                    phaseTime = now
                }
            }
            2 -> { // waiting for the pause menu
                if (sc.home) {
                    phase = 4
                    phaseTime = now
                } else if (sc.pause) {
                    tapOne(sc.saveX * scale, sc.saveY * scale)
                    phase = 3
                    phaseTime = now
                } else if (now - phaseTime > 2200L) {
                    tapOne(PAUSE_X * fw, PAUSE_Y * fh)
                    phaseTime = now
                }
            }
            3 -> { // Save and Exit tapped, waiting for the home screen
                if (sc.home) {
                    phase = 4
                    phaseTime = now
                } else if (sc.pause && now - phaseTime > 2000L) {
                    tapOne(sc.saveX * scale, sc.saveY * scale)
                    phaseTime = now
                } else if (!sc.pause && now - phaseTime > 9000L) {
                    phase = 1
                    phaseTime = now - 1600L
                }
            }
            4 -> { // on the home screen: tap the Match pair card (then the Recent Games icon as backup)
                if (sc.home && now - phaseTime > 1200L) {
                    if (cardTry % 2 == 0) tapOne(0.50f * fw, 0.58f * fh) else tapOne(0.14f * fw, 0.365f * fh)
                    cardTry++
                    phase = 5
                    phaseTime = now
                }
            }
            5 -> { // waiting for the game to open
                if (!sc.home) {
                    levels = 0
                    winCounted = false
                    cardTry = 0
                    btnSeen = 0
                    lastBtnTime = 0L
                    phase = 0
                } else if (now - phaseTime > 4000L) {
                    phase = 4
                    phaseTime = now - 1200L
                }
            }
        }
    }

    // ------------------------------------------------------------- taps

    private fun tapTwo(x1: Float, y1: Float, x2: Float, y2: Float) {
        val p1 = Path()
        p1.moveTo(x1, y1)
        val p2 = Path()
        p2.moveTo(x2, y2)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 30L))
            .addStroke(GestureDescription.StrokeDescription(p2, 100L, 30L))
            .build()
        main.post { dispatchGesture(g, null, null) }
    }

    private fun tapOne(x: Float, y: Float) {
        val p = Path()
        p.moveTo(x, y)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0L, 30L))
            .build()
        main.post { dispatchGesture(g, null, null) }
    }
}
