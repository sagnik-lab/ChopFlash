package com.chopflash.app

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class MainActivity : AppCompatActivity() {
    private lateinit var torchIcon: TextView
    private lateinit var torchState: TextView
    private lateinit var gestureButton: MaterialButton
    private lateinit var sensitivity: Slider
    private lateinit var intervalInput: TextInputEditText
    private lateinit var strobeButton: MaterialButton
    private var enabled = false
    private var torchOn = false
    private var strobing = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            torchOn = intent?.getBooleanExtra(ChopService.EXTRA_TORCH, false) ?: false
            renderTorch()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        val filter = IntentFilter(ChopService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(statusReceiver, filter)
        checkCameraPermission()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(24))
            setBackgroundColor(0xFF101510.toInt())
        }
        scroll.addView(page)

        page.addView(TextView(this).apply {
            text = "ChopFlash"
            textSize = 27f
            setTextColor(0xFFF1F5ED.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
        })
        page.addView(TextView(this).apply {
            text = "CHOP-CHOP FLASHLIGHT"
            textSize = 11f
            letterSpacing = .16f
            setTextColor(0xFFB7C3B4.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(5), 0, dp(18))
        })

        torchIcon = TextView(this).apply {
            text = "⚡"
            textSize = 72f
            gravity = Gravity.CENTER
            setTextColor(0xFF839080.toInt())
            setPadding(0, dp(12), 0, dp(4))
        }
        page.addView(torchIcon)
        torchState = TextView(this).apply {
            text = "TORCH OFF"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFDCE5D8.toInt())
        }
        page.addView(torchState)

        val manual = MaterialButton(this).apply {
            text = "  POWER  ·  TOGGLE TORCH"
            isAllCaps = false
            setOnClickListener { send(ChopService.ACTION_TOGGLE) }
        }
        page.addView(manual, matchWrap(dp(58)).apply { topMargin = dp(20); bottomMargin = dp(22) })

        section(page, "GESTURE DETECTION")
        gestureButton = MaterialButton(this).apply {
            text = "Enable chop gesture"
            isAllCaps = false
            setOnClickListener {
                if (!enabled) {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED) checkCameraPermission()
                    else {
                        enabled = true
                        send(ChopService.ACTION_START)
                        text = "Disable chop gesture"
                    }
                } else {
                    enabled = false
                    send(ChopService.ACTION_STOP)
                    text = "Enable chop gesture"
                }
            }
        }
        page.addView(gestureButton, matchWrap(dp(52)))

        page.addView(TextView(this).apply {
            text = "Sensitivity"
            textSize = 16f
            setTextColor(0xFFE2E9DE.toInt())
            setPadding(0, dp(22), 0, dp(4))
        })
        sensitivity = Slider(this).apply {
            valueFrom = 1f
            valueTo = 10f
            stepSize = 1f
            value = 5f
            addOnChangeListener { _, value, _ ->
                getSharedPreferences("settings", MODE_PRIVATE).edit()
                    .putFloat("sensitivity", value).apply()
                send(ChopService.ACTION_CONFIG)
            }
        }
        page.addView(sensitivity, matchWrap(dp(44)))

        section(page, "STROBE BLINKER")
        val inputLayout = TextInputLayout(this).apply {
            hint = "Interval in milliseconds"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxStrokeColor(0xFFB7F397.toInt())
        }
        intervalInput = TextInputEditText(inputLayout.context).apply {
            setText("100")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(0xFFF1F5ED.toInt())
        }
        inputLayout.addView(intervalInput)
        page.addView(inputLayout, matchWrap(dp(68)).apply { bottomMargin = dp(12) })

        strobeButton = MaterialButton(this).apply {
            text = "Start strobe"
            isAllCaps = false
            setOnClickListener {
                val ms = intervalInput.text?.toString()?.toLongOrNull()
                if (ms == null || ms !in 20L..10000L) {
                    intervalInput.error = "Enter 20–10000 ms"
                    return@setOnClickListener
                }
                getSharedPreferences("settings", MODE_PRIVATE).edit().putLong("strobe_ms", ms).apply()
                strobing = !strobing
                send(if (strobing) ChopService.ACTION_STROBE_START else ChopService.ACTION_STROBE_STOP)
                text = if (strobing) "Stop strobe" else "Start strobe"
            }
        }
        page.addView(strobeButton, matchWrap(dp(52)))

        page.addView(TextView(this).apply {
            text = "Background operation"
            textSize = 16f
            setTextColor(0xFFE2E9DE.toInt())
            setPadding(0, dp(24), 0, dp(8))
        })
        val battery = MaterialButton(this).apply {
            text = "Allow background running"
            isAllCaps = false
            setOnClickListener { requestBackgroundAllowance() }
        }
        page.addView(battery, matchWrap(dp(50)))
        page.addView(TextView(this).apply {
            text = "Keep the ongoing notification visible. Xiaomi may also require ChopFlash to be set to No restrictions in Battery saver and enabled in Autostart."
            textSize = 12f
            setTextColor(0xFFADB9AA.toInt())
            setPadding(0, dp(10), 0, 0)
        })
        setContentView(scroll)
        renderTorch()
    }

    private fun section(parent: LinearLayout, name: String) {
        parent.addView(TextView(this).apply {
            text = name
            textSize = 12f
            letterSpacing = .12f
            setTextColor(0xFFB7F397.toInt())
            setPadding(0, dp(8), 0, dp(8))
        })
    }

    private fun renderTorch() {
        torchIcon.text = if (torchOn) "🔦" else "⚡"
        torchIcon.setTextColor(if (torchOn) 0xFFB7F397.toInt() else 0xFF839080.toInt())
        torchState.text = if (torchOn) "TORCH ON  ·  LIGHTING" else "TORCH OFF"
    }

    private fun checkCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 10)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 10 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Camera permission granted", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestBackgroundAllowance() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            } else {
                Toast.makeText(this, "Battery optimization is already disabled for ChopFlash", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun send(action: String) {
        val i = Intent(this, ChopService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this, i) else startService(i)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun matchWrap(h: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)

    override fun onDestroy() {
        unregisterReceiver(statusReceiver)
        super.onDestroy()
    }
}
