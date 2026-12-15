package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Cubemap
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.decals.CameraGroupStrategy
import com.badlogic.gdx.graphics.g3d.decals.Decal
import com.badlogic.gdx.graphics.g3d.decals.DecalBatch
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MachineCategory
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.core.UiThemeState
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.V4AssetManager
import com.factorysim.endfield.core.WorkerType
import com.factorysim.endfield.core.andonAt
import com.factorysim.endfield.core.workerAt
import com.factorysim.endfield.logistics.LogisticsManager
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.GridCoord
import net.mgsx.gltf.scene3d.attributes.PBRColorAttribute
import net.mgsx.gltf.scene3d.attributes.PBRCubemapAttribute
import net.mgsx.gltf.scene3d.attributes.PBRFloatAttribute
import net.mgsx.gltf.scene3d.attributes.PBRTextureAttribute
import net.mgsx.gltf.scene3d.lights.DirectionalShadowLight
import net.mgsx.gltf.scene3d.scene.Scene
import net.mgsx.gltf.scene3d.scene.SceneManager
import net.mgsx.gltf.scene3d.shaders.PBRDepthShaderProvider
import net.mgsx.gltf.scene3d.shaders.PBRShaderProvider
import net.mgsx.gltf.scene3d.utils.IBLBuilder
import java.util.EnumSet
import kotlin.math.min
import kotlin.math.sqrt

/**
 * V4 renderer: true PBR (gdx-gltf) with image based lighting, a real-time directional shadow map,
 * a normal-mapped mobile-sized concrete floor, ground-mounted Andon beacons, 3D workers and CPU particles.
 *
 * Any machine / prop whose .glb is missing in [V4AssetManager] falls back to [ProceduralModelFactory]
 * geometry (converted to PBR materials on the fly), so the game always renders.
 */
class V4PbrWorldRenderer(
    private val cameraController: IsometricCameraController,
    private val assets: V4AssetManager
) : Disposable {

    companion object {
        private const val ITEM_Y = 0.27f
        private const val TUNNEL_RANGE = 4
        private const val DEFAULT_GRID = 32
        private const val MAX_BONES = 24
        private const val SHADOW_MAP = 2048
        private const val FLOOR_TILE_SIZE = 4f
        private const val BELT_SPEED = 0.68f
        private const val FAST_SPEED = 1.45f
        /**
         * Sumbu geser UV sabuk. true = offsetV (pola chevron di tekstur melintang terhadap sumbu V);
         * ubah ke false bila pada model tertentu arah gerak sabuk berada di sumbu U.
         */
        private const val BELT_UV_SCROLL_AXIS_V = true
        /**
         * Arah geser. Bila sabuk tampak berjalan berlawanan dengan arah gerak item, ubah ke -1f
         * (tidak perlu menyentuh bagian lain kode).
         */
        private const val BELT_UV_DIRECTION = 1f
        /**
         * Kerapatan tiling tekstur sabuk (scaleU/scaleV). Pilih kelipatan 0.25f agar putaran
         * offset menyambung tanpa lompatan.
         */
        private const val BELT_UV_SCALE = 2.0f
        /** Fase sabuk dibungkus pada nilai ini (kelipatan semua BELT_UV_SCALE yang wajar). */
        private const val BELT_PHASE_WRAP = 16f
        /** Offset awal non-nol agar varian shader transform UV ikut dikompilasi. */
        private const val UV_EPSILON = 0.0001f
        private const val TUNNEL_ITEM_Y = -0.35f
        private const val TUNNEL_EXIT_YAW = 180f

        private const val GROUND_Y = 0.01f
        private const val BEACON_DX = 0.36f
        private const val BEACON_DZ = 0.36f
        private const val WORKER_DX = -0.34f
        private const val WORKER_DZ = 0.32f
        /** Worker model faces +Z; this yaw turns it toward the machine centre from its corner. */
        private val WORKER_FACE_YAW = MathUtils.atan2(-WORKER_DX, -WORKER_DZ) * MathUtils.radiansToDegrees

        private const val TEX_ALBEDO = "textures/floor_albedo.png"
        private const val TEX_NORMAL = "textures/floor_normal.png"
        private const val TEX_ROUGH = "textures/floor_roughness.png"
        private const val PROP_ANDON = "andon_ground"
        private const val PROP_HUMAN = "worker_human"
        private const val PROP_ROBOT = "worker_robot"

        private const val MAX_PARTICLES = 520

        /** Only these get a ground Andon beacon + a worker. Utility / Storage / Belts never do. */
        private val PRODUCTION_TYPES: Set<MachineType> = EnumSet.of(
            MachineType.CRUSHER, MachineType.SMELTER, MachineType.MOLDING_MACHINE,
            MachineType.CHEMICAL_MIXER, MachineType.ASSEMBLER,
            MachineType.QC_STATION, MachineType.INCINERATOR
        )

        private val OPEN_TABLE_TYPES: Set<MachineType> = EnumSet.of(
            MachineType.ASSEMBLER, MachineType.QC_STATION, MachineType.PACKAGING_MACHINE
        )

        private val MACHINE_GLOW_KEYS = listOf("glow_amber", "glow_blue", "screen")
        private val LOGISTICS_GLOW_KEYS = listOf("glow_amber", "glow_green", "glow_red")
    }

    // ------------------------------------------------------------------ public state (frozen contract)

    val modelFactory: ProceduralModelFactory = ProceduralModelFactory()

    var selectedTile: GridCoord? = null
    var ghost: GhostPreview? = null
    var dragGhostPath: List<Pair<GridCoord, Direction>> = emptyList()
    var powerCoverageTiles: Collection<GridCoord> = emptyList()
    /** Pasang dari pemilik renderer; bila null dipakai pencarian tunnel lokal. */
    var logisticsManager: LogisticsManager? = null

    // ------------------------------------------------------------------ PBR pipeline

    private val realistic = V3RealisticModels(modelFactory)
    private val sceneManager = SceneManager(
        PBRShaderProvider.createDefault(MAX_BONES),
        PBRDepthShaderProvider(com.badlogic.gdx.graphics.g3d.shaders.DepthShader.Config().apply { numBones = MAX_BONES })
    )
    private val sun = DirectionalShadowLight(SHADOW_MAP, SHADOW_MAP, 40f, 40f, 0.1f, 90f)
    private var brdfLut: Texture? = null
    private var diffuseCubemap: Cubemap? = null
    private var specularCubemap: Cubemap? = null
    private var initialised = false
    private var lastDark: Boolean? = null

    // plain (non-PBR) pass for belt items and translucent ghosts
    private val plainBatch = ModelBatch()
    private val plainAmbient = ColorAttribute(ColorAttribute.AmbientLight, 0.55f, 0.52f, 0.48f, 1f)
    private val plainSun = DirectionalLight().set(1.0f, 0.96f, 0.88f, -0.55f, -1f, -0.35f)
    private val plainFill = DirectionalLight().set(1.0f, 0.96f, 0.88f, 0.6f, -0.35f, 0.7f)
    private val plainEnv = Environment().apply {
        set(plainAmbient)
        add(plainSun)
        add(plainFill)
    }
    private val shapeRenderer = ShapeRenderer()

    private var time = 0f
    private var frame = 0

    // floor
    private var floorScene: Scene? = null
    private var floorOwnModel: Model? = null
    private var floorWidth = 0
    private var floorDepth = 0
    private var floorWasPbr = false
    private var floorAttached = false

    // dynamic visuals
    private class Glow(val color: Color, val base: Color)
    private class Joint(val node: Node, val base: Quaternion)

    private class MachineVisual(val scene: Scene, val procedural: Boolean) {
        var stamp = 0
        var clock = 0f
        var sceneAttached = true
        var beacon: Scene? = null
        var beaconAttached = false
        var beaconGlow: List<Material> = emptyList()
        var beaconState: AndonState? = null
        var worker: Scene? = null
        var workerAttached = false
        var workerRig: WorkerRig? = null
        var workerType: WorkerType? = null
        val fxAcc = FloatArray(3)
        var glows: List<Glow> = emptyList()
        var joints: List<Joint?> = emptyList()
    }

    /** Satu atribut tekstur yang digeser; [tiling] = scaleU/V yang dipakai atribut ini. */
    private class BeltLayer(val attribute: TextureAttribute, val tiling: Float)

    private class NodeVisual(val scene: Scene, val procedural: Boolean, val exit: Boolean) {
        var stamp = 0
        var sceneAttached = true
        var scrollOffset = 0f
        var scrollTextures: List<BeltLayer> = emptyList()
        var glows: List<Glow> = emptyList()
    }

    private val machineVisuals = HashMap<MachineEntity, MachineVisual>()
    private val nodeVisuals = HashMap<LogisticsNode, NodeVisual>()
    private val ghostInstances = HashMap<Pair<MachineType, Boolean>, ModelInstance>()
    private val itemInstances = HashMap<MaterialId, ModelInstance>()
    private val tmpQuat = Quaternion()

    // particles
    private val fx = Fx()

    // ------------------------------------------------------------------ lifecycle

    fun resize(width: Int, height: Int) {
        cameraController.resize(width, height)
    }

    private fun ensureInit() {
        if (initialised) return
        initialised = true

        sun.direction.set(-0.55f, -1f, -0.35f).nor()
        sceneManager.environment.add(sun)
        sceneManager.setAmbientLight(0.12f)

        try {
            val ibl = IBLBuilder.createOutdoor(sun)
            val diffuse = ibl.buildIrradianceMap(32)
            val specular = ibl.buildRadianceMap(7)
            ibl.dispose()
            diffuseCubemap = diffuse
            specularCubemap = specular
            val lut = Texture(Gdx.files.classpath("net/mgsx/gltf/shaders/brdfLUT.png"))
            lut.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
            brdfLut = lut
            sceneManager.environment.set(PBRTextureAttribute(PBRTextureAttribute.BRDFLUTTexture, lut))
            sceneManager.environment.set(PBRCubemapAttribute.createSpecularEnv(specular))
            sceneManager.environment.set(PBRCubemapAttribute.createDiffuseEnv(diffuse))
        } catch (t: Throwable) {
            Gdx.app.error("V4PbrWorldRenderer", "IBL setup failed, using direct light only: " + t.message)
        }

        fx.init()
    }

    fun render(
        delta: Float,
        machines: Collection<MachineEntity>,
        logisticsNodes: Collection<LogisticsNode>,
        timeSec: Float,
        viewportWidth: Int = Gdx.graphics.backBufferWidth,
        viewportHeight: Int = Gdx.graphics.backBufferHeight
    ) {
        time = timeSec
        frame++
        ensureInit()
        cameraController.update(delta)
        sceneManager.setCamera(cameraController.camera)
        applyTheme()
        syncFloor()
        floorScene?.let { floorAttached = setSceneAttached(it, floorAttached, visibleFloor()) }
        syncMachines(machines, delta)
        syncLogistics(logisticsNodes, delta)
        fx.update(delta)

        Gdx.gl.glViewport(0, 0, viewportWidth, viewportHeight)
        Gdx.gl.glDepthMask(true)
        if (UiThemeState.isDarkTheme) {
            Gdx.gl.glClearColor(0.53f, 0.78f, 0.94f, 1f)
        } else {
            Gdx.gl.glClearColor(0.87f, 0.84f, 0.78f, 1f)
        }
        val coverage = if (Gdx.graphics.bufferFormat.coverageSampling) GL20.GL_COVERAGE_BUFFER_BIT_NV else 0
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT or coverage)

        sceneManager.update(delta)
        sceneManager.render()
        Gdx.gl.glViewport(0, 0, viewportWidth, viewportHeight)

        plainBatch.begin(cameraController.camera)
        for (node in logisticsNodes) {
            val x = node.coord.x + 0.5f
            val z = node.coord.z + 0.5f
            if (visible(x, z)) renderItems(node, x, z)
        }
        renderWorkbenchItems(machines)
        renderGhost()
        renderDragPath()
        plainBatch.end()

        fx.render()
        renderOverlays(logisticsNodes)
        renderTunnelLinks(logisticsNodes)
    }

    // ------------------------------------------------------------------ theme / lighting

    private fun applyTheme() {
        val dark = UiThemeState.isDarkTheme
        if (lastDark == dark) return
        lastDark = dark
        if (dark) {
            Gdx.gl.glClearColor(0.53f, 0.78f, 0.94f, 1f)
            sun.baseColor.set(0.72f, 0.78f, 1.0f, 1f)
            sun.intensity = 1.6f
            sceneManager.setAmbientLight(0.06f)
            plainAmbient.color.set(0.34f, 0.35f, 0.42f, 1f)
            plainSun.color.set(0.5f, 0.44f, 0.38f, 1f)
            plainFill.color.set(0.18f, 0.24f, 0.38f, 1f)
        } else {
            Gdx.gl.glClearColor(0.87f, 0.84f, 0.78f, 1f)
            sun.baseColor.set(1.0f, 0.94f, 0.84f, 1f)
            sun.intensity = 3.2f
            sceneManager.setAmbientLight(0.14f)
            plainAmbient.color.set(0.55f, 0.52f, 0.48f, 1f)
            plainSun.color.set(0.62f, 0.56f, 0.46f, 1f)
            plainFill.color.set(0.18f, 0.22f, 0.3f, 1f)
        }
        sun.updateColor()
    }

    // ------------------------------------------------------------------ floor (mobile-sized PBR concrete)

    private fun syncFloor() {
        val width = cameraController.grid?.width ?: DEFAULT_GRID
        val depth = cameraController.grid?.height ?: DEFAULT_GRID
        val albedo = assets.getTexture(TEX_ALBEDO)
        val hasPbr = albedo != null
        if (floorScene != null && width == floorWidth && depth == floorDepth && hasPbr == floorWasPbr) return

        floorScene?.let { sceneManager.removeScene(it) }
        floorAttached = false
        floorOwnModel?.dispose()
        floorOwnModel = null

        val instance: ModelInstance
        if (albedo != null) {
            val model = buildPbrFloor(width, depth, albedo, assets.getTexture(TEX_NORMAL), assets.getTexture(TEX_ROUGH))
            floorOwnModel = model
            instance = ModelInstance(model)
        } else {
            instance = ModelInstance(modelFactory.getFloorModel(width, depth))
            pbrify(instance)
        }
        val scene = Scene(instance)
        sceneManager.addScene(scene, false)
        floorScene = scene
        floorAttached = true
        floorWidth = width
        floorDepth = depth
        floorWasPbr = hasPbr

        // shadow frustum follows the factory footprint
        val span = maxOf(width, depth) * 1.45f
        sun.setViewport(span, span, 0.1f, span * 2.4f)
        sun.setCenter(Vector3(width * 0.5f, 0f, depth * 0.5f))
    }

    private fun buildPbrFloor(width: Int, depth: Int, albedo: Texture, normal: Texture?, rough: Texture?): Model {
        for (tex in listOfNotNull(albedo, normal, rough)) {
            tex.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat)
            val mip = tex.textureData?.useMipMaps() == true
            tex.setFilter(
                if (mip) Texture.TextureFilter.MipMapLinearLinear else Texture.TextureFilter.Linear,
                Texture.TextureFilter.Linear
            )
        }
        val mat = Material("floor_pbr")
        mat.set(PBRColorAttribute.createBaseColorFactor(Color(Color.WHITE)))
        mat.set(PBRTextureAttribute(PBRTextureAttribute.BaseColorTexture, albedo))
        if (normal != null) mat.set(PBRTextureAttribute(PBRTextureAttribute.NormalTexture, normal))
        if (rough != null) mat.set(PBRTextureAttribute(PBRTextureAttribute.MetallicRoughnessTexture, rough))
        // roughness comes from the texture's green channel; metallic factor 0 ignores its blue channel
        mat.set(PBRFloatAttribute.createMetallic(0f))
        mat.set(PBRFloatAttribute.createRoughness(1f))

        val mb = ModelBuilder()
        mb.begin()
        val part = mb.part(
            "floor", GL20.GL_TRIANGLES,
            (Usage.Position or Usage.Normal or Usage.TextureCoordinates).toLong(), mat
        )
        val w = width.toFloat()
        val d = depth.toFloat()
        part.setUVRange(0f, 0f, w / FLOOR_TILE_SIZE, d / FLOOR_TILE_SIZE)
        part.rect(
            0f, 0f, d,
            w, 0f, d,
            w, 0f, 0f,
            0f, 0f, 0f,
            0f, 1f, 0f
        )
        return mb.end()
    }

    // ------------------------------------------------------------------ helpers

    private fun visible(x: Float, z: Float): Boolean =
        cameraController.camera.frustum.sphereInFrustum(x, 0.6f, z, 1.2f)

    private fun visibleFloor(): Boolean {
        val radius = sqrt((floorWidth * floorWidth + floorDepth * floorDepth).toFloat()) * 0.5f
        return cameraController.camera.frustum.sphereInFrustum(
            floorWidth * 0.5f, 0f, floorDepth * 0.5f, radius
        )
    }

    private fun yawOf(direction: Direction): Float = when (direction) {
        Direction.EAST -> 0f
        Direction.NORTH -> 90f
        Direction.WEST -> 180f
        Direction.SOUTH -> -90f
    }

    private fun machineYawOf(type: MachineType, direction: Direction, procedural: Boolean): Float {
        val offset = if (procedural) 0f else assets.getYawOffsetDeg(type)
        return yawOf(direction) + offset
    }

    private fun place(
        instance: ModelInstance,
        x: Float,
        z: Float,
        facing: Direction,
        type: MachineType,
        procedural: Boolean = false,
        extraYaw: Float = 0f
    ) {
        instance.transform.idt().translate(x, 0f, z)
            .rotate(Vector3.Y, machineYawOf(type, facing, procedural) + extraYaw)
    }

    /** Places an object at a local offset of the machine's tile, rotated together with `machine.facing`. */
    private fun placeLocal(
        instance: ModelInstance, x: Float, z: Float, facing: Direction,
        lx: Float, ly: Float, lz: Float, extraYaw: Float
    ) {
        instance.transform.idt()
            .translate(x, 0f, z)
            .rotate(Vector3.Y, yawOf(facing))
            .translate(lx, ly, lz)
            .rotate(Vector3.Y, extraYaw)
    }

    private fun prop(name: String) =
        assets.getPropScene(name) ?: assets.getPropScene("models/props/$name.glb")

    private fun removeScene(scene: Scene?) {
        if (scene != null) sceneManager.removeScene(scene)
    }

    private fun setSceneAttached(scene: Scene, attached: Boolean, shouldAttach: Boolean): Boolean {
        if (attached == shouldAttach) return attached
        if (shouldAttach) sceneManager.addScene(scene, false) else sceneManager.removeScene(scene)
        return shouldAttach
    }

    private fun startFirstAnimation(scene: Scene) {
        val controller = scene.animationController ?: return
        val first = scene.modelInstance.animations.firstOrNull() ?: return
        controller.setAnimation(first.id, -1)
    }

    // ------------------------------------------------------------------ machines

    private fun createMachineVisual(machine: MachineEntity): MachineVisual {
        val asset = assets.getMachineScene(machine.type)
        val visual = if (asset != null) {
            val scene = Scene(asset.scene)
            startFirstAnimation(scene)
            MachineVisual(scene, false)
        } else {
            val inst = ModelInstance(modelFactory.getMachineModel(machine.type))
            pbrify(inst)
            MachineVisual(Scene(inst), true)
        }
        // glow disiapkan sebelum addScene agar shader menyertakan emissive
        visual.glows = collectGlows(visual.scene.modelInstance, MACHINE_GLOW_KEYS)
        sceneManager.addScene(visual.scene, false)
        return visual
    }

    private fun collectGlows(instance: ModelInstance, keys: List<String>): List<Glow> {
        val result = ArrayList<Glow>()
        for (material in instance.materials) {
            val id = (material.id ?: "").lowercase()
            val key = keys.firstOrNull { id.contains(it) } ?: continue
            val existing = material.get(ColorAttribute.Emissive) as? ColorAttribute
            val emissive: ColorAttribute = if (existing == null || existing.color.r + existing.color.g + existing.color.b < 0.01f) {
                val c = when (key) {
                    "glow_amber" -> Color(1f, 0.55f, 0.08f, 1f)
                    "glow_green" -> Color(0.1f, 0.95f, 0.45f, 1f)
                    "glow_red" -> Color(1f, 0.15f, 0.1f, 1f)
                    "glow_blue" -> Color(0.2f, 0.65f, 1f, 1f)
                    else -> Color(0.3f, 0.85f, 0.9f, 1f)
                }
                ColorAttribute.createEmissive(c).also { material.set(it) }
            } else {
                existing
            }
            result.add(Glow(emissive.color, Color(emissive.color)))
        }
        return result
    }

    private fun applyGlow(glows: List<Glow>, k: Float) {
        for (g in glows) g.color.set(g.base.r * k, g.base.g * k, g.base.b * k, 1f)
    }

    private fun disposeMachineVisual(v: MachineVisual) {
        removeScene(v.scene)
        removeScene(v.beacon)
        removeScene(v.worker)
    }

    private fun syncMachines(machines: Collection<MachineEntity>, delta: Float) {
        for (machine in machines) {
            val v = machineVisuals.getOrPut(machine) { createMachineVisual(machine) }
            v.stamp = frame
            updateMachine(v, machine, delta)
        }
        if (machineVisuals.size > machines.size) {
            val it = machineVisuals.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.stamp != frame) {
                    disposeMachineVisual(e.value)
                    it.remove()
                }
            }
        }
    }

    private fun updateMachine(v: MachineVisual, machine: MachineEntity, delta: Float) {
        val x = machine.coord.x + 0.5f
        val z = machine.coord.z + 0.5f
        val status = machine.metrics.status
        val working = status != BottleneckStatus.NO_POWER_GRAY &&
            (machine.isCrafting || machine.type.category == MachineCategory.UTILITY)
        if (working) v.clock += delta

        val instance = v.scene.modelInstance
        val inView = visible(x, z)
        v.sceneAttached = setSceneAttached(v.scene, v.sceneAttached, inView)
        place(instance, x, z, machine.facing, machine.type, v.procedural)
        machine.updateAnimation(delta)
        if (v.procedural) {
            modelFactory.animate(instance, v.clock + (machine.coord.x * 7 + machine.coord.z * 13) * 0.1f)
        } else {
            v.scene.animationController?.paused = !working
            applyMechanicalMotion(instance, machine)
        }
        val glowLevel = when {
            !machine.isPowered -> 0.08f
            machine.isAnimating -> 1.05f + 0.55f * MathUtils.sin(machine.animClockSec * MathUtils.PI2 * 1.2f)
            else -> 0.65f
        }
        applyGlow(v.glows, glowLevel)

        if (machine.type in PRODUCTION_TYPES) {
            updateBeacon(v, machine, x, z)
            updateWorker(v, machine, x, z, working)
        } else {
            // Utility / Storage / Belts: never an Andon lamp, never a worker.
            if (v.beacon != null) { removeScene(v.beacon); v.beacon = null; v.beaconAttached = false; v.beaconGlow = emptyList(); v.beaconState = null }
            if (v.worker != null) { removeScene(v.worker); v.worker = null; v.workerAttached = false; v.workerRig = null; v.workerType = null }
        }

        if (working && inView) emitParticles(v, machine, x, z, delta)
    }

    /** Gerak seluruh badan mesin karena GLB hanya punya satu mesh tanpa animasi. */
    private fun applyMechanicalMotion(instance: ModelInstance, machine: MachineEntity) {
        val blend = machine.animBlend
        if (blend <= 0f) return
        val phase = machine.animClockSec * MathUtils.PI2
        val t = instance.transform
        when (machine.type) {
            MachineType.CRUSHER -> t.translate(
                MathUtils.sin(phase * 7f) * 0.012f * blend,
                kotlin.math.abs(MathUtils.sin(phase * 3f)) * 0.018f * blend,
                MathUtils.cos(phase * 5f) * 0.008f * blend
            )
            MachineType.MOLDING_MACHINE, MachineType.PACKAGING_MACHINE -> {
                val press = kotlin.math.abs(MathUtils.sin(phase * 0.8f))
                val squash = press * press * press * 0.06f * blend
                t.scale(1f + squash * 0.35f, 1f - squash, 1f + squash * 0.35f)
            }
            MachineType.CHEMICAL_MIXER -> t.rotate(Vector3.Y, MathUtils.sin(phase * 1.5f) * 3f * blend)
            MachineType.SMELTER, MachineType.INCINERATOR -> {
                val breathe = MathUtils.sin(phase * 0.9f) * 0.018f * blend
                t.scale(1f + breathe, 1f + breathe, 1f + breathe)
            }
            else -> t.translate(0f, kotlin.math.abs(MathUtils.sin(phase * 1.4f)) * 0.022f * blend, 0f)
        }
    }

    // ------------------------------------------------------------------ ground Andon beacon

    private fun andonStateFor(machine: MachineEntity): AndonState {
        val coord = machine.coord
        val fallback = when {
            V3RuntimeState.workerAt(coord)?.isBroken == true -> AndonState.BROKEN_RED
            !machine.isPowered -> AndonState.NO_POWER_GRAY
            else -> AndonState.RUNNING_GREEN
        }
        return V3RuntimeState.andonAt(coord, fallback)
    }

    private fun createBeacon(v: MachineVisual, state: AndonState) {
        val asset = prop(PROP_ANDON)
        val scene: Scene
        val glow: List<Material>
        if (asset != null) {
            scene = Scene(asset.scene)
            val all = scene.modelInstance.materials.toList()
            val named = all.filter { m ->
                val id = (m.id ?: "").lowercase()
                id.contains("lens") || id.contains("glow") || id.contains("lamp") ||
                    id.contains("light") || id.contains("led") || id.contains("emissive")
            }
            glow = if (named.isNotEmpty()) named else all
        } else {
            val inst = ModelInstance(realistic.getGroundAndonModel(state))
            pbrify(inst)
            scene = Scene(inst)
            glow = listOfNotNull(inst.getMaterial(V3RealisticModels.GLOW_ID))
        }
        sceneManager.addScene(scene, false)
        v.beacon = scene
        v.beaconAttached = true
        v.beaconGlow = glow
        v.beaconState = state
    }

    private fun updateBeacon(v: MachineVisual, machine: MachineEntity, x: Float, z: Float) {
        val state = andonStateFor(machine)
        if (v.beacon == null) createBeacon(v, state)
        val scene = v.beacon ?: return
        v.beaconAttached = setSceneAttached(scene, v.beaconAttached, visible(x, z))
        placeLocal(scene.modelInstance, x, z, machine.facing, BEACON_DX, GROUND_Y, BEACON_DZ, 0f)

        val phase = machine.coord.x * 0.37f + machine.coord.z * 0.61f
        tintBeacon(v.beaconGlow, state, pulseFactor(state, time, phase))
        v.beaconState = state
    }

    private fun smoothstep(s: Float): Float = s * s * (3f - 2f * s)

    private fun pulseFactor(state: AndonState, t: Float, phase: Float): Float = when (state) {
        AndonState.RUNNING_GREEN -> 1f
        AndonState.WARNING_YELLOW -> {
            val s = 0.5f + 0.5f * MathUtils.sin(MathUtils.PI2 * 0.8f * t + phase)
            0.25f + 0.75f * smoothstep(s)
        }
        AndonState.BROKEN_RED -> {
            val s = 0.5f + 0.5f * MathUtils.sin(MathUtils.PI2 * 1.8f * t + phase)
            0.10f + 0.90f * smoothstep(s)
        }
        AndonState.NO_POWER_GRAY -> 0.6f
    }

    private fun tintBeacon(glow: List<Material>, state: AndonState, f: Float) {
        val e = AndonPalette.emissive(state)
        val d = AndonPalette.diffuse(state)
        val k = 0.6f + 0.4f * f
        val boost = 1.7f
        for (m in glow) {
            val em = m.get(ColorAttribute.Emissive) as? ColorAttribute
            if (em != null) em.color.set(e.r * f * boost, e.g * f * boost, e.b * f * boost, 1f)
            else m.set(ColorAttribute.createEmissive(e.r * f * boost, e.g * f * boost, e.b * f * boost, 1f))

            (m.get(ColorAttribute.Diffuse) as? ColorAttribute)?.color?.set(d.r * k, d.g * k, d.b * k, 1f)
            (m.get(PBRColorAttribute.BaseColorFactor) as? PBRColorAttribute)?.color?.set(d.r * k, d.g * k, d.b * k, 1f)
        }
    }

    // ------------------------------------------------------------------ 3D workers

    private fun updateWorker(v: MachineVisual, machine: MachineEntity, x: Float, z: Float, working: Boolean) {
        val assignment = V3RuntimeState.workerAt(machine.coord)
        if (assignment == null) {
            if (v.worker != null) { removeScene(v.worker); v.worker = null; v.workerAttached = false; v.workerRig = null; v.workerType = null }
            return
        }
        if (v.worker == null || v.workerType != assignment.type) {
            removeScene(v.worker)
            v.workerAttached = false
            val asset = prop(if (assignment.type == WorkerType.HUMAN) PROP_HUMAN else PROP_ROBOT)
            if (asset != null) {
                val scene = Scene(asset.scene)
                startFirstAnimation(scene)
                v.worker = scene
                v.workerRig = null
                v.joints = (1..6).map { i ->
                    scene.modelInstance.getNode("joint_$i", true)?.let { Joint(it, Quaternion(it.rotation)) }
                }
            } else {
                val rig = realistic.createWorkerRig(assignment.type)
                v.worker = Scene(rig.instance)
                v.workerRig = rig
                v.joints = emptyList()
            }
            v.workerType = assignment.type
            sceneManager.addScene(v.worker, false)
            v.workerAttached = true
        }
        val scene = v.worker ?: return
        v.workerAttached = setSceneAttached(scene, v.workerAttached, visible(x, z))
        val broken = assignment.isBroken
        val active = working && !broken
        val seed = machine.coord.x * 0.9f + machine.coord.z * 1.3f

        val bob = if (assignment.type == WorkerType.HUMAN) {
            MathUtils.sin(time * (if (active) 6f else 1.6f) + seed) * (if (active) 0.004f else 0.0015f)
        } else 0f
        val sway = if (assignment.type == WorkerType.HUMAN && !broken)
            MathUtils.sin(time * 0.7f + seed) * 4f else 0f

        placeLocal(scene.modelInstance, x, z, machine.facing, WORKER_DX, GROUND_Y + bob, WORKER_DZ, WORKER_FACE_YAW + sway)

        val rig = v.workerRig
        if (rig != null) {
            rig.animate(time + seed, active, assignment.isFatigued, broken)
        } else {
            scene.animationController?.paused = !active
            if (assignment.type != WorkerType.HUMAN) animateRobotJoints(v, scene, machine, broken)
        }
    }

    private fun animateRobotJoints(v: MachineVisual, scene: Scene, machine: MachineEntity, broken: Boolean) {
        if (v.joints.all { it == null }) return
        val blend = if (broken) 0f else machine.animBlend
        val phase = machine.animClockSec * MathUtils.PI2 * 0.7f
        for ((i, joint) in v.joints.withIndex()) {
            if (joint == null) continue
            // joint_1/4/6 berputar pada sumbu Y, joint_2/3/5 menekuk pada sumbu X
            val yawJoint = i == 0 || i == 3 || i == 5
            val amplitude = when (i) {
                0 -> 28f
                1 -> 16f
                2 -> 22f
                3 -> 30f
                4 -> 20f
                else -> 45f
            }
            val angle = MathUtils.sin(phase * (if (i >= 3) 2f else 1f) + i * 0.9f) * amplitude * blend
            tmpQuat.setFromAxis(if (yawJoint) Vector3.Y else Vector3.X, angle)
            joint.node.rotation.set(joint.base).mul(tmpQuat)
        }
        scene.modelInstance.calculateTransforms()
    }

    // ------------------------------------------------------------------ logistics (belts, splitters, tunnels)

    private fun createNodeVisual(node: LogisticsNode, exit: Boolean): NodeVisual {
        val asset = assets.getMachineScene(node.type)
        val visual = if (asset != null) {
            val scene = Scene(asset.scene).also { startFirstAnimation(it) }
            NodeVisual(scene, false, exit)
        } else {
            val model = if (exit) modelFactory.getUndergroundExitModel() else modelFactory.getMachineModel(node.type)
            val inst = ModelInstance(model)
            pbrify(inst)
            NodeVisual(Scene(inst), true, exit)
        }
        val instance = visual.scene.modelInstance
        visual.scrollTextures = cloneBeltTextureAttributes(instance, visual.procedural)
        applyLogisticsEmissive(instance, node.type)
        visual.glows = collectGlows(instance, LOGISTICS_GLOW_KEYS)
        sceneManager.addScene(visual.scene, false)
        return visual
    }

    private fun cloneBeltTextureAttributes(instance: ModelInstance, procedural: Boolean): List<BeltLayer> {
        val scrolling = ArrayList<BeltLayer>()
        val beltTex = assets.obtainBeltTexture()
        val belts = instance.materials.filter { m ->
            val id = (m.id ?: "").lowercase()
            id.contains("rubber") || id.contains("belt")
        }
        // model prosedural tanpa material bernama rubber: geser material bertekstur apa pun
        val targets: Iterable<Material> = if (belts.isEmpty() && procedural) instance.materials else belts
        for (material in targets) {
            var baseColor = material.get(PBRTextureAttribute.BaseColorTexture) as? TextureAttribute
            val diffuse = material.get(TextureAttribute.Diffuse) as? TextureAttribute
            if (baseColor == null && diffuse == null && material in belts) {
                // cadangan bila injeksi V4AssetManager tidak terjadi (mis. .glb hilang)
                val attr = PBRTextureAttribute(PBRTextureAttribute.BaseColorTexture, beltTex)
                material.set(attr)
                material.set(PBRColorAttribute.createBaseColorFactor(Color(1f, 1f, 1f, 1f)))
                baseColor = attr
            }
            for (attribute in listOfNotNull(baseColor, diffuse).distinct()) {
                // salin per instance agar offset tiap sabuk independen
                val copy = attribute.copy() as TextureAttribute
                copy.textureDescription.uWrap = Texture.TextureWrap.Repeat
                copy.textureDescription.vWrap = Texture.TextureWrap.Repeat
                // tiling hanya untuk tekstur sabuk prosedural; tekstur bawaan model dibiarkan
                val tiling = if (copy.textureDescription.texture === beltTex) BELT_UV_SCALE else 1f
                copy.scaleU = tiling
                copy.scaleV = tiling
                copy.offsetU = UV_EPSILON
                copy.offsetV = UV_EPSILON
                material.set(copy)
                scrolling.add(BeltLayer(copy, tiling))
            }
        }
        return scrolling
    }

    private fun applyLogisticsEmissive(instance: ModelInstance, type: MachineType) {
        for (material in instance.materials) {
            val id = (material.id ?: "").lowercase()
            val tint = when {
                type == MachineType.FAST_CONVEYOR && (id.contains("chassis") || id.contains("steel") || id.contains("glow")) ->
                    Color(0.95f, 0.42f, 0.06f, 1f)
                type == MachineType.SPLITTER && (id.contains("glow") || id.contains("chassis")) ->
                    Color(0.08f, 0.95f, 0.48f, 1f)
                type == MachineType.MERGER && (id.contains("glow") || id.contains("chassis")) ->
                    Color(1f, 0.55f, 0.05f, 1f)
                type == MachineType.UNDERGROUND_BELT && id.contains("glow") ->
                    Color(0.25f, 0.75f, 1f, 1f)
                else -> null
            } ?: continue
            material.set(ColorAttribute.createEmissive(tint.r, tint.g, tint.b, tint.a))
        }
    }

    private fun syncLogistics(nodes: Collection<LogisticsNode>, delta: Float) {
        for (node in nodes) {
            val exit = node.type == MachineType.UNDERGROUND_BELT && isExit(node)
            var v = nodeVisuals[node]
            if (v == null || v.exit != exit) {
                if (v != null) removeScene(v.scene)
                v = createNodeVisual(node, exit)
                nodeVisuals[node] = v
            }
            v.stamp = frame
            val instance = v.scene.modelInstance
            val x = node.coord.x + 0.5f
            val z = node.coord.z + 0.5f
            val inView = visible(x, z)
            v.sceneAttached = setSceneAttached(v.scene, v.sceneAttached, inView)
            val flipped = v.exit && !v.procedural
            place(instance, x, z, node.facing, node.type, v.procedural, if (flipped) TUNNEL_EXIT_YAW else 0f)

            // fase sabuk tetap maju di luar layar; berhenti saat macet atau saat simulasi pause (multiplier 0)
            val simSpeed = CheatFlags.simSpeedMultiplier.toFloat()
            if (!node.isJammed && simSpeed > 0f) {
                val speed = if (node.type == MachineType.FAST_CONVEYOR) FAST_SPEED else BELT_SPEED
                v.scrollOffset = (v.scrollOffset + delta * speed * simSpeed) % BELT_PHASE_WRAP
            }
            if (inView) {
                // model yang diputar 180 derajat harus digeser ke arah sebaliknya
                val dir = if (flipped) -BELT_UV_DIRECTION else BELT_UV_DIRECTION
                for (layer in v.scrollTextures) {
                    // 1 kotak/detik = 1 panjang tile = `tiling` kali periode tekstur
                    val shift = UV_EPSILON + (v.scrollOffset * layer.tiling * dir) % 1f
                    if (BELT_UV_SCROLL_AXIS_V) {
                        layer.attribute.offsetU = UV_EPSILON
                        layer.attribute.offsetV = shift
                    } else {
                        layer.attribute.offsetU = shift
                        layer.attribute.offsetV = UV_EPSILON
                    }
                }
            }
            if (v.procedural) modelFactory.animate(instance, time)
            val phase = node.coord.x * 0.37f + node.coord.z * 0.61f
            applyGlow(v.glows, 1f + 0.5f * MathUtils.sin(time * 4f + phase))
        }
        if (nodeVisuals.size > nodes.size) {
            val it = nodeVisuals.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.stamp != frame) {
                    removeScene(e.value.scene)
                    it.remove()
                }
            }
        }
    }

    private fun isExit(node: LogisticsNode): Boolean {
        val manager = logisticsManager
        return if (manager != null) manager.isTunnelExit(node)
        else findLocalPartner(node, node.facing) == null && findLocalPartner(node, node.facing.opposite()) != null
    }

    private fun pairedNode(node: LogisticsNode): LogisticsNode? {
        val manager = logisticsManager
        return if (manager != null) manager.findPairedTunnelNode(node)
        else findLocalPartner(node, node.facing) ?: findLocalPartner(node, node.facing.opposite())
    }

    private fun findLocalPartner(node: LogisticsNode, search: Direction): LogisticsNode? {
        val grid = cameraController.grid ?: return null
        var coord = node.coord
        repeat(TUNNEL_RANGE) {
            coord = coord.step(search)
            val other = grid.getCell(coord)?.logistics
            if (other != null && other.type == MachineType.UNDERGROUND_BELT && other.facing == node.facing) {
                return other
            }
        }
        return null
    }

    private fun renderItems(node: LogisticsNode, x: Float, z: Float) {
        for (item in node.itemsOnBelt) {
            var progress = item.progress.coerceIn(0f, 1f)
            if (node.type == MachineType.SPLITTER) progress = min(progress, 0.5f)
            val entry = item.entryDirection
            val instance = itemInstances.getOrPut(item.material) {
                ModelInstance(modelFactory.getItemModel(item.material))
            }
            val px: Float
            val pz: Float
            val yaw: Float
            if (entry != node.facing && progress in 0.25f..0.75f) {
                // Bezier kuadratik: titik kontrol di pusat tile, tangen menyambung dengan lintasan lurus
                val t = (progress - 0.25f) * 2f
                val a = (1f - t) * (1f - t) * 0.25f
                val b = t * t * 0.25f
                px = x - entry.dx * a + node.facing.dx * b
                pz = z - entry.dz * a + node.facing.dz * b
                yaw = MathUtils.lerpAngleDeg(yawOf(entry), yawOf(node.facing), t)
            } else {
                val travel = if (progress < 0.5f) entry else node.facing
                val offset = progress - 0.5f
                px = x + travel.dx * offset
                pz = z + travel.dz * offset
                yaw = yawOf(travel)
            }
            var y = ITEM_Y
            if (node.type == MachineType.UNDERGROUND_BELT) {
                val exit = nodeVisuals[node]?.exit == true
                if (!exit && progress > 0.5f) {
                    y = MathUtils.lerp(ITEM_Y, TUNNEL_ITEM_Y, smoothstep((progress - 0.5f) * 2f))
                } else if (exit && progress < 0.5f) {
                    y = MathUtils.lerp(TUNNEL_ITEM_Y, ITEM_Y, smoothstep(progress * 2f))
                }
            }
            instance.transform.idt().translate(px, y, pz).rotate(Vector3.Y, yaw)
            plainBatch.render(instance, plainEnv)
        }
    }

    private fun renderWorkbenchItems(machines: Collection<MachineEntity>) {
        for (machine in machines) {
            if (!machine.isCrafting || machine.type !in OPEN_TABLE_TYPES) continue
            val material = machine.processingMaterial ?: continue
            val x = machine.coord.x + 0.5f
            val z = machine.coord.z + 0.5f
            if (!visible(x, z)) continue
            val instance = itemInstances.getOrPut(material) { ModelInstance(modelFactory.getItemModel(material)) }
            // tinggi meja diperkirakan dari tinggi mesin; sesuaikan faktor 0.62f bila perlu
            val y = modelFactory.getMachineHeight(machine.type) * 0.62f
            instance.transform.idt()
                .translate(x, y, z)
                .rotate(Vector3.Y, yawOf(machine.facing) + machine.animClockSec * 90f)
            plainBatch.render(instance, plainEnv)
        }
    }

    // ------------------------------------------------------------------ ghosts

    private fun ghostInstance(type: MachineType, valid: Boolean): ModelInstance =
        ghostInstances.getOrPut(Pair(type, valid)) {
            val instance = ModelInstance(modelFactory.getMachineModel(type))
            val tint = if (valid) Color(0.15f, 0.85f, 0.75f, 1f) else Color(1f, 0.25f, 0.18f, 1f)
            for (material in instance.materials) {
                material.remove(TextureAttribute.Diffuse)
                material.set(ColorAttribute.createDiffuse(tint))
                material.set(ColorAttribute.createEmissive(tint.r * 0.45f, tint.g * 0.45f, tint.b * 0.45f, 1f))
                material.set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 0.5f))
                material.set(DepthTestAttribute(GL20.GL_LEQUAL, false))
            }
            instance
        }

    private fun renderTranslucent(type: MachineType, valid: Boolean, coord: GridCoord, facing: Direction) {
        if (!visible(coord.x + 0.5f, coord.z + 0.5f)) return
        val instance = ghostInstance(type, valid)
        val opacity = 0.48f + 0.14f * MathUtils.sin(time * 5f)
        for (material in instance.materials) {
            (material.get(BlendingAttribute.Type) as? BlendingAttribute)?.opacity = opacity
        }
        modelFactory.animate(instance, time)
        place(instance, coord.x + 0.5f, coord.z + 0.5f, facing, type, true)
        plainBatch.render(instance, plainEnv)
    }

    private fun renderGhost() {
        val preview = ghost ?: return
        renderTranslucent(preview.type, preview.valid, preview.coord, preview.facing)
    }

    private fun renderDragPath() {
        val type = if (ghost?.type == MachineType.FAST_CONVEYOR) MachineType.FAST_CONVEYOR else MachineType.CONVEYOR
        for ((coord, facing) in dragGhostPath) {
            renderTranslucent(type, isFree(coord), coord, facing)
        }
    }

    private fun isFree(coord: GridCoord): Boolean = cameraController.grid?.canPlace(coord) ?: true

    // ------------------------------------------------------------------ particles (smoke / sparks / heat shimmer)

    private fun due(acc: FloatArray, i: Int, rate: Float, delta: Float): Int {
        acc[i] += rate * delta
        val n = acc[i].toInt()
        acc[i] -= n.toFloat()
        return n.coerceAtMost(3)
    }

    private fun emitParticles(v: MachineVisual, machine: MachineEntity, x: Float, z: Float, delta: Float) {
        if (fx.count() >= MAX_PARTICLES) return
        val h = modelFactory.getMachineHeight(machine.type)
        val acc = v.fxAcc
        when (machine.type) {
            MachineType.SMELTER -> {
                repeat(due(acc, 0, 5f, delta)) { fx.smoke(x, h, z, 0.30f, 0.30f, 0.32f, 0.38f) }
                repeat(due(acc, 1, 4f, delta)) { fx.shimmer(x, h, z) }
                repeat(due(acc, 2, 3f, delta)) { fx.spark(x, h * 0.7f, z, 1.0f, 0.62f, 0.15f) }
            }
            MachineType.INCINERATOR -> {
                repeat(due(acc, 0, 6f, delta)) { fx.smoke(x, h, z, 0.12f, 0.12f, 0.13f, 0.5f) }
                repeat(due(acc, 1, 6f, delta)) { fx.shimmer(x, h, z) }
                repeat(due(acc, 2, 4f, delta)) { fx.spark(x, h, z, 1.0f, 0.38f, 0.08f) }
            }
            MachineType.CRUSHER -> {
                repeat(due(acc, 0, 3f, delta)) { fx.smoke(x, h * 0.35f, z, 0.55f, 0.48f, 0.38f, 0.28f) }
                repeat(due(acc, 2, 4f, delta)) { fx.spark(x, h * 0.5f, z, 1.0f, 0.8f, 0.4f) }
            }
            MachineType.POWER_GENERATOR ->
                repeat(due(acc, 0, 3f, delta)) { fx.smoke(x, h, z, 0.5f, 0.5f, 0.52f, 0.22f) }
            MachineType.MOLDING_MACHINE ->
                repeat(due(acc, 1, 3f, delta)) { fx.shimmer(x, h * 0.9f, z) }
            MachineType.CHEMICAL_MIXER ->
                repeat(due(acc, 0, 2f, delta)) { fx.smoke(x, h, z, 0.78f, 0.9f, 0.82f, 0.2f) }
            MachineType.ASSEMBLER ->
                repeat(due(acc, 2, 2f, delta)) { fx.spark(x, h * 0.6f, z, 0.7f, 0.85f, 1.0f) }
            else -> {}
        }
    }

    private inner class Fx {
        private inner class Particle(val decal: Decal) {
            var x = 0f; var y = 0f; var z = 0f
            var vx = 0f; var vy = 0f; var vz = 0f
            var age = 0f; var life = 1f
            var s0 = 0.1f; var s1 = 0.1f
            var r = 1f; var g = 1f; var b = 1f; var a = 1f
            var additive = false
            var gravity = 0f; var drag = 0f
        }

        private var texture: Texture? = null
        private var region: TextureRegion? = null
        private var batch: DecalBatch? = null
        private val live = ArrayList<Particle>(MAX_PARTICLES)
        private val pool = ArrayList<Particle>(MAX_PARTICLES)

        fun count(): Int = live.size

        fun init() {
            val size = 64
            val pm = Pixmap(size, size, Pixmap.Format.RGBA8888)
            for (py in 0 until size) for (px in 0 until size) {
                val dx = (px - 31.5f) / 32f
                val dy = (py - 31.5f) / 32f
                val d = sqrt(dx * dx + dy * dy)
                var a = (1f - d).coerceIn(0f, 1f)
                a = a * a * (3f - 2f * a)
                pm.setColor(1f, 1f, 1f, a)
                pm.drawPixel(px, py)
            }
            val tex = Texture(pm)
            pm.dispose()
            tex.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
            texture = tex
            region = TextureRegion(tex)
            batch = DecalBatch(CameraGroupStrategy(cameraController.camera))
        }

        private fun obtain(): Particle {
            if (pool.isNotEmpty()) return pool.removeAt(pool.size - 1)
            val d = Decal.newDecal(1f, 1f, region, GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            return Particle(d)
        }

        private fun spawn(
            x: Float, y: Float, z: Float, vx: Float, vy: Float, vz: Float,
            life: Float, s0: Float, s1: Float,
            r: Float, g: Float, b: Float, a: Float,
            additive: Boolean, gravity: Float, drag: Float
        ) {
            if (live.size >= MAX_PARTICLES || region == null) return
            val p = obtain()
            p.x = x; p.y = y; p.z = z
            p.vx = vx; p.vy = vy; p.vz = vz
            p.age = 0f; p.life = life
            p.s0 = s0; p.s1 = s1
            p.r = r; p.g = g; p.b = b; p.a = a
            p.additive = additive; p.gravity = gravity; p.drag = drag
            live.add(p)
        }

        fun smoke(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
            spawn(
                x + MathUtils.random(-0.12f, 0.12f), y + 0.05f, z + MathUtils.random(-0.12f, 0.12f),
                MathUtils.random(-0.05f, 0.05f) + 0.04f, MathUtils.random(0.22f, 0.36f), MathUtils.random(-0.05f, 0.05f),
                MathUtils.random(1.8f, 2.8f), 0.12f, MathUtils.random(0.45f, 0.7f),
                r, g, b, a, false, -0.02f, 0.25f
            )
        }

        fun shimmer(x: Float, y: Float, z: Float) {
            spawn(
                x + MathUtils.random(-0.15f, 0.15f), y + 0.08f, z + MathUtils.random(-0.15f, 0.15f),
                MathUtils.random(-0.03f, 0.03f), MathUtils.random(0.35f, 0.5f), MathUtils.random(-0.03f, 0.03f),
                MathUtils.random(1.0f, 1.5f), 0.22f, 0.5f,
                1f, 0.95f, 0.9f, 0.07f, false, 0f, 0.3f
            )
        }

        fun spark(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float) {
            val ang = MathUtils.random(0f, MathUtils.PI2)
            val sp = MathUtils.random(0.5f, 1.3f)
            spawn(
                x + MathUtils.random(-0.2f, 0.2f), y, z + MathUtils.random(-0.2f, 0.2f),
                MathUtils.cos(ang) * sp, MathUtils.random(0.6f, 1.4f), MathUtils.sin(ang) * sp,
                MathUtils.random(0.35f, 0.7f), 0.035f, 0.012f,
                r, g, b, 1f, true, 3.2f, 0.4f
            )
        }

        fun update(delta: Float) {
            var i = live.size - 1
            while (i >= 0) {
                val p = live[i]
                p.age += delta
                if (p.age >= p.life) {
                    live[i] = live[live.size - 1]
                    live.removeAt(live.size - 1)
                    pool.add(p)
                } else {
                    p.vy -= p.gravity * delta
                    val damp = (1f - p.drag * delta).coerceAtLeast(0f)
                    p.vx *= damp; p.vz *= damp
                    if (p.vy > 0f) p.vy *= damp
                    p.x += p.vx * delta
                    p.y += p.vy * delta
                    p.z += p.vz * delta
                    if (p.y < 0.02f) p.y = 0.02f
                }
                i--
            }
        }

        fun render() {
            val db = batch ?: return
            if (live.isEmpty()) return
            val cam: Camera = cameraController.camera
            for (p in live) {
                val t = p.age / p.life
                val size = MathUtils.lerp(p.s0, p.s1, t)
                val fade = min(1f, t * 7f) * (1f - t)
                val d = p.decal
                d.setPosition(p.x, p.y, p.z)
                d.setDimensions(size, size)
                d.setColor(p.r, p.g, p.b, p.a * fade)
                d.lookAt(cam.position, cam.up)
                if (p.additive) d.setBlending(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
                else d.setBlending(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
                db.add(d)
            }
            db.flush()
            Gdx.gl.glDepthMask(true)
            Gdx.gl.glDisable(GL20.GL_BLEND)
        }

        fun dispose() {
            batch?.dispose()
            texture?.dispose()
            live.clear()
            pool.clear()
        }
    }

    // ------------------------------------------------------------------ 2D overlays on the floor

    private fun beginFloorLayer(height: Float) {
        shapeRenderer.identity()
        shapeRenderer.rotate(1f, 0f, 0f, 90f)
        shapeRenderer.translate(0f, 0f, -height)
        shapeRenderer.begin(ShapeRenderer.ShapeType.Filled)
    }

    private fun frame(x: Float, z: Float, size: Float, thickness: Float) {
        shapeRenderer.rect(x, z, size, thickness)
        shapeRenderer.rect(x, z + size - thickness, size, thickness)
        shapeRenderer.rect(x, z + thickness, thickness, size - 2f * thickness)
        shapeRenderer.rect(x + size - thickness, z + thickness, thickness, size - 2f * thickness)
    }

    private fun arrow(coord: GridCoord, facing: Direction) {
        val cx = coord.x + 0.5f
        val cz = coord.z + 0.5f
        val fx = facing.dx.toFloat()
        val fz = facing.dz.toFloat()
        shapeRenderer.triangle(
            cx + fx * 0.3f, cz + fz * 0.3f,
            cx - fx * 0.1f - fz * 0.2f, cz - fz * 0.1f + fx * 0.2f,
            cx - fx * 0.1f + fz * 0.2f, cz - fz * 0.1f - fx * 0.2f
        )
    }

    private fun tileColor(valid: Boolean) {
        if (valid) shapeRenderer.setColor(0.1f, 0.8f, 0.45f, 0.35f)
        else shapeRenderer.setColor(0.95f, 0.2f, 0.15f, 0.4f)
    }

    private fun renderBeltChevrons(logisticsNodes: Collection<LogisticsNode>) {
        if (logisticsNodes.isEmpty()) return
        beginFloorLayer(0.24f)
        for (node in logisticsNodes) {
            val x = node.coord.x + 0.5f
            val z = node.coord.z + 0.5f
            if (!visible(x, z)) continue
            val fx = node.facing.dx.toFloat()
            val fz = node.facing.dz.toFloat()
            val phase = nodeVisuals[node]?.scrollOffset ?: 0f

            when (node.type) {
                MachineType.CONVEYOR, MachineType.FAST_CONVEYOR -> {
                    if (node.type == MachineType.FAST_CONVEYOR) shapeRenderer.setColor(1f, 0.65f, 0.1f, 0.92f)
                    else shapeRenderer.setColor(0.35f, 0.92f, 1f, 0.85f)
                    for (k in 0..1) {
                        val t = ((phase + k * 0.5f) % 1f) - 0.5f
                        val cx = x + fx * t * 0.72f
                        val cz = z + fz * t * 0.72f
                        shapeRenderer.triangle(
                            cx + fx * 0.14f, cz + fz * 0.14f,
                            cx - fx * 0.08f - fz * 0.15f, cz - fz * 0.08f + fx * 0.15f,
                            cx - fx * 0.08f + fz * 0.15f, cz - fz * 0.08f - fx * 0.15f
                        )
                    }
                }
                MachineType.SPLITTER -> {
                    shapeRenderer.setColor(0.12f, 1f, 0.52f, 0.95f)
                    arrow(node.coord, node.facing)
                    arrow(node.coord, node.facing.nextClockwise())
                    arrow(node.coord, node.facing.opposite().nextClockwise())
                }
                MachineType.MERGER -> {
                    shapeRenderer.setColor(1f, 0.52f, 0.08f, 0.95f)
                    arrow(node.coord, node.facing)
                    shapeRenderer.rect(x - 0.18f, z - 0.18f, 0.36f, 0.36f)
                }
                MachineType.UNDERGROUND_BELT -> {
                    shapeRenderer.setColor(0.2f, 0.8f, 1f, 0.95f)
                    arrow(node.coord, node.facing)
                }
                else -> {}
            }
        }
        shapeRenderer.end()
    }

    private fun renderOverlays(logisticsNodes: Collection<LogisticsNode>) {
        val preview = ghost
        val cursor = selectedTile
        if (logisticsNodes.isEmpty() && powerCoverageTiles.isEmpty() && preview == null && cursor == null && dragGhostPath.isEmpty()) return

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shapeRenderer.projectionMatrix = cameraController.camera.combined

        renderBeltChevrons(logisticsNodes)

        if (powerCoverageTiles.isNotEmpty()) {
            beginFloorLayer(0.025f)
            for (tile in powerCoverageTiles) {
                shapeRenderer.setColor(0.1f, 0.65f, 0.95f, 0.18f)
                shapeRenderer.rect(tile.x.toFloat(), tile.z.toFloat(), 1f, 1f)
                shapeRenderer.setColor(0.05f, 0.5f, 0.85f, 0.55f)
                frame(tile.x.toFloat(), tile.z.toFloat(), 1f, 0.025f)
            }
            shapeRenderer.end()
        }

        if (preview != null || dragGhostPath.isNotEmpty()) {
            beginFloorLayer(0.04f)
            if (preview != null) {
                tileColor(preview.valid)
                shapeRenderer.rect(preview.coord.x.toFloat(), preview.coord.z.toFloat(), 1f, 1f)
            }
            for ((coord, _) in dragGhostPath) {
                tileColor(isFree(coord))
                shapeRenderer.rect(coord.x.toFloat(), coord.z.toFloat(), 1f, 1f)
            }
            shapeRenderer.end()

            beginFloorLayer(0.18f)
            shapeRenderer.setColor(1f, 1f, 1f, 0.9f)
            if (preview != null) arrow(preview.coord, preview.facing)
            for ((coord, facing) in dragGhostPath) arrow(coord, facing)
            shapeRenderer.end()
        }

        if (cursor != null) {
            beginFloorLayer(0.06f)
            val pulse = 0.7f + 0.3f * MathUtils.sin(time * 6f)
            shapeRenderer.setColor(1f, 0.55f, 0.05f, pulse)
            frame(cursor.x - 0.03f, cursor.z - 0.03f, 1.06f, 0.08f)
            shapeRenderer.end()
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
    }

    // ------------------------------------------------------------------ underground links

    private fun renderTunnelLinks(logisticsNodes: Collection<LogisticsNode>) {
        val selected = selectedTile
        val hovered = ghost?.coord
        if (selected == null && hovered == null) return
        for (node in logisticsNodes) {
            if (node.type != MachineType.UNDERGROUND_BELT) continue
            if (node.coord != selected && node.coord != hovered) continue
            val other = pairedNode(node) ?: continue
            drawTunnelArc(node.coord, other.coord)
        }
    }

    private fun drawTunnelArc(from: GridCoord, to: GridCoord) {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glLineWidth(3f)
        shapeRenderer.projectionMatrix = cameraController.camera.combined
        shapeRenderer.identity()
        shapeRenderer.begin(ShapeRenderer.ShapeType.Line)
        shapeRenderer.setColor(0.2f, 0.85f, 1f, 1f)
        val segments = 20
        var px = from.x + 0.5f
        var py = 0.3f
        var pz = from.z + 0.5f
        for (i in 1..segments) {
            val t = i / segments.toFloat()
            val nx = MathUtils.lerp(from.x + 0.5f, to.x + 0.5f, t)
            val ny = 0.3f + MathUtils.sin(MathUtils.PI * t) * 0.9f
            val nz = MathUtils.lerp(from.z + 0.5f, to.z + 0.5f, t)
            shapeRenderer.line(px, py, pz, nx, ny, nz)
            px = nx
            py = ny
            pz = nz
        }
        shapeRenderer.end()
        Gdx.gl.glLineWidth(1f)
    }

    // ------------------------------------------------------------------ cleanup

    override fun dispose() {
        for (v in machineVisuals.values) disposeMachineVisual(v)
        machineVisuals.clear()
        for (v in nodeVisuals.values) removeScene(v.scene)
        nodeVisuals.clear()
        floorScene?.let { removeScene(it) }
        floorScene = null
        floorOwnModel?.dispose()
        floorOwnModel = null

        ghostInstances.clear()
        itemInstances.clear()

        fx.dispose()
        sceneManager.dispose()
        sun.dispose()
        diffuseCubemap?.dispose()
        specularCubemap?.dispose()
        brdfLut?.dispose()
        plainBatch.dispose()
        shapeRenderer.dispose()
        realistic.dispose()
        modelFactory.dispose()
    }
}
