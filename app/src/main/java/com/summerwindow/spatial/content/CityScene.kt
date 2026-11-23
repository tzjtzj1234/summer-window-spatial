package com.summerwindow.spatial.content

import android.util.Log
import androidx.compose.ui.unit.IntSize
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PortalComponent
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PortalMaterial
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.Resource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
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
        // One asynchronous load per SpatialView lifecycle; the returned hierarchy
        // owns the imported meshes/materials and is destroyed with placementOwner.
        val environment = Entity.loadSuspend("asset://city/anime_city.glb")
        // Blender exports these unique named subtrees in one self-contained GLB.
        // The sky belongs to the environment but must not participate in fit.
        val city = environment.findEntity("CityGeometry")
        val ground = city?.findEntity("DistantGround")
        val sky = environment.findEntity("SkyDome")?.components?.get<TransformComponent>()
        if (city == null || ground == null || sky == null) {
            environment.destroy()
            error("City asset is missing CityGeometry, DistantGround or SkyDome")
        }
        val woodenAsset = try {
            Entity.loadSuspend("asset://city/window_frame.glb")
        } catch (failure: Throwable) {
            environment.destroy()
            throw failure
        }
        val signals = try {
            Entity.loadSuspend("asset://city/traffic_lenses.glb")
        } catch (failure: Throwable) {
            woodenAsset.destroy()
            environment.destroy()
            throw failure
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
        root.components.set(AccessibilityComponent(
            label = "二楼夏晴街景窗",
            value = "从二楼木纹窗框俯看晴天路口，红绿灯循环切换，远处有瓦顶店屋、斑马线与树影",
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
        signals.components.set(TrafficSignalComponent(lampMaterials, sky))
        cityEntity = city
        groundEntity = ground
        worldEntity = world
        cityPlacementEntity = cityPlacement
        Log.i(TAG, "scene_attached awaiting_native_visual_bounds=true")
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
        Log.i(TAG, "scene_ready portal=true scene=second_floor_reference_perspective assetRevision=13 cityRevision=13 materials=bright_comic_and_PBR_wood sky=refmatch_slow_drift lighting=Cycles_bake_and_frame_lights " +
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
        owner?.destroy()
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
        cityPlaced = false
        resources.asReversed().forEach { it.close() }
        resources.clear()
        fittedSize = IntSize.Zero
    }

    companion object {
        const val TAG = "CityWindow"
        private const val APERTURE_X = .556f
        private const val APERTURE_Y = .408f
        private val FRAME_PART_NAMES = listOf(
            "LeftJamb", "RightJamb", "Lintel", "BottomRail", "Sill", "SillApron",
            "HeaderMoulding", "LeftBead", "RightBead", "LeftRebate", "RightRebate",
        )
    }
}
