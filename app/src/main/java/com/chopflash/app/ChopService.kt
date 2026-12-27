package com.chopflash.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import kotlin.math.sqrt

/**
 * Foreground service that owns shake detection and the strobe.
 *
 * Rules that keep it crash-free:
 *  - every start-type action (START, STROBE_START) calls startForeground() immediately;
 *  - settings are never sent as intents; the service observes SharedPreferences instead;
 *  - the service stops itself as soon as neither shake nor strobe is active.
 */
class ChopService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START = "chop.START"
        const val ACTION_STOP = "chop.STOP"
        const val ACTION_TOGGLE = "chop.TOGGLE"
        const val ACTION_STROBE_START = "chop.STROBE_START"
        const val ACTION_STROBE_STOP = "chop.STROBE_STOP"

        private const val CHANNEL = "chopflash_active"
        private const val NOTIFICATION = 42
        private const val TAG = "ChopFlash"

        // Shake detection tuning
        private const val GRAVITY_ALPHA = 0.92f      // low-pass filter used to remove gravity
        private const val SHAKE_PEAKS = 3            // 3 jolts (shake-and-back-and-forth) is a quick double shake
        private const val PEAK_MIN_GAP_MS = 45L      // ignore the rest of the same jolt
        private const val PEAK_MAX_GAP_MS = 600L     // a pause this long cancels the shake
        private const val SHAKE_WINDOW_MS = 1400L    // whole shake must finish within this
        private const val COOLDOWN_MS = 1000L        // ignore sensor noise right after a toggle
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var sensors: SensorManager
    private lateinit var camera: CameraManager
    private var accel: Sensor? = null
    private var cameraId: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())

    private var torchOn = false
    private var shakeOn = false
    private var strobing = false
    private var strobePhase = false
    private var strobeMs = ChopPrefs.DEFAULT_STROBE_MS
    private var threshold = 3.4f

    // Shake state
    private val gravity = FloatArray(3)
    private val linear = FloatArray(3)
    private val lastPeakVec = FloatArray(3)
    private var hasGravity = false
    private var peakCount = 0
    private var firstPeakAt = 0L
    private var lastPeakAt = 0L
    private var cooldownUntil = 0L

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == cameraId) torchOn = enabled
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        when (key) {
            ChopPrefs.KEY_SENSITIVITY -> loadSensitivity(p)
            ChopPrefs.KEY_STROBE_MS -> loadStrobeInterval(p)
        }
    }

    private val strobeTask = object : Runnable {
        override fun run() {
            if (!strobing) return
            strobePhase = !strobePhase
            setTorch(strobePhase)
            handler.postDelayed(this, strobeMs)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = ChopPrefs.of(this)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        @Suppress("DEPRECATION")
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        cameraId = try {
            camera.cameraIdList.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not read camera list", e)
            null
        }
        loadSensitivity(prefs)
        loadStrobeInterval(prefs)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        camera.registerTorchCallback(torchCallback, handler)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!enterForeground()) return abort()
                startShake()
            }
            ACTION_STROBE_START -> {
                if (!enterForeground()) return abort()
                startStrobe()
            }
            ACTION_STOP -> stopAll()
            ACTION_STROBE_STOP -> stopStrobe()
            ACTION_TOGGLE -> if (strobing) stopStrobe() else setTorch(!torchOn)
            null -> {
                // The system restarted us after killing the process.
                if (prefs.getBoolean(ChopPrefs.KEY_SHAKE_ON, false) && enterForeground()) startShake()
                else return abort()
            }
        }
        return if (shakeOn || strobing) START_STICKY else START_NOT_STICKY
    }

    // region shake

    private fun startShake() {
        if (accel == null || cameraId == null) {
            abort()
            return
        }
        shakeOn = true
        hasGravity = false
        peakCount = 0
        cooldownUntil = 0L
        acquireLock()
        sensors.unregisterListener(this)
        sensors.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
        prefs.edit().putBoolean(ChopPrefs.KEY_SHAKE_ON, true).apply()
        refreshNotification()
    }

    private fun stopShake() {
        shakeOn = false
        sensors.unregisterListener(this)
        prefs.edit().putBoolean(ChopPrefs.KEY_SHAKE_ON, false).apply()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val v = event.values

        // Remove gravity so the result does not depend on how the phone is held.
        if (!hasGravity) {
            for (i in 0..2) gravity[i] = v[i]
            hasGravity = true
            return
        }
        for (i in 0..2) {
            gravity[i] = GRAVITY_ALPHA * gravity[i] + (1f - GRAVITY_ALPHA) * v[i]
            linear[i] = v[i] - gravity[i]
        }

        val now = SystemClock.elapsedRealtime()
        if (now < cooldownUntil) return

        // Drop a sequence that stalled or ran too long.
        if (peakCount > 0 &&
            (now - lastPeakAt > PEAK_MAX_GAP_MS || now - firstPeakAt > SHAKE_WINDOW_MS)
        ) peakCount = 0

        val magnitude = sqrt(linear[0] * linear[0] + linear[1] * linear[1] + linear[2] * linear[2])
        if (magnitude < threshold) return
        if (peakCount > 0 && now - lastPeakAt < PEAK_MIN_GAP_MS) return

        if (peakCount == 0) {
            peakCount = 1
            firstPeakAt = now
        } else {
            val dot = linear[0] * lastPeakVec[0] + linear[1] * lastPeakVec[1] + linear[2] * lastPeakVec[2]
            // A real shake swings back and forth, so only count a jolt in the opposite direction.
            if (dot < 0f) peakCount++
        }
        for (i in 0..2) lastPeakVec[i] = linear[i]
        lastPeakAt = now

        if (peakCount >= SHAKE_PEAKS) {
            peakCount = 0
            cooldownUntil = now + COOLDOWN_MS
            onShake()
        }
    }

    private fun onShake() {
        buzz()
        if (strobing) stopStrobe() else setTorch(!torchOn)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun loadSensitivity(p: SharedPreferences) {
        val s = p.getFloat(ChopPrefs.KEY_SENSITIVITY, ChopPrefs.DEFAULT_SENSITIVITY).coerceIn(1f, 10f)
        // 10 = most sensitive. Range is about 2 to 8.3 m/s² of non-gravity acceleration.
        threshold = 9f - 0.7f * s
    }

    // endregion

    // region strobe

    private fun startStrobe() {
        if (cameraId == null) {
            abort()
            return
        }
        loadStrobeInterval(prefs)
        strobing = true
        strobePhase = false
        acquireLock()
        prefs.edit().putBoolean(ChopPrefs.KEY_STROBING, true).apply()
        refreshNotification()
        handler.removeCallbacks(strobeTask)
        handler.post(strobeTask)
    }

    private fun stopStrobe() {
        val wasStrobing = strobing
        strobing = false
        handler.removeCallbacks(strobeTask)
        if (wasStrobing) setTorch(false)
        prefs.edit().putBoolean(ChopPrefs.KEY_STROBING, false).apply()
        stopIfIdle()
    }

    private fun loadStrobeInterval(p: SharedPreferences) {
        strobeMs = p.getLong(ChopPrefs.KEY_STROBE_MS, ChopPrefs.DEFAULT_STROBE_MS)
            .coerceIn(ChopPrefs.MIN_STROBE_MS, ChopPrefs.MAX_STROBE_MS)
    }

    // endregion

    // region lifecycle helpers

    private fun stopAll() {
        stopShake()
        stopStrobe() // also stops the service once nothing is active
    }

    private fun stopIfIdle() {
        if (shakeOn || strobing) {
            refreshNotification()
            return
        }
        releaseLock()
        removeForeground()
        stopSelf()
    }

    /** Called when something could not start. Clears flags and shuts down. */
    private fun abort(): Int {
        handler.removeCallbacks(strobeTask)
        strobing = false
        shakeOn = false
        sensors.unregisterListener(this)
        prefs.edit()
            .putBoolean(ChopPrefs.KEY_SHAKE_ON, false)
            .putBoolean(ChopPrefs.KEY_STROBING, false)
            .apply()
        releaseLock()
        removeForeground()
        stopSelf()
        return START_NOT_STICKY
    }

    private fun enterForeground(): Boolean = try {
        startForeground(NOTIFICATION, buildNotification())
        true
    } catch (e: Exception) {
        // Android 12+ can refuse to start a foreground service from the background.
        Log.e(TAG, "Could not enter foreground", e)
        false
    }

    @Suppress("DEPRECATION")
    private fun removeForeground() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
    }

    private fun acquireLock() {
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChopFlash:Active")
                .apply { setReferenceCounted(false) }
        }
        if (wakeLock?.isHeld != true) wakeLock?.acquire()
    }

    private fun releaseLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    // endregion

    private fun setTorch(on: Boolean) {
        val id = cameraId ?: return
        try {
            camera.setTorchMode(id, on)
            torchOn = on
        } catch (e: Exception) {
            // Usually the camera is in use by another app. The torch callback keeps torchOn accurate.
            Log.w(TAG, "Torch operation failed", e)
        }
    }

    private fun buzz() {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION") v.vibrate(40)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration failed", e)
        }
    }

    // region notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.channel_desc) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun refreshNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, buildNotification())
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun action(name: String, code: Int) = PendingIntent.getService(
            this, code, Intent(this, ChopService::class.java).setAction(name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (strobing) R.string.notif_title_strobe else R.string.notif_title_shake
        val text = if (strobing) R.string.notif_text_strobe else R.string.notif_text_shake

        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)

        builder.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(title))
            .setContentText(getString(text))
            .setColor(getColor(R.color.torch_on))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (!strobing) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_torch),
                    getString(R.string.notif_toggle), action(ACTION_TOGGLE, 1)
                ).build()
            )
        }
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notification),
                getString(R.string.notif_stop), action(ACTION_STOP, 2)
            ).build()
        )
        return builder.build()
    }

    // endregion

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (strobing) setTorch(false)
        strobing = false
        shakeOn = false
        sensors.unregisterListener(this)
        runCatching { camera.unregisterTorchCallback(torchCallback) }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.edit()
            .putBoolean(ChopPrefs.KEY_SHAKE_ON, false)
            .putBoolean(ChopPrefs.KEY_STROBING, false)
            .apply()
        releaseLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
