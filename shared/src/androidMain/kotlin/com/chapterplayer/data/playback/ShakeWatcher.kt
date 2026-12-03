package com.chapterplayer.data.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.chapterplayer.domain.playback.ShakeDetector

/**
 * Listens to the phone's accelerometer for a shake between [start] and [stop], and says so through [onShake] (on the thread that called
 * [start], the main thread). It is switched off the rest of the time to save the battery; the rule for when to listen is
 * `shakeMayExtend` in `domain/playback`, and the shake itself is found by [ShakeDetector].
 */
class ShakeWatcher(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val detector = ShakeDetector()
    private var running = false

    fun start() {
        if (running) return
        val sensors = manager ?: return
        val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        detector.reset()
        running = sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!running) return
        manager?.unregisterListener(this)
        running = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < 3) return
        if (detector.onSample(event.values[0], event.values[1], event.values[2], SystemClock.elapsedRealtime())) onShake()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
