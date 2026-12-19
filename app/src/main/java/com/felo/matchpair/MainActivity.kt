package com.felo.matchpair

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var botSwitch: Switch
    private lateinit var bubbleSwitch: Switch
    private var updating = false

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

        status = TextView(this)
        status.textSize = 15f
        status.setPadding(0, pad / 2, 0, pad)
        root.addView(status)

        botSwitch = Switch(this)
        botSwitch.text = "Bot ON / OFF"
        botSwitch.textSize = 20f
        botSwitch.setPadding(0, pad / 2, 0, pad / 2)
        botSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updating) {
                val s = PairService.instance
                if (s == null) {
                    Toast.makeText(this, "Turn on the accessibility service first.", Toast.LENGTH_LONG).show()
                    refresh()
                } else {
                    s.setRunning(checked)
                }
            }
        }
        root.addView(botSwitch)

        bubbleSwitch = Switch(this)
        bubbleSwitch.text = "Show floating bubble"
        bubbleSwitch.textSize = 18f
        bubbleSwitch.setPadding(0, pad / 2, 0, pad)
        bubbleSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updating) {
                val s = PairService.instance
                if (s == null) {
                    getSharedPreferences("mp", MODE_PRIVATE).edit().putBoolean("bubble", checked).apply()
                } else {
                    s.setBubbleVisible(checked)
                }
            }
        }
        root.addView(bubbleSwitch)

        val lvlLabel = TextView(this)
        lvlLabel.textSize = 15f
        lvlLabel.text = "Levels per session, then Pause > Save and Exit > open the game again (0 = off):"
        root.addView(lvlLabel)

        val lvl = EditText(this)
        lvl.inputType = InputType.TYPE_CLASS_NUMBER
        lvl.setText(getSharedPreferences("mp", MODE_PRIVATE).getInt("levels", 20).toString())
        lvl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = s.toString().toIntOrNull() ?: return
                getSharedPreferences("mp", MODE_PRIVATE).edit().putInt("levels", v.coerceIn(0, 999)).apply()
            }
        })
        root.addView(lvl)

        val btn = Button(this)
        btn.text = "Open Accessibility settings"
        btn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(btn)

        val info = TextView(this)
        info.textSize = 14f
        info.setPadding(0, pad, 0, 0)
        info.text = "How to use: switch the bot ON here (or tap the bubble), then open the game. " +
            "It taps one tile of the matching pair, then NEXT / PLAY. After the number of levels above it " +
            "opens Pause > Save and Exit, goes back to the Match pair card on the reward-app home screen and starts again. " +
            "The level count starts at 0 when you switch the bot ON. " +
            "If a tap does not clear the board it retries with the other tile, then both.\n\n" +
            "Bubble: tap = ON/OFF, drag = move, long press = hide (bring it back with the switch above). " +
            "Under ON it shows what it sees: tile count with ? = not sure yet, * = tapped, btn = button.\n\n" +
            "If Android blocks the accessibility switch: App info > top-right menu > Allow restricted settings."
        root.addView(info)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val enabledList = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        val enabled = enabledList != null && enabledList.contains(packageName)
        val s = PairService.instance
        updating = true
        botSwitch.isChecked = s != null && s.isRunning()
        bubbleSwitch.isChecked = s?.isBubbleVisible()
            ?: getSharedPreferences("mp", MODE_PRIVATE).getBoolean("bubble", true)
        updating = false
        status.text = if (enabled) "Service: enabled" else "Service: not enabled yet (use the button below)"
    }
}
