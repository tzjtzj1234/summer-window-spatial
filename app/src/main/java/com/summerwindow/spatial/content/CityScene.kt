package com.summerwindow.spatial.content

import android.util.Log
import androidx.compose.ui.unit.IntSize
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ParticleComponent
import com.pico.spatial.core.ecs.PortalComponent
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.resource.AssetBundle
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PortalMaterial
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.Resource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

/** Lit timber fits the physical window; the baked city and live lamps use its Portal. */
class CityScene {
    private val resources = mutableListOf<Resource>()
    private var owner: Entity? = null
    private var fittedRoot: Entity? = null
    private var frame: Entity? = null
    private val frameParts = mutableListOf<Entity>()
    private var cityEntity: Entity? = null
    private var groundEntity: Entity? = null
    private var worldEntity: Entity? = null
    private var cityPlacementEntity: Entity? = null
    private var cityPlaced = false
    private var fittedSize = IntSize.Zero
    private var trafficRegistered = false
    var portalTapTarget: Entity? = null
        private set
    private val encounters = WindowEncounters()
    private var sash: SlidingSash? = null
    private var encounterBundle: AssetBundle? = null
    private var chaseEffectsBundle: AssetBundle? = null

    fun tapPortal() {
        if (cityPlaced && fittedSize != IntSize.Zero) sash?.toggle()
    }

    private fun <T : Resource> own(resource: T): T = resource.also { resources.add(it) }
    private fun group(parent: Entity?, name: String): Entity = Entity().apply {
        setName(name)
        components.set(TransformComponent())
        parent?.addChild(this)
    }

    private fun model(
        parent: Entity, name: String, mesh: MeshResource, material: Material,
        position: Vector3, scale: Vector3, rotation: EulerAngles = EulerAngles(0f, 0f, 0f),
    ): Entity = group(parent, name).apply {
        components.set(ModelComponent(mesh, material))
        components.get<TransformComponent>()!!.apply {
            setPosition(position)
            setScaleVector(scale)
            setEulerAngles(rotation)
        }
    }

    suspend fun create(content: SpatialViewContent) {
        if (owner != null) return
        // Only visible assets are on the first-fit path. Start their asynchronous
        // imports together; the returned hierarchies are owned by placementOwner.
        var loadedEnvironment: Entity? = null
        var loadedFrame: Entity? = null
        var loadedSignals: Entity? = null
        try {
            coroutineScope {
                async { loadedEnvironment = Entity.loadSuspend("asset://city/anime_city.glb") }
                async { loadedFrame = Entity.loadSuspend("asset://city/window_frame.glb") }
                async { loadedSignals = Entity.loadSuspend("asset://city/traffic_lenses.glb") }
            }
        } catch (failure: Throwable) {
            loadedSignals?.destroy()
            loadedFrame?.destroy()
            loadedEnvironment?.destroy()
            throw failure
        }
        val environment = requireNotNull(loadedEnvironment)
        val woodenAsset = requireNotNull(loadedFrame)
        val signals = requireNotNull(loadedSignals)
        // Blender exports these unique named subtrees in one self-contained GLB.
        // The sky belongs to the environment but must not participate in fit.
        val city = environment.findEntity("CityGeometry")
        val ground = city?.findEntity("DistantGround")
        val cloudLayer = environment.findEntity("DriftingClouds")
        val clouds = listOf("DriftNearA", "DriftNearB", "DriftFarA", "DriftFarB").mapNotNull { name ->
            cloudLayer?.findEntity(name)?.components?.get<TransformComponent>()?.let {
                val near = name.startsWith("DriftNear")
                CloudDrift(it, if (near) 4.0f else 2.7f, if (near) 112f else 150f)
            }
        }
        if (city == null || ground == null || environment.findEntity("SkyDome") == null || clouds.size != 4) {
            signals.destroy()
            woodenAsset.destroy()
            environment.destroy()
            error("City asset is missing CityGeometry, DistantGround, SkyDome or a drifting cloud")
        }
        val parts: List<Entity>
        val lampMaterials: List<List<PhysicallyBasedMaterial>>
        try {
            parts = FRAME_PART_NAMES.map { name ->
                requireNotNull(woodenAsset.findEntity(name)) { "Missing frame member: $name" }
            }
            lampMaterials = listOf("Green", "Yellow", "Red").map { color ->
                (0..1).map { head ->
                    val lens = requireNotNull(signals.findEntity("Signal${head}_$color"))
                    val material = lens.components.get<ModelComponent>()?.materials?.get(0)
                    require(material is PhysicallyBasedMaterial) { "Signal lens must be PBR" }
                    material.setEmissiveColor(TrafficSignalSystem.OFF)
                    material
                }
            }
        } catch (failure: Throwable) {
            signals.destroy()
            woodenAsset.destroy()
            environment.destroy()
            throw failure
        }
        val placementOwner = group(null, "WindowPlacement")
        owner = placementOwner
        content.addEntity(placementOwner)
        val root = group(placementOwner, "FittedWindow")
        fittedRoot = root
        val woodenFrame = group(root, "JapaneseCedarWindow")
        frame = woodenFrame
        woodenFrame.addChild(woodenAsset)
        frameParts.addAll(parts)
        // The city stays unlit/baked. Only PBR details respond to these lights.
        group(root, "FrameSun").apply {
            components.set(DirectionalLightComponent(Color4(1f, .92f, .80f, 1f), 2600f, false))
            components.get<TransformComponent>()!!.setEulerAngles(EulerAngles(-32f, -38f, 0f))
        }
        group(root, "FrameSkyFill").apply {
            components.set(DirectionalLightComponent(Color4(.73f, .86f, 1f, 1f), 650f, false))
            components.get<TransformComponent>()!!.setEulerAngles(EulerAngles(24f, 55f, 0f))
        }
        Log.i(TAG, "window_model style=textured_bevelled_wood material=PBR " +
            "maps=baseColor_normal_roughness parts=11 transom=false leaves=none visual=UNOBSERVED")

        val world = group(root, "CityWorld")
        world.components.set(PortalWorldComponent())
        val apertureMesh = own(MeshResource.createWithMeshModel(
            model = MeshModel(
                positions = listOf(Vector3(-APERTURE_X, -APERTURE_Y, 0f), Vector3(APERTURE_X, -APERTURE_Y, 0f),
                    Vector3(APERTURE_X, APERTURE_Y, 0f), Vector3(-APERTURE_X, APERTURE_Y, 0f)),
                triangleIndices = listOf(0, 1, 2, 0, 2, 3),
            ), name = "WindowAperture",
        ))
        val portalEntity = model(root, "CityPortal", apertureMesh, own(PortalMaterial()),
            Vector3(0f, 0f, -.005f), Vector3(1f))
        portalEntity.components.set(PortalComponent(world, true, false, true, false))
        portalTapTarget = group(root, "WindowTapSurface").apply {
            components.get<TransformComponent>()!!.setPosition(Vector3(0f, 0f, .023f))
            components.set(CollisionComponent(
                collisionShape = listOf(own(ShapeResource.createBox(Vector3(APERTURE_X * 2, APERTURE_Y * 2, .008f)))),
                physicsMaterial = own(PhysicsMaterialResource()),
            ))
            components.set(InteractableComponent())
        }
        val sashRoot = group(root, "SlidingWoodSash")
        val sashWood = requireNotNull(woodenAsset.findEntity("Lintel")
            ?.components?.get<ModelComponent>()?.materials?.get(0))
        val sashBox = own(MeshResource.createBox(Vector3(1f)))
        val normalMap = own(rolledGlassNormals())
        val paneMesh = own(MeshResource.createWithMeshModel(
            model = MeshModel(
                positions = listOf(Vector3(-.5f, -.5f, 0f), Vector3(.5f, -.5f, 0f),
                    Vector3(.5f, .5f, 0f), Vector3(-.5f, .5f, 0f)),
                triangleIndices = listOf(0, 1, 2, 0, 2, 3),
                normals = List(4) { Vector3(0f, 0f, 1f) },
                tangents = List(4) { Vector4(1f, 0f, 0f, 1f) },
                uv0 = listOf(Vector2(0f, 1f), Vector2(1f, 1f), Vector2(1f, 0f), Vector2(0f, 0f)),
            ), name = "SashPane",
        ))
        val glass = own(PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT)).apply {
            setBaseColor(Color4(.93f, .96f, .97f, 1f))
            setOpacity(.035f)
            setRoughness(.48f)
            setMetallic(0f)
            setNormalTexture(normalMap)
            setNormalScale(.30f)
            setDepthWrite(false)
        }
        fun sashWoodPiece(name: String, x: Float, width: Float, depth: Float = .018f) = model(
            sashRoot, name, sashBox, sashWood, Vector3(x, 0f, .007f), Vector3(width, 1f, depth),
        )
        val stile = .022f
        val slidingSash = SlidingSash(
            sashWoodPiece("BottomRail", 0f, APERTURE_X * 2),
            sashWoodPiece("TopRail", 0f, APERTURE_X * 2),
            sashWoodPiece("LeftStile", -APERTURE_X + stile / 2, stile),
            sashWoodPiece("RightStile", APERTURE_X - stile / 2, stile),
            sashWoodPiece("VerticalMuntin", 0f, SlidingSash.CROSS_WIDTH, depth = .015f),
            sashWoodPiece("HorizontalMuntin", 0f, 2f * (APERTURE_X - stile)),
            model(sashRoot, "Glass", paneMesh, glass, Vector3(0f, 0f, .008f),
                Vector3(2f * (APERTURE_X - stile), 1f, 1f)),
            APERTURE_Y,
            encounters,
        )
        sash = slidingSash
        root.components.set(AccessibilityComponent(
            label = "二楼夏晴街景窗",
            value = "点击窗面升起或放下木框玻璃窗。完全打开时，街上会随机出现一段互动。",
        ).apply { isAccessibilityElement = true })
        content.setAccessibilityActions(entity = root, semanticId = "window.city") {}

        // Export contract: metres, +Y up, main street along X, ground at Y=0.
        // Foreground begins at Z=36; second-floor eye height is 5.2 authored metres.
        // Skyline and sky never participate in physical frame fit.
        val cityPlacement = group(world, "CityPlacement")
        cityPlacement.addChild(environment)
        cityPlacement.addChild(signals)
        TrafficSignalSystem.retain()
        trafficRegistered = true
        signals.components.set(TrafficSignalComponent(lampMaterials, clouds).apply {
            encounters = this@CityScene.encounters
            sash = slidingSash
        })
        cityEntity = city
        groundEntity = ground
        worldEntity = world
        cityPlacementEntity = cityPlacement
        Log.i(TAG, "scene_attached awaiting_native_visual_bounds=true")
    }

    /** Started after native fit. Failure leaves the window and city usable. */
    suspend fun preloadEncounters() {
        val world = worldEntity ?: return
        if (encounterBundle != null) return
        var bundle: AssetBundle? = null
        var visitor: Entity? = null
        var heroAsset: Entity? = null
        var monsterAsset: Entity? = null
        var effectsBundle: AssetBundle? = null
        var effects: Entity? = null
        var flightGroup: Entity? = null
        var chaseGroup: Entity? = null
        var attached = false
        val materials = mutableListOf<PhysicallyBasedMaterial>()
        try {
            withContext(Dispatchers.IO) {
                val asset = AssetBundle.load("asset://takecopter.bundle")
                bundle = asset
                visitor = asset.loadModelSuspend(ENCOUNTER_SCENE)
            }
            val visitorRoot = requireNotNull(visitor)
            val sceneRoot = visitorRoot.getChildren().single()
            sceneRoot.requireChild("FlightActor").requireChild("TakeCopterRotor")
            sceneRoot.requireChild("RotorCruiseSweep")
            val spin = sceneRoot.requireChild("TakeCopterSpin")
            val motes = requireNotNull(sceneRoot.requireChild("RotorMotes").components.get<ParticleComponent>())
            motes.isEmitting = false
            val hero = ChaseRunner(Entity.loadSuspend("asset://city/hero_run.glb").also { heroAsset = it })
            val monster = ChaseRunner(Entity.loadSuspend("asset://city/kaiju_run.glb").also { monsterAsset = it })
            withContext(Dispatchers.IO) {
                val asset = AssetBundle.load("asset://chase_fx.bundle")
                effectsBundle = asset
                effects = asset.loadModelSuspend(CHASE_EFFECTS_SCENE)
            }
            val chaseEffects = requireNotNull(effects)
            val effectsRoot = chaseEffects.getChildren().single()
            val heroDust = ChaseDust(effectsRoot.requireChild("HeroDust")) { it.also(materials::add) }
            val monsterDust = ChaseDust(effectsRoot.requireChild("KaijuDust")) { it.also(materials::add) }
            // Don't attach to a world torn down while loading.
            if (worldEntity !== world) return
            val flight = group(world, "DoraemonFlyby").apply {
                flightGroup = this
                enabled = false
                addChild(visitorRoot)
                visitor = null
            }
            val flightTransform = requireNotNull(flight.components.get<TransformComponent>())
            flightTransform.setScaleVector(Vector3(.25f))
            val chase = group(world, "UltramanChase").apply {
                chaseGroup = this
                enabled = false
                addChild(chaseEffects)
                effects = null
            }
            hero.attachTo(group(chase, "UltramanRunner"))
            heroAsset = null
            monster.attachTo(group(chase, "KaijuRunner"))
            monsterAsset = null
            encounters.setChoices(listOf(
                DoraemonFlight(flight, flightTransform, spin, motes),
                UltramanChase(chase, hero, monster, heroDust, monsterDust),
            ))
            resources.addAll(materials)
            encounterBundle = bundle
            chaseEffectsBundle = effectsBundle
            attached = true
            Log.i(TAG, "encounters_ready asset=takecopter,hero_run,kaiju_run,chase_fx")
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Log.e(TAG, "encounters_load_failed", failure)
        } finally {
            if (!attached) {
                chaseGroup?.destroy()
                flightGroup?.destroy()
                effects?.destroy()
                monsterAsset?.destroy()
                heroAsset?.destroy()
                visitor?.destroy()
                effectsBundle?.close()
                bundle?.close()
                materials.asReversed().forEach { it.close() }
            }
        }
    }

    private fun placeCity(): Boolean {
        if (cityPlaced) return true
        val city = cityEntity ?: return false
        val ground = groundEntity ?: return false
        val world = worldEntity ?: return false
        val cityPlacement = cityPlacementEntity ?: return false
        val nativeBounds = city.getVisualBounds(relativeTo = cityPlacement, recursive = true, enabledOnly = true)
        if (nativeBounds.isEmpty()) return false
        // Buried shrub roots may extend below Y=0; anchor to the authored ground.
        val groundBounds = ground.getVisualBounds(relativeTo = cityPlacement, recursive = true, enabledOnly = true)
        if (groundBounds.isEmpty()) return false
        val cityScale = .18f
        val floorY = -5.2f * cityScale
        val streetOriginZ = -.07f
        val frontLimitZ = streetOriginZ + 36f * cityScale
        check(abs(groundBounds.min.y) < .001f && abs(groundBounds.max.z - 36f) < .001f) {
            "City ground does not match the second-floor intersection contract: $groundBounds"
        }
        val cityTransform = cityPlacement.components.get<TransformComponent>()!!
        cityTransform.setScaleVector(Vector3(cityScale))
        cityTransform.setPosition(Vector3(
            0f,
            floorY - groundBounds.min.y * cityScale,
            frontLimitZ - groundBounds.max.z * cityScale,
        ))
        val placedBounds = city.getVisualBounds(relativeTo = world, recursive = true, enabledOnly = true)
        val placedGround = ground.getVisualBounds(relativeTo = world, recursive = true, enabledOnly = true)
        val epsilon = .001f
        check(abs(placedGround.min.y - floorY) < epsilon && abs(placedGround.max.z - frontLimitZ) < epsilon) {
            "City ground placement failed: $placedGround"
        }
        Log.i(TAG, "city_loaded asset=city/anime_city.glb scale=$cityScale " +
            "owner=CityWorld native=$nativeBounds final=$placedBounds " +
            "ground=$placedGround " +
            "floor=$floorY front=$frontLimitZ epsilon=$epsilon numeric=PASS visual=UNOBSERVED")
        Log.i(TAG, "scene_ready portal=true scene=second_floor_reference_perspective assetRevision=14 cityRevision=13 materials=bright_comic_and_PBR_wood sky=independent_cloud_layers lighting=Cycles_bake_and_frame_lights " +
            "runtimeLights=2 animatedLenses=6 trafficCycle=green8_yellow2_red8 visual=UNOBSERVED")
        cityPlaced = true
        return true
    }

    fun fit(content: SpatialViewContent, size: IntSize): Boolean {
        if (size.width <= 0 || size.height <= 0) return false
        if (!placeCity()) return false
        if (size == fittedSize) return true
        val root = fittedRoot ?: return false
        val localOwner = owner ?: return false
        val woodenFrame = frame ?: return false
        val corner = content.convertPosition(Vector3.ZERO, ViewCoordinateSpace.Local, content.localSpatialCoordinateSpace)
        val half = Vector3(abs(corner.x), abs(corner.y), abs(corner.z))
        if (half.x <= 0f || half.y <= 0f || half.z <= 0f) return false
        val transform = root.components.get<TransformComponent>()!!
        transform.setScaleVector(Vector3(1f))
        transform.setPosition(Vector3.ZERO)
        val bounds = woodenFrame.getVisualBounds(relativeTo = localOwner, recursive = true, enabledOnly = true)
        if (bounds.isEmpty()) return false
        // Check every physical trim piece against the independent Portal opening.
        // A whole-frame union cannot prove that its centre is unobstructed.
        for (part in frameParts) {
            val partBounds = part.getVisualBounds(
                relativeTo = woodenFrame, recursive = true, enabledOnly = true)
            if (partBounds.isEmpty()) return false
            check(partBounds.max.x <= -APERTURE_X || partBounds.min.x >= APERTURE_X ||
                partBounds.max.y <= -APERTURE_Y || partBounds.min.y >= APERTURE_Y) {
                "Frame trim overlaps the clear aperture: $partBounds"
            }
        }
        Log.i(TAG, "clear_aperture owner=JapaneseCedarWindow width=${2 * APERTURE_X} " +
            "height=${2 * APERTURE_Y} checkedParts=${frameParts.size} overlappingParts=0 numeric=PASS visual=UNOBSERVED")
        val extent = bounds.max - bounds.min
        val scale = min(min(half.x * 2f / extent.x, half.y * 2f / extent.y), half.z * 2f / extent.z) * .99f
        val center = (bounds.min + bounds.max) * .5f
        transform.setScaleVector(Vector3(scale))
        // Anchor the frame to the bottom and back of the container, not its depth center.
        // PortalWorld keeps its virtual depth and moves together with the physical frame.
        transform.setPosition(Vector3(
            -center.x * scale,
            -half.y - bounds.min.y * scale,
            -half.z - bounds.min.z * scale,
        ))
        fittedSize = size
        val finalBounds = woodenFrame.getVisualBounds(relativeTo = localOwner, recursive = true, enabledOnly = true)
        val epsilon = .001f
        check(!finalBounds.isEmpty() &&
            abs(finalBounds.min.y + half.y) < epsilon &&
            abs(finalBounds.min.z + half.z) < epsilon &&
            finalBounds.min.x >= -half.x - epsilon && finalBounds.max.x <= half.x + epsilon &&
            finalBounds.max.y <= half.y + epsilon && finalBounds.max.z <= half.z + epsilon) {
            "Open frame does not fit SpatialView: half=$half final=$finalBounds"
        }
        Log.i(TAG, "frame_fit owner=WindowPlacement anchor=bottom_back viewport=$size half=$half " +
            "scale=$scale planned=$bounds final=$finalBounds epsilon=$epsilon numeric=PASS visual=UNOBSERVED")
        return true
    }

    fun close() {
        encounters.close()
        owner?.destroy()
        chaseEffectsBundle?.close()
        chaseEffectsBundle = null
        encounterBundle?.close()
        encounterBundle = null
        if (trafficRegistered) {
            TrafficSignalSystem.release()
            trafficRegistered = false
        }
        owner = null
        fittedRoot = null
        frame = null
        frameParts.clear()
        cityEntity = null
        groundEntity = null
        worldEntity = null
        cityPlacementEntity = null
        portalTapTarget = null
        sash = null
        cityPlaced = false
        resources.asReversed().forEach { it.close() }
        resources.clear()
        fittedSize = IntSize.Zero
    }

    companion object {
        const val TAG = "CityWindow"
        // Runtime key exported by Spatial Editor's takecopter.scenes.json.
        private const val ENCOUNTER_SCENE = "Scenes/Hi"
        private const val CHASE_EFFECTS_SCENE = "Scenes/Hi"
        private const val APERTURE_X = .556f
        private const val APERTURE_Y = .408f
        private val FRAME_PART_NAMES = listOf(
            "LeftJamb", "RightJamb", "Lintel", "BottomRail", "Sill", "SillApron",
            "HeaderMoulding", "LeftBead", "RightBead", "LeftRebate", "RightRebate",
        )
    }
}

private fun Entity.requireChild(name: String): Entity =
    requireNotNull(getChildren().singleOrNull { it.getName() == name }) {
        "Expected one direct child named $name"
    }
