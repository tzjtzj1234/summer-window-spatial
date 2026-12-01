package com.summerwindow.spatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Component
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.sin

/** One clock per window; two same-facing heads share phases, never two lit colours. */
class TrafficSignalComponent(
    val lamps: List<List<PhysicallyBasedMaterial>> = emptyList(),
    val clouds: List<CloudDrift> = emptyList(),
) : Component() {
    internal var encounters: WindowEncounters? = null
    internal var sash: SlidingSash? = null
    var elapsed = 0f
    var phase = -1
    var lastStrength = -1f
    var completedCycles = 0
    var cloudLogTime = 0f

    override fun clone(): Component = TrafficSignalComponent(lamps)
}

class CloudDrift(private val transform: TransformComponent, private val speed: Float, private val edge: Float) {
    private val home = transform.position
    var x = home.x
        private set

    fun update(delta: Float) {
        x += speed * delta
        if (x >= edge) x = ((x + edge) % (2f * edge)) - edge
        transform.setPosition(Vector3(x, home.y, home.z))
    }
}

class TrafficSignalSystem : System() {
    override fun update(context: SceneUpdateContext) {
        for (entity in context.scene.queryEntity(CONDITION)) {
            val state = entity.components.get<TrafficSignalComponent>() ?: continue
            if (state.lamps.size != 3) continue
            val delta = context.deltaTime
            if (!delta.isFinite() || delta <= 0f) continue
            state.encounters?.update(delta)
            state.sash?.update(delta)
            state.clouds.forEach { it.update(delta) }
            state.cloudLogTime += delta
            if (state.clouds.isNotEmpty() && state.cloudLogTime >= 5f) {
                state.cloudLogTime %= 5f
                Log.i(CityScene.TAG, "cloud_drift x=${state.clouds.joinToString { it.x.toString() }}")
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
                if (state.phase >= 0) state.lamps[state.phase].forEach { it.setEmissiveColor(OFF) }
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
