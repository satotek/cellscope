package dev.satotek.cellscope.data.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener

/** A one-shot "the phone started moving" signal that costs nothing while it waits. */
interface MotionTrigger {
    /** False when the device has no such sensor; GPS must then never pause, or it would not come back. */
    val available: Boolean
    fun arm(onMotion: () -> Unit)
    fun disarm()
}

/**
 * The significant-motion sensor runs on the sensor hub and wakes the system once on walking or
 * driving, so arming it does not hold the CPU awake. It needs no permission.
 */
class SignificantMotionTrigger(context: Context) : MotionTrigger {
    private val manager = context.applicationContext.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private var listener: TriggerEventListener? = null

    override val available: Boolean get() = sensor != null

    override fun arm(onMotion: () -> Unit) {
        disarm()
        val s = sensor ?: return
        val next = object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                listener = null
                onMotion()
            }
        }
        if (manager.requestTriggerSensor(next, s)) listener = next
    }

    override fun disarm() {
        val current = listener ?: return
        listener = null
        sensor?.let { val _ = manager.cancelTriggerSensor(current, it) }
    }
}
