package com.felo.matchpair

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad * 2, pad, pad)
        root.gravity = Gravity.TOP

        val title = TextView(this)
        title.text = "Match Pair Bot"
        title.textSize = 26f
        root.addView(title)

        val info = TextView(this)
        info.textSize = 15f
        info.setPadding(0, pad, 0, pad)
        info.text = "1. Tap the button below and turn on \"Match Pair Bot\" in Accessibility.\n\n" +
            "2. Open the Match pair game. A small round bubble (OFF) appears on screen.\n\n" +
            "3. Tap the bubble to turn it ON. It finds the one identical pair, taps one of the two tiles, " +
            "and taps NEXT / PLAY when they appear. Tap the bubble again to stop. " +
            "You can drag the bubble anywhere.\n\n" +
            "If Android blocks the switch (restricted setting): App info > top-right menu > " +
            "Allow restricted settings, then try again."
        root.addView(info)

        status = TextView(this)
        status.textSize = 16f
        status.setPadding(0, 0, 0, pad)
        root.addView(status)

        val btn = Button(this)
        btn.text = "Open Accessibility settings"
        btn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(btn)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        val on = enabled != null && enabled.contains(packageName)
        status.text = if (on) "Service: enabled. Open the game and tap the bubble." else "Service: not enabled yet."
    }
}
