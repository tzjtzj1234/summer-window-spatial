package com.summerwindow.spatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Component
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import kotlin.math.sin

/** One clock per window; two same-facing heads share phases, never two lit colours. */
class TrafficSignalComponent(
    val lamps: List<List<PhysicallyBasedMaterial>> = emptyList(),
    val sky: TransformComponent? = null,
) : Component() {
    var elapsed = 0f
    var phase = -1
    var lastStrength = -1f
    var completedCycles = 0
    var skyTime = 0.0
    var skyUpdateTime = 0f
    var skyLogTime = 0f

    override fun clone(): Component = TrafficSignalComponent(lamps, sky)
}

class TrafficSignalSystem : System() {
    override fun update(context: SceneUpdateContext) {
        for (entity in context.scene.queryEntity(CONDITION)) {
            val state = entity.components.get<TrafficSignalComponent>() ?: continue
            if (state.lamps.size != 3) continue
            val delta = context.deltaTime
            if (!delta.isFinite() || delta < 0f) continue
            state.skyTime = (state.skyTime + delta) % SKY_PERIOD
            state.skyUpdateTime += delta
            state.skyLogTime += delta
            if (state.sky != null && state.skyUpdateTime >= .5f) {
                state.skyUpdateTime %= .5f
                // Bounded, gentle drift keeps the source panorama's internal seam
                // outside the front view, with no extra geometry or blended layer.
                val yaw = (180.0 + 12.0 * sin(state.skyTime * SKY_FREQUENCY)).toFloat()
                state.sky.setEulerAngles(EulerAngles(0f, yaw, 0f))
                if (state.skyLogTime >= 30f) {
                    state.skyLogTime %= 30f
                    Log.i(CityScene.TAG, "sky_drift yaw=$yaw maxDegreesPerSecond=.035 updateHzMax=2")
                }
            }
            state.elapsed += delta
            if (state.elapsed >= 18f) {
                state.completedCycles += (state.elapsed / 18f).toInt()
                state.elapsed %= 18f
            }
            val phase = when {
                state.elapsed < 8f -> 0
                state.elapsed < 10f -> 1
                else -> 2
            }
            val phaseTime = state.elapsed - when (phase) { 0 -> 0f; 1 -> 8f; else -> 10f }
            // Brief LED onset, with the previous colour extinguished immediately.
            val t = (phaseTime / .14f).coerceIn(0f, 1f)
            val strength = 16f * t * t * (3f - 2f * t)
            val changed = state.phase != phase
            if (changed) {
                state.lamps.forEach { group -> group.forEach { it.setEmissiveColor(OFF) } }
                state.phase = phase
                Log.i(CityScene.TAG, "traffic_phase phase=${NAMES[phase]} " +
                    "cycle=${state.completedCycles} heads=2 activePerHead=1 " +
                    "elapsed=${state.elapsed} peakEmission=16 driver=ECS")
            }
            // Once the onset finishes, the GPU keeps the existing material.
            if (changed || strength != state.lastStrength) {
                val emission = Color4(strength, strength, strength, 1f)
                state.lamps[phase].forEach { it.setEmissiveColor(emission) }
                state.lastStrength = strength
            }
        }
    }

    companion object {
        private const val SKY_FREQUENCY = .035 / 12.0
        private const val SKY_PERIOD = 2.0 * Math.PI / SKY_FREQUENCY
        private val CONDITION = EntityQueryCondition.hasComponent(TrafficSignalComponent::class.java)
        private val NAMES = arrayOf("green", "yellow", "red")
        val OFF = Color4(0f, 0f, 0f, 1f)
        private var users = 0

        fun retain() {
            if (users == 0) {
                Component.register(TrafficSignalComponent::class.java)
                System.register(TrafficSignalSystem::class.java)
            }
            users++
        }

        fun release() {
            check(users > 0)
            if (--users == 0) {
                System.unregister(TrafficSignalSystem::class.java)
                Component.unregister(TrafficSignalComponent::class.java)
            }
        }
    }
}
