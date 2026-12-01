package com.summerwindow.spatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import kotlin.math.min

/** Projects a rising sash into its tracks so nothing protrudes above the lintel. */
internal class SlidingSash(
    bottomRail: Entity,
    topRail: Entity,
    leftStile: Entity,
    rightStile: Entity,
    verticalMuntin: Entity,
    horizontalMuntin: Entity,
    glass: Entity,
    private val halfHeight: Float,
    private val encounters: WindowEncounters,
) {
    private val bottom = Slice(bottomRail)
    private val top = Slice(topRail)
    private val left = Slice(leftStile)
    private val right = Slice(rightStile)
    private val vertical = Slice(verticalMuntin)
    private val horizontal = Slice(horizontalMuntin)
    private val pane = Slice(glass)
    private var progress = 0f
    private var opening = false
    private var moving = false

    init { pose(0f) }

    fun toggle() {
        if (moving) return
        opening = progress == 0f
        moving = true
        if (!opening) encounters.cancelPending()
        Log.i(CityScene.TAG, "window_sash state=${if (opening) "opening" else "closing"}")
    }

    fun update(delta: Float) {
        if (!moving) return
        progress = (progress + (if (opening) delta else -delta) / .62f).coerceIn(0f, 1f)
        pose(progress * progress * (3f - 2f * progress))
        if (progress == 0f || progress == 1f) {
            moving = false
            Log.i(CityScene.TAG, "window_sash state=${if (opening) "open" else "closed"} " +
                "visibleRail=${if (opening) EDGE else RAIL}")
            if (opening) encounters.playRandom()
        }
    }

    private fun pose(t: Float) {
        val low = -halfHeight + (2f * halfHeight - EDGE) * t
        val glassLow = low + RAIL
        val glassHigh = halfHeight - RAIL + (low + halfHeight)
        bottom.between(low, min(low + RAIL, halfHeight))
        top.between(glassHigh, halfHeight)
        val upper = min(glassHigh, halfHeight)
        left.between(glassLow, upper)
        right.between(glassLow, upper)
        vertical.between(glassLow, upper)
        val middle = low + halfHeight
        horizontal.between(middle - CROSS_WIDTH / 2f, min(middle + CROSS_WIDTH / 2f, upper))
        pane.between(glassLow, upper)
    }

    private class Slice(private val entity: Entity) {
        private val transform = requireNotNull(entity.components.get<TransformComponent>())
        private val origin = transform.position
        private val dimensions = transform.scaleVector

        fun between(low: Float, high: Float) {
            if (high - low <= .0001f) {
                entity.enabled = false
                return
            }
            transform.setPosition(Vector3(origin.x, (low + high) * .5f, origin.z))
            transform.setScaleVector(Vector3(dimensions.x, high - low, dimensions.z))
            entity.enabled = true
        }
    }

    companion object {
        const val RAIL = .032f
        const val CROSS_WIDTH = .019f
        private const val EDGE = .012f
    }
}
