package com.summerwindow.spatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.random.Random

internal class ChaseRunner(private val asset: Entity) {
    private val skeleton = asset.findSkeletonRootEntity(includeDisabled = true).single()
    private val run = skeleton.getAnimationResources().single()
    private lateinit var transform: TransformComponent
    private var playback: AnimationPlaybackController? = null

    fun attachTo(anchor: Entity) {
        transform = requireNotNull(anchor.components.get<TransformComponent>())
        anchor.addChild(asset)
    }

    fun pose(x: Float, z: Float, yaw: Float) {
        transform.setPosition(Vector3(x, CHASE_GROUND_Y, z))
        transform.setEulerAngles(EulerAngles(0f, yaw, 0f))
    }

    fun start() {
        playback = skeleton.playAnimation(run)
    }

    fun sample(): String = playback?.let {
        "valid=${it.valid},playing=${it.isPlaying()},time=${it.getTime()},duration=${it.getDuration()}"
    } ?: "missing"

    fun stop() {
        skeleton.stopAllAnimations()
        playback?.close()
        playback = null
    }
}

internal class ChaseDust(entity: Entity, own: (PhysicallyBasedMaterial) -> PhysicallyBasedMaterial) {
    private class Puff(val entity: Entity, own: (PhysicallyBasedMaterial) -> PhysicallyBasedMaterial) {
        val transform = requireNotNull(entity.components.get<TransformComponent>())
        val materials = entity.getChildren().map { lobe ->
            val model = requireNotNull(lobe.components.get<ModelComponent>())
            val source = model.materials[0] as PhysicallyBasedMaterial
            own(PhysicallyBasedMaterial.create()).apply {
                setBaseColor(source.getBaseColor())
                setRoughness(.92f)
                setMetallic(0f)
                model.materials[0] = this
            }
        }
        var generation = -1
            private set
        var lifetime = 0f
            private set
        var size = 1f
            private set
        var roll = 0f
            private set
        var yaw = 0f
            private set
        var spin = 0f
            private set
        private var fading = false
        private var lastOpacity = 1f
        private var visible = entity.enabled

        fun respawn(index: Int) {
            generation = index
            lifetime = random(.46f, .665f)
            size = random(.82f, 1.18f)
            roll = random(-17f, 17f)
            yaw = random(-29f, 29f)
            spin = random(-48f, 48f)
            opacity(1f)
        }

        fun opacity(alpha: Float) {
            if (alpha == lastOpacity) return
            val fade = alpha < 1f
            materials.forEach {
                if (fade != fading) it.setBlendingMode(if (fade) BlendingMode.FADE else BlendingMode.OPAQUE)
                it.setOpacity(alpha)
            }
            fading = fade
            lastOpacity = alpha
        }

        fun show(show: Boolean) {
            if (visible == show) return
            entity.enabled = show
            visible = show
        }

        fun hide() {
            generation = -1
            show(false)
        }
    }

    private val puffs = (0..2).map { index ->
        Puff(requireNotNull(entity.getChildren().singleOrNull { it.getName() == "Puff$index" }), own)
    }

    fun hide() {
        puffs.forEach { it.hide() }
    }

    fun update(elapsed: Float, offset: Float, behind: Float, depth: Float, runnerX: (Float) -> Float) {
        val clock = elapsed - offset
        val newest = floor(clock / STEP).toInt()
        for (i in puffs.indices) {
            val puff = puffs[i]
            val generation = newest - ((newest - i).mod(puffs.size))
            if (generation < 0) {
                puff.show(false)
                continue
            }
            if (puff.generation != generation) puff.respawn(generation)
            val age = (clock - generation * STEP).coerceAtLeast(0f)
            if (age >= puff.lifetime) {
                puff.show(false)
                continue
            }
            val t = age / puff.lifetime
            val spawnX = runnerX(offset + generation * STEP)
            val x = spawnX - behind - .31f * age
            val z = -1.96f - .149f * x + depth
            val fade = ((1f - t) / .40f).coerceIn(0f, 1f)
            val scale = puff.size * (.78f + .58f * t) * (.85f + .15f * fade)
            puff.transform.setPosition(Vector3(x, CHASE_GROUND_Y + .15f + .17f * t, z))
            puff.transform.setScaleVector(Vector3(scale, scale * .86f, scale))
            puff.transform.setEulerAngles(EulerAngles(0f, puff.yaw + puff.spin * age, puff.roll + .5f * puff.spin * age))
            puff.opacity(fade * fade * (3f - 2f * fade))
            puff.show(true)
        }
    }

    fun visibleMeshes(): Int = puffs.count {
        it.entity.enabled && !it.entity.getVisualBounds(
            relativeTo = it.entity, recursive = true, enabledOnly = true,
        ).isEmpty()
    }

    private companion object {
        const val STEP = .225f
        fun random(min: Float, max: Float) = min + (max - min) * Random.nextFloat()
    }
}

private const val CHASE_GROUND_Y = -.933f

/** The monster stays ahead as both actors run along the street in the PortalWorld. */
internal class UltramanChase(
    private val actors: Entity,
    private val hero: ChaseRunner,
    private val monster: ChaseRunner,
    private val heroDust: ChaseDust,
    private val monsterDust: ChaseDust,
) : WindowEncounter {
    private var elapsed = 0f
    private var sampled = false

    override fun start() {
        elapsed = 0f
        sampled = false
        pose()
        actors.enabled = true
        hero.start()
        monster.start()
        Log.i(CityScene.TAG, "window_encounter id=ultraman_chase phase=start")
    }

    override fun update(delta: Float): Boolean {
        elapsed += delta
        if (elapsed >= DURATION) {
            stop()
            Log.i(CityScene.TAG, "window_encounter id=ultraman_chase phase=complete")
            return false
        }
        pose()
        if (!sampled && elapsed >= DURATION * .5f) {
            sampled = true
            Log.i(CityScene.TAG, "window_encounter id=ultraman_chase phase=midpoint " +
                "hero=${hero.sample()} monster=${monster.sample()} " +
                "heroDustBounds=${heroDust.visibleMeshes()} monsterDustBounds=${monsterDust.visibleMeshes()}")
        }
        return true
    }

    override fun stop() {
        heroDust.hide()
        monsterDust.hide()
        hero.stop()
        monster.stop()
        actors.enabled = false
    }

    private fun pose() {
        val x = heroX(elapsed)
        val monsterX = monsterX(elapsed)
        // Align with the 8.5° street yaw and vary the separation without contact.
        val heroZ = -1.96f - .149f * x
        val monsterZ = -1.96f - .149f * monsterX
        hero.pose(x, heroZ, 98.5f)
        monster.pose(monsterX, monsterZ, 98.5f)
        heroDust.update(elapsed, offset = 0f, behind = .24f, depth = -.02f, ::heroX)
        monsterDust.update(elapsed, offset = .11f, behind = .22f, depth = -.26f, ::monsterX)
    }

    private fun heroX(seconds: Float) = -2.64f + 5.06f * seconds / DURATION

    private fun monsterX(seconds: Float) =
        heroX(seconds) + .73f + .09f * cos((2 * PI * seconds / DURATION).toFloat())

    companion object {
        private const val DURATION = 5.2f
    }
}
