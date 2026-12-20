package com.chopflash.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.*
import android.util.Log
import kotlin.math.sqrt

class ChopService : Service(), SensorEventListener {
    companion object {
        const val ACTION_START = "chop.START"
        const val ACTION_STOP = "chop.STOP"
        const val ACTION_TOGGLE = "chop.TOGGLE"
        const val ACTION_CONFIG = "chop.CONFIG"
        const val ACTION_STROBE_START = "chop.STROBE_START"
        const val ACTION_STROBE_STOP = "chop.STROBE_STOP"
        const val ACTION_STATUS = "chop.STATUS"
        const val EXTRA_TORCH = "torch"
        private const val CHANNEL = "chopflash_active"
        private const val NOTIFICATION = 42
        private const val TAG = "ChopFlash"
    }

    private lateinit var sensors: SensorManager
    private lateinit var camera: CameraManager
    private var accel: Sensor? = null
    private var cameraId: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var torchOn = false
    private var strobing = false
    private val handler = Handler(Looper.getMainLooper())
    private var previous = FloatArray(3)
    private var hasPrevious = false
    private var impulse = FloatArray(3)
    private var lastPeak = 0L
    private var hasImpulse = false
    private var sensitivity = 5f
    private var strobeMs = 100L

    private val strobeTask = object : Runnable {
        override fun run() {
            if (!strobing) return
            setTorch(!torchOn)
            handler.postDelayed(this, strobeMs.coerceIn(20L, 10000L))
        }
    }

    override fun onCreate() {
        super.onCreate()
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        cameraId = camera.cameraIdList.firstOrNull { id ->
            camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        sensitivity = prefs.getFloat("sensitivity", 5f)
        strobeMs = prefs.getLong("strobe_ms", 100L)
        camera.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, enabled: Boolean) {
                if (id == cameraId) {
                    torchOn = enabled
                    broadcastStatus()
                }
            }
        }, handler)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> {
                startForeground(NOTIFICATION, notification())
                startSensors()
            }
            ACTION_STOP -> {
                stopStrobe()
                sensors.unregisterListener(this)
                setTorch(false)
                releaseLock()
                stopForeground(true)
                stopSelf()
            }
            ACTION_TOGGLE -> {
                startForeground(NOTIFICATION, notification())
                setTorch(!torchOn)
            }
            ACTION_CONFIG -> {
                val p = getSharedPreferences("settings", MODE_PRIVATE)
                sensitivity = p.getFloat("sensitivity", 5f)
                strobeMs = p.getLong("strobe_ms", 100L)
            }
            ACTION_STROBE_START -> {
                startForeground(NOTIFICATION, notification())
                startSensors()
                val p = getSharedPreferences("settings", MODE_PRIVATE)
                strobeMs = p.getLong("strobe_ms", 100L).coerceIn(20L, 10000L)
                strobing = true
                handler.removeCallbacks(strobeTask)
                handler.post(strobeTask)
            }
            ACTION_STROBE_STOP -> stopStrobe()
        }
        return START_STICKY
    }

    private fun startSensors() {
        if (accel == null || cameraId == null) {
            stopSelf()
            return
        }
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChopFlash:Gesture").apply {
                    setReferenceCounted(false)
                }
        }
        if (wakeLock?.isHeld != true) wakeLock?.acquire()
        sensors.unregisterListener(this)
        sensors.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
        if (!hasPrevious) {
            previous[0] = x; previous[1] = y; previous[2] = z
            hasPrevious = true
            return
        }
        val dx = x - previous[0]; val dy = y - previous[1]; val dz = z - previous[2]
        previous[0] = x; previous[1] = y; previous[2] = z
        val magnitude = sqrt(dx*dx + dy*dy + dz*dz)
        val threshold = 2.2f + sensitivity * 0.65f
        if (magnitude < threshold) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPeak < 130L) return
        if (lastPeak == 0L || now - lastPeak > 700L) {
            impulse[0] = dx; impulse[1] = dy; impulse[2] = dz
            hasImpulse = true
            lastPeak = now
            return
        }
        val dot = dx*impulse[0] + dy*impulse[1] + dz*impulse[2]
        if (hasImpulse && dot < 0f) {
            lastPeak = 0L
            hasImpulse = false
            if (!strobing) setTorch(!torchOn)
        } else {
            impulse[0] = dx; impulse[1] = dy; impulse[2] = dz
            lastPeak = now
            hasImpulse = true
        }
    }

    private fun setTorch(on: Boolean) {
        val id = cameraId ?: return
        try {
            camera.setTorchMode(id, on)
            torchOn = on
            broadcastStatus()
        } catch (e: Exception) {
            Log.e(TAG, "Torch operation failed", e)
            torchOn = false
            broadcastStatus()
        }
    }

    private fun broadcastStatus() {
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_TORCH, torchOn))
    }

    private fun stopStrobe() {
        strobing = false
        handler.removeCallbacks(strobeTask)
        setTorch(false)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "ChopFlash running", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Gesture detection is active"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this)
        return builder.setContentTitle("ChopFlash is active")
            .setContentText("Double-chop to toggle the flashlight")
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setOngoing(true).build()
    }

    private fun releaseLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        stopStrobe()
        sensors.unregisterListener(this)
        releaseLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
