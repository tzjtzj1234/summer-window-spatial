package com.summerwindow.spatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ParticleComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.timeline.TimelinePlayerController
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.sin

/** One encounter at a time; the same Portal input can dispatch later additions. */
internal class WindowEncounters {
    private var choices = emptyList<WindowEncounter>()
    private var active: WindowEncounter? = null
    private var pending = false

    fun setChoices(choices: List<WindowEncounter>) {
        this.choices = choices
    }

    fun playRandom() {
        if (active != null || choices.isEmpty()) {
            pending = true
            return
        }
        pending = false
        val encounter = choices.random()
        encounter.start()
        active = encounter
    }

    fun update(delta: Float) {
        active?.let {
            if (it.update(delta)) return
            active = null
        }
        if (pending && choices.isNotEmpty()) playRandom()
    }

    fun cancelPending() { pending = false }

    fun close() {
        cancelPending()
        active?.stop()
        active = null
        choices = emptyList()
    }
}

internal interface WindowEncounter {
    fun start()
    fun update(delta: Float): Boolean
    fun stop()
}

internal class DoraemonFlight(
    private val actor: Entity,
    private val flight: TransformComponent,
    private val timeline: Entity,
    private val motes: ParticleComponent,
) : WindowEncounter {
    private var elapsed = 0f
    private var spin: TimelinePlayerController? = null

    override fun start() {
        elapsed = 0f
        pose()
        actor.enabled = true
        val playback = timeline.playTimeline()
        spin = playback
        motes.isEmitting = true
        Log.i(CityScene.TAG, "window_encounter id=doraemon phase=start " +
            "rotorTimeline=${playback.valid} duration=${playback.getDuration()} motes=${motes.isEmitting}")
    }

    override fun update(delta: Float): Boolean {
        elapsed += delta
        if (elapsed >= DURATION) {
            stop()
            Log.i(CityScene.TAG, "window_encounter id=doraemon phase=complete")
            return false
        }
        pose()
        return true
    }

    override fun stop() {
        motes.isEmitting = false
        spin?.let {
            it.stop()
            it.close()
        }
        spin = null
        actor.enabled = false
    }

    private fun pose() {
        val t = elapsed / DURATION
        val arc = sin(PI * t).toFloat()
        val bob = sin(4 * PI * t).toFloat()
        // Local to CityWorld: the actor is between the opening and the far side
        // of the street. The Portal clips its entrance and exit.
        flight.setPosition(Vector3(-1.7f + 3.4f * t, -.28f + .10f * arc + .018f * bob,
            -1.10f + .28f * arc))
        flight.setEulerAngles(EulerAngles(0f, 75f, -8f - 3f * bob))
    }

    companion object {
        private const val DURATION = 5.2f
    }
}
