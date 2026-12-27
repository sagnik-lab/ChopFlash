package com.chopflash.app

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.R as MaterialR

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var camera: CameraManager
    private var torchId: String? = null
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var hero: MaterialCardView
    private lateinit var heroIcon: ImageView
    private lateinit var heroRing: View
    private lateinit var torchState: TextView
    private lateinit var torchHint: TextView
    private lateinit var shakeSwitch: MaterialSwitch
    private lateinit var sensitivity: Slider
    private lateinit var chips: ChipGroup
    private lateinit var intervalLayout: TextInputLayout
    private lateinit var intervalInput: TextInputEditText
    private lateinit var strobeButton: MaterialButton
    private lateinit var batteryButton: MaterialButton

    private var torchOn = false
    private var heroLit: Boolean? = null
    private var heroBg = 0
    private var heroFg = 0
    private var heroAnim: ValueAnimator? = null
    private var pulse: ValueAnimator? = null
    private var syncingInterval = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id != torchId) return
            torchOn = enabled
            render()
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ChopPrefs.KEY_SHAKE_ON || key == ChopPrefs.KEY_STROBING) render()
    }

    private val shakeListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        if (checked) enableShake() else disableShake()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = ChopPrefs.of(this)
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        torchId = findTorchId()

        hero = findViewById(R.id.heroButton)
        heroIcon = findViewById(R.id.heroIcon)
        heroRing = findViewById(R.id.heroRing)
        torchState = findViewById(R.id.torchState)
        torchHint = findViewById(R.id.torchHint)
        shakeSwitch = findViewById(R.id.shakeSwitch)
        sensitivity = findViewById(R.id.sensitivitySlider)
        chips = findViewById(R.id.strobeChips)
        intervalLayout = findViewById(R.id.intervalLayout)
        intervalInput = findViewById(R.id.intervalInput)
        strobeButton = findViewById(R.id.strobeButton)
        batteryButton = findViewById(R.id.batteryButton)

        heroBg = MaterialColors.getColor(hero, MaterialR.attr.colorSurfaceContainerHighest)
        heroFg = MaterialColors.getColor(hero, MaterialR.attr.colorOnSurfaceVariant)

        hero.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onHeroClick()
        }

        // Restore saved settings (they used to reset on every launch).
        sensitivity.value = prefs.getFloat(ChopPrefs.KEY_SENSITIVITY, ChopPrefs.DEFAULT_SENSITIVITY).coerceIn(1f, 10f)
        sensitivity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) prefs.edit().putFloat(ChopPrefs.KEY_SENSITIVITY, value).apply()
        }

        val savedMs = prefs.getLong(ChopPrefs.KEY_STROBE_MS, ChopPrefs.DEFAULT_STROBE_MS)
        intervalInput.setText(savedMs.toString())
        syncChips(savedMs)
        intervalInput.doAfterTextChanged { onIntervalEdited(it?.toString().orEmpty()) }
        chips.setOnCheckedStateChangeListener { _, ids ->
            if (syncingInterval) return@setOnCheckedStateChangeListener
            val ms = when (ids.firstOrNull()) {
                R.id.chipFast -> 50L
                R.id.chipMedium -> 100L
                R.id.chipSlow -> 500L
                else -> return@setOnCheckedStateChangeListener
            }
            syncingInterval = true
            intervalInput.setText(ms.toString())
            syncingInterval = false
            intervalLayout.error = null
            prefs.edit().putLong(ChopPrefs.KEY_STROBE_MS, ms).apply()
        }

        strobeButton.setOnClickListener { onStrobeClick() }
        batteryButton.setOnClickListener { requestBackgroundAllowance() }
    }

    override fun onStart() {
        super.onStart()
        reconcileServiceState()
        camera.registerTorchCallback(torchCallback, handler)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        render()
    }

    override fun onResume() {
        super.onResume()
        renderBattery()
    }

    override fun onStop() {
        runCatching { camera.unregisterTorchCallback(torchCallback) }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        handler.removeCallbacksAndMessages(null)
        stopPulse()
        heroAnim?.cancel()
        heroLit = null // repaint without animation next time
        super.onStop()
    }

    // region actions

    private fun onHeroClick() {
        if (isStrobing()) {
            sendStop(ChopService.ACTION_STROBE_STOP)
            return
        }
        val id = torchId ?: return toast(R.string.no_flash)
        try {
            camera.setTorchMode(id, !torchOn)
        } catch (e: SecurityException) {
            requestCameraPermission()
        } catch (e: Exception) {
            toast(R.string.torch_busy)
        }
    }

    private fun enableShake() {
        if (torchId == null) {
            toast(R.string.no_flash)
            render()
            return
        }
        ContextCompat.startForegroundService(
            this, Intent(this, ChopService::class.java).setAction(ChopService.ACTION_START)
        )
        // If the service cannot start it never writes the flag, so re-check shortly.
        handler.postDelayed({ render() }, 1500)
    }

    private fun disableShake() {
        sendStop(ChopService.ACTION_STOP)
    }

    private fun onStrobeClick() {
        if (isStrobing()) {
            sendStop(ChopService.ACTION_STROBE_STOP)
            return
        }
        val ms = readInterval() ?: return
        if (torchId == null) return toast(R.string.no_flash)
        prefs.edit().putLong(ChopPrefs.KEY_STROBE_MS, ms).apply()
        ContextCompat.startForegroundService(
            this, Intent(this, ChopService::class.java).setAction(ChopService.ACTION_STROBE_START)
        )
        handler.postDelayed({ render() }, 1500)
    }

    private fun sendStop(action: String) {
        // Only talk to a service that is actually running.
        if (isServiceRunning()) startService(Intent(this, ChopService::class.java).setAction(action))
        else render()
    }

    private fun onIntervalEdited(text: String) {
        if (syncingInterval) return
        val ms = text.toLongOrNull()
        when {
            text.isEmpty() -> intervalLayout.error = null
            ms == null || ms !in ChopPrefs.MIN_STROBE_MS..ChopPrefs.MAX_STROBE_MS ->
                intervalLayout.error = getString(R.string.interval_error)
            else -> {
                intervalLayout.error = null
                prefs.edit().putLong(ChopPrefs.KEY_STROBE_MS, ms).apply() // applies live while strobing
                syncChips(ms)
            }
        }
    }

    private fun readInterval(): Long? {
        val ms = intervalInput.text?.toString()?.toLongOrNull()
        if (ms == null || ms !in ChopPrefs.MIN_STROBE_MS..ChopPrefs.MAX_STROBE_MS) {
            intervalLayout.error = getString(R.string.interval_error)
            return null
        }
        return ms
    }

    private fun syncChips(ms: Long) {
        syncingInterval = true
        when (ms) {
            50L -> chips.check(R.id.chipFast)
            100L -> chips.check(R.id.chipMedium)
            500L -> chips.check(R.id.chipSlow)
            else -> chips.clearCheck()
        }
        syncingInterval = false
    }

    // endregion

    // region rendering

    private fun render() {
        val strobing = isStrobing()
        val shake = prefs.getBoolean(ChopPrefs.KEY_SHAKE_ON, false)
        // While strobing the torch flips many times a second. The screen shows a steady "running" state.
        val lit = strobing || torchOn

        setHero(lit)
        heroIcon.setImageResource(if (strobing) R.drawable.ic_strobe else R.drawable.ic_torch)
        torchState.setText(
            when {
                strobing -> R.string.state_strobing
                torchOn -> R.string.state_on
                else -> R.string.state_off
            }
        )
        torchHint.setText(
            when {
                strobing -> R.string.hint_strobing
                torchOn -> R.string.hint_on
                else -> R.string.hint_off
            }
        )
        ViewCompat.setStateDescription(
            hero, getString(if (lit) R.string.state_on_short else R.string.state_off_short)
        )
        if (torchOn && !strobing) startPulse() else stopPulse()

        shakeSwitch.setOnCheckedChangeListener(null)
        shakeSwitch.isChecked = shake
        shakeSwitch.setOnCheckedChangeListener(shakeListener)

        strobeButton.setText(if (strobing) R.string.strobe_stop else R.string.strobe_start)
    }

    private fun setHero(lit: Boolean) {
        if (heroLit == lit) return
        val first = heroLit == null
        heroLit = lit

        val toBg = if (lit) ContextCompat.getColor(this, R.color.torch_on)
        else MaterialColors.getColor(hero, MaterialR.attr.colorSurfaceContainerHighest)
        val toFg = if (lit) ContextCompat.getColor(this, R.color.torch_on_content)
        else MaterialColors.getColor(hero, MaterialR.attr.colorOnSurfaceVariant)

        heroAnim?.cancel()
        if (first) {
            paintHero(toBg, toFg)
            return
        }
        val fromBg = heroBg
        val fromFg = heroFg
        val evaluator = ArgbEvaluator()
        heroAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                paintHero(evaluator.evaluate(t, fromBg, toBg) as Int, evaluator.evaluate(t, fromFg, toFg) as Int)
            }
            start()
        }
    }

    private fun paintHero(bg: Int, fg: Int) {
        heroBg = bg
        heroFg = fg
        hero.setCardBackgroundColor(bg)
        ImageViewCompat.setImageTintList(heroIcon, ColorStateList.valueOf(fg))
    }

    private fun startPulse() {
        if (pulse != null || animationsDisabled()) return
        pulse = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1900
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedFraction
                val scale = 1f + 0.22f * f
                heroRing.scaleX = scale
                heroRing.scaleY = scale
                heroRing.alpha = 0.5f * (1f - f)
            }
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        heroRing.alpha = 0f
        heroRing.scaleX = 1f
        heroRing.scaleY = 1f
    }

    private fun animationsDisabled(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun renderBattery() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val allowed = pm.isIgnoringBatteryOptimizations(packageName)
        batteryButton.isEnabled = !allowed
        batteryButton.setText(if (allowed) R.string.battery_allowed else R.string.battery_allow)
    }

    // endregion

    // region system helpers

    private fun findTorchId(): String? = try {
        camera.cameraIdList.firstOrNull {
            camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    } catch (e: Exception) {
        null
    }

    private fun isStrobing() = prefs.getBoolean(ChopPrefs.KEY_STROBING, false)

    @Suppress("DEPRECATION")
    private fun isServiceRunning(): Boolean {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        return am.getRunningServices(Int.MAX_VALUE).any { it.service.className == ChopService::class.java.name }
    }

    /** If the process was killed, stale "on" flags would leave the UI lying. Clear them. */
    private fun reconcileServiceState() {
        val flagged = prefs.getBoolean(ChopPrefs.KEY_SHAKE_ON, false) || isStrobing()
        if (flagged && !isServiceRunning()) {
            prefs.edit()
                .putBoolean(ChopPrefs.KEY_SHAKE_ON, false)
                .putBoolean(ChopPrefs.KEY_STROBING, false)
                .apply()
        }
    }

    private fun requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 10)
        } else {
            toast(R.string.torch_busy)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 10 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) onHeroClick()
    }

    private fun requestBackgroundAllowance() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                // No settings screen available on this device.
            }
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    // endregion
}
