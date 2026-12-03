package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.BoxShapeBuilder
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.ConeShapeBuilder
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.CylinderShapeBuilder
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.SphereShapeBuilder
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.TimeUtils
import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import java.util.Random
import kotlin.math.sqrt

enum class StatusHalo {
    BALANCED_GREEN,
    STARVED_YELLOW,
    BOTTLENECK_RED,
    NO_POWER_GRAY;

    companion object {
        fun from(status: BottleneckStatus): StatusHalo = when (status) {
            BottleneckStatus.BALANCED_GREEN -> BALANCED_GREEN
            BottleneckStatus.STARVED_YELLOW -> STARVED_YELLOW
            BottleneckStatus.BOTTLENECK_RED -> BOTTLENECK_RED
            BottleneckStatus.NO_POWER_GRAY -> NO_POWER_GRAY
        }
    }
}

class ProceduralModelFactory : Disposable {

    companion object {
        private const val TEXTURE_SIZE = 256
        private const val FLOOR_CHUNK = 16
        private const val PREVIEW_FOV = 30f
        private const val PREVIEW_ELEVATION = 32f
        private val ATTRS: Long = (VertexAttributes.Usage.Position or
            VertexAttributes.Usage.Normal or
            VertexAttributes.Usage.TextureCoordinates).toLong()
    }

    private enum class Motion { SPIN, SWING, SLIDE, SCROLL, PULSE }

    private class Anim(
        val node: String,
        val motion: Motion,
        val axis: Vector3,
        val rate: Float,
        val amount: Float,
        val phase: Float
    )

    private val textures = ArrayList<Texture>()
    private val models = ArrayList<Model>()
    private val modelBuilder = ModelBuilder()
    private val tmp = Matrix4()
    private val machineCache = HashMap<MachineType, Model>()
    private val itemCache = HashMap<MaterialId, Model>()
    private val haloCache = HashMap<StatusHalo, Model>()
    private val floorCache = HashMap<Pair<Int, Int>, Model>()
    private val animations = HashMap<Model, List<Anim>>()
    private val pendingAnims = ArrayList<Anim>()
    private var partCounter = 0
    private var undergroundExit: Model? = null

    private val alloyTexture = createAlloyTexture()
    private val concreteTexture = createConcreteTexture()
    private val hazardTexture = createHazardTexture()
    private val glassTexture = createGlassTexture()
    private val copperTexture = createCopperTexture()
    private val solarTexture = createSolarTexture()

    private val alloy = textured("alloy", alloyTexture, 0.88f, 0.86f, 0.82f, 48f, 0.65f)
    private val graphite = textured("graphite", alloyTexture, 0.34f, 0.32f, 0.31f, 28f, 0.35f)
    private val cream = textured("cream", alloyTexture, 1f, 0.94f, 0.8f, 22f, 0.25f)
    private val orange = textured("orange", alloyTexture, 1f, 0.57f, 0.2f, 30f, 0.35f)
    private val teal = textured("teal", alloyTexture, 0.22f, 0.7f, 0.68f, 30f, 0.35f)
    private val green = textured("green", alloyTexture, 0.36f, 0.72f, 0.4f, 30f, 0.35f)
    private val blue = textured("blue", alloyTexture, 0.3f, 0.52f, 0.86f, 30f, 0.35f)
    private val purple = textured("purple", alloyTexture, 0.66f, 0.45f, 0.9f, 30f, 0.35f)
    private val red = textured("red", alloyTexture, 0.86f, 0.3f, 0.22f, 30f, 0.35f)
    private val gold = textured("gold", alloyTexture, 1f, 0.8f, 0.3f, 70f, 0.9f)
    private val copper = textured("copper", copperTexture, 1f, 1f, 1f, 60f, 0.85f)
    private val hazard = textured("hazard", hazardTexture, 1f, 1f, 1f, 16f, 0.15f)
    private val solar = textured("solar", solarTexture, 1f, 1f, 1f, 90f, 0.9f)
    private val rubber = flat("rubber", 0.1f, 0.095f, 0.09f, 4f, 0.05f)
    private val ceramic = flat("ceramic", 0.94f, 0.93f, 0.88f, 80f, 0.8f)
    private val glass = textured("glass", glassTexture, 0.75f, 0.95f, 1f, 96f, 1f).apply {
        set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 0.34f))
    }
    private val glowCyan = glow("glowCyan", 0.2f, 0.85f, 1f)
    private val glowGold = glow("glowGold", 1f, 0.8f, 0.15f)
    private val glowFire = glow("glowFire", 1f, 0.45f, 0.06f)
    private val glowGreen = glow("glowGreen", 0.35f, 1f, 0.45f)
    private val glowPurple = glow("glowPurple", 0.75f, 0.4f, 1f)

    private val previewBuffers = HashMap<Int, FrameBuffer>()
    private val previewInstances = HashMap<MachineType, ModelInstance>()
    private var previewBatch: ModelBatch? = null
    private var previewPlinth: ModelInstance? = null
    private val previewCamera = PerspectiveCamera(PREVIEW_FOV, 1f, 1f)
    private val previewStart = TimeUtils.millis()
    private val previewEnvironment = Environment().apply {
        set(ColorAttribute(ColorAttribute.AmbientLight, 0.55f, 0.52f, 0.5f, 1f))
        add(DirectionalLight().set(0.85f, 0.78f, 0.66f, -0.5f, -0.8f, -0.4f))
        add(DirectionalLight().set(0.3f, 0.38f, 0.52f, 0.7f, -0.3f, 0.55f))
    }

    fun getMachineModel(type: MachineType): Model = machineCache.getOrPut(type) {
        when (type) {
            MachineType.STORAGE_IN -> buildStorageIn()
            MachineType.CONVEYOR -> buildConveyor()
            MachineType.FAST_CONVEYOR -> buildFastConveyor()
            MachineType.SPLITTER -> buildJunction(false)
            MachineType.MERGER -> buildJunction(true)
            MachineType.UNDERGROUND_BELT -> buildUnderground(false)
            MachineType.STORAGE_OUT -> buildStorageOut()
            MachineType.CRUSHER -> buildCrusher()
            MachineType.SMELTER -> buildSmelter()
            MachineType.MOLDING_MACHINE -> buildMolding()
            MachineType.CHEMICAL_MIXER -> buildMixer()
            MachineType.ASSEMBLER -> buildAssembler()
            MachineType.PACKAGING_MACHINE -> buildPackaging()
            MachineType.QC_STATION -> buildQcStation()
            MachineType.INCINERATOR -> buildIncinerator()
            MachineType.POWER_GENERATOR -> buildGenerator()
            MachineType.SOLAR_ARRAY -> buildSolarArray()
            MachineType.POWER_POLE -> buildPowerPole()
            MachineType.SUBSTATION -> buildSubstation()
            MachineType.BUFFER_BATTERY -> buildBattery()
        }
    }

    /** Mirror of the underground entrance: the hood sits on the input side. */
    internal fun getUndergroundExitModel(): Model =
        undergroundExit ?: buildUnderground(true).also { undergroundExit = it }

    fun getMachineHeight(type: MachineType): Float = when (type) {
        MachineType.CONVEYOR -> 0.22f
        MachineType.FAST_CONVEYOR -> 0.25f
        MachineType.SPLITTER, MachineType.MERGER -> 0.6f
        MachineType.UNDERGROUND_BELT -> 0.48f
        MachineType.STORAGE_IN, MachineType.STORAGE_OUT -> 0.98f
        MachineType.CRUSHER -> 0.76f
        MachineType.SMELTER -> 1.12f
        MachineType.MOLDING_MACHINE -> 1.14f
        MachineType.CHEMICAL_MIXER -> 0.92f
        MachineType.ASSEMBLER -> 0.99f
        MachineType.PACKAGING_MACHINE -> 0.92f
        MachineType.QC_STATION -> 1.06f
        MachineType.INCINERATOR -> 1.52f
        MachineType.POWER_GENERATOR -> 0.98f
        MachineType.SOLAR_ARRAY -> 0.82f
        MachineType.POWER_POLE -> 1.56f
        MachineType.SUBSTATION -> 0.96f
        MachineType.BUFFER_BATTERY -> 0.9f
    }

    fun getItemModel(material: MaterialId): Model = itemCache.getOrPut(material) { buildItem(material) }

    fun getHaloModel(status: StatusHalo): Model = haloCache.getOrPut(status) { buildHalo(status) }

    internal fun getFloorModel(width: Int, depth: Int): Model =
        floorCache.getOrPut(Pair(width, depth)) { buildFloor(width, depth) }

    /** Poses the moving parts. Call right before rendering a shared instance. */
    internal fun animate(instance: ModelInstance, time: Float) {
        val list = animations[instance.model] ?: return
        for (anim in list) {
            val node = instance.getNode(anim.node) ?: continue
            val base = instance.model.getNode(anim.node) ?: continue
            when (anim.motion) {
                Motion.SPIN -> node.rotation.set(anim.axis, (time * anim.rate + anim.phase) % 360f)
                Motion.SWING -> node.rotation.set(anim.axis, MathUtils.sin(time * anim.rate + anim.phase) * anim.amount)
                Motion.SLIDE -> node.translation.set(base.translation)
                    .mulAdd(anim.axis, MathUtils.sin(time * anim.rate + anim.phase) * anim.amount)
                Motion.SCROLL -> node.translation.set(base.translation)
                    .mulAdd(anim.axis, (time * anim.rate) % anim.amount - anim.amount * 0.5f)
                Motion.PULSE -> {
                    val s = 1f + MathUtils.sin(time * anim.rate + anim.phase) * anim.amount
                    node.scale.set(s, s, s)
                }
            }
        }
        instance.calculateTransforms()
    }

    /**
     * Renders a studio shot of [type] off screen. Call outside any SpriteBatch/Stage drawing.
     * The returned region shares one buffer per size, so the next call with that size overwrites it.
     */
    fun renderPreviewToTexture(type: MachineType, azimuthDeg: Float, sizePx: Int = 256): TextureRegion {
        val size = sizePx.coerceIn(32, 1024)
        val buffer = previewBuffers.getOrPut(size) {
            FrameBuffer(Pixmap.Format.RGBA8888, size, size, true).also {
                it.colorBufferTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
            }
        }
        val batch = previewBatch ?: ModelBatch().also { previewBatch = it }
        val plinth = previewPlinth ?: ModelInstance(buildPlinth()).also { previewPlinth = it }
        val instance = previewInstances.getOrPut(type) { ModelInstance(getMachineModel(type)) }
        animate(instance, TimeUtils.timeSinceMillis(previewStart) / 1000f)

        val half = getMachineHeight(type) * 0.5f
        val distance = sqrt(0.5f + half * half) / MathUtils.sinDeg(PREVIEW_FOV * 0.5f)
        val horizontal = distance * MathUtils.cosDeg(PREVIEW_ELEVATION)
        previewCamera.viewportWidth = size.toFloat()
        previewCamera.viewportHeight = size.toFloat()
        previewCamera.position.set(
            horizontal * MathUtils.sinDeg(azimuthDeg),
            half + distance * MathUtils.sinDeg(PREVIEW_ELEVATION),
            horizontal * MathUtils.cosDeg(azimuthDeg)
        )
        previewCamera.up.set(0f, 1f, 0f)
        previewCamera.lookAt(0f, half, 0f)
        previewCamera.near = 0.5f
        previewCamera.far = 30f
        previewCamera.update()

        buffer.begin()
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glClearColor(0f, 0f, 0f, 0f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        batch.begin(previewCamera)
        batch.render(plinth, previewEnvironment)
        batch.render(instance, previewEnvironment)
        batch.end()
        buffer.end()

        return TextureRegion(buffer.colorBufferTexture).apply { flip(false, true) }
    }

    override fun dispose() {
        previewBatch?.dispose()
        previewBatch = null
        for (buffer in previewBuffers.values) buffer.dispose()
        previewBuffers.clear()
        previewInstances.clear()
        previewPlinth = null
        for (model in models) model.dispose()
        models.clear()
        machineCache.clear()
        itemCache.clear()
        haloCache.clear()
        floorCache.clear()
        animations.clear()
        undergroundExit = null
        for (texture in textures) texture.dispose()
        textures.clear()
    }

    // ---------------------------------------------------------------- textures

    private fun paintTexture(paint: (Pixmap, Random) -> Unit): Texture {
        val pixmap = Pixmap(TEXTURE_SIZE, TEXTURE_SIZE, Pixmap.Format.RGBA8888)
        paint(pixmap, Random(7919L + textures.size))
        val texture = Texture(pixmap, Pixmap.Format.RGBA8888, true)
        texture.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        texture.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat)
        pixmap.dispose()
        textures.add(texture)
        return texture
    }

    private fun Pixmap.shade(x: Int, y: Int, r: Float, g: Float, b: Float) {
        setColor(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
        drawPixel(x, y)
    }

    private fun createAlloyTexture(): Texture = paintTexture { pm, rnd ->
        for (y in 0 until TEXTURE_SIZE) {
            val row = 0.84f + rnd.nextFloat() * 0.12f
            var streak = 0f
            for (x in 0 until TEXTURE_SIZE) {
                if (x % 23 == 0) streak = rnd.nextFloat() * 0.06f - 0.03f
                val v = row + streak + rnd.nextFloat() * 0.03f
                pm.shade(x, y, v, v, v)
            }
        }
        pm.setColor(0.55f, 0.54f, 0.52f, 1f)
        pm.drawRectangle(0, 0, TEXTURE_SIZE, TEXTURE_SIZE)
        pm.drawRectangle(1, 1, TEXTURE_SIZE - 2, TEXTURE_SIZE - 2)
        for (x in intArrayOf(14, TEXTURE_SIZE - 15)) {
            for (y in intArrayOf(14, TEXTURE_SIZE - 15)) {
                pm.setColor(0.5f, 0.49f, 0.47f, 1f)
                pm.fillCircle(x, y, 6)
                pm.setColor(1f, 1f, 0.97f, 1f)
                pm.fillCircle(x - 1, y - 1, 3)
            }
        }
    }

    private fun createConcreteTexture(): Texture = paintTexture { pm, rnd ->
        for (y in 0 until TEXTURE_SIZE) {
            for (x in 0 until TEXTURE_SIZE) {
                val blotch = MathUtils.sin(x * 0.045f) * MathUtils.sin(y * 0.062f) * 0.025f
                val v = blotch + rnd.nextFloat() * 0.07f
                pm.shade(x, y, 0.74f + v, 0.7f + v, 0.63f + v)
            }
        }
        repeat(520) {
            val v = 0.5f + rnd.nextFloat() * 0.2f
            pm.setColor(v, v * 0.95f, v * 0.86f, 1f)
            pm.fillCircle(rnd.nextInt(TEXTURE_SIZE), rnd.nextInt(TEXTURE_SIZE), 1)
        }
        pm.setColor(0.47f, 0.43f, 0.37f, 1f)
        for (inset in 0 until 3) {
            pm.drawRectangle(inset, inset, TEXTURE_SIZE - inset * 2, TEXTURE_SIZE - inset * 2)
        }
        pm.setColor(0.88f, 0.84f, 0.76f, 1f)
        pm.drawRectangle(3, 3, TEXTURE_SIZE - 6, TEXTURE_SIZE - 6)
    }

    private fun createHazardTexture(): Texture = paintTexture { pm, rnd ->
        for (y in 0 until TEXTURE_SIZE) {
            for (x in 0 until TEXTURE_SIZE) {
                val wear = rnd.nextFloat() * 0.05f
                if (((x + y) / 32) % 2 == 0) {
                    pm.shade(x, y, 0.98f - wear, 0.74f - wear, 0.08f)
                } else {
                    pm.shade(x, y, 0.1f + wear, 0.09f + wear, 0.08f + wear)
                }
            }
        }
    }

    private fun createGlassTexture(): Texture = paintTexture { pm, _ ->
        for (y in 0 until TEXTURE_SIZE) {
            for (x in 0 until TEXTURE_SIZE) {
                val shine = if ((x + y / 3) % 96 < 14) 0.22f else 0f
                val v = 0.72f + shine + y * 0.0003f
                pm.shade(x, y, v - 0.08f, v, v + 0.04f)
            }
        }
    }

    private fun createCopperTexture(): Texture = paintTexture { pm, rnd ->
        for (y in 0 until TEXTURE_SIZE) {
            val winding = if (y % 16 < 3) -0.22f else if (y % 16 < 7) 0.08f else 0f
            for (x in 0 until TEXTURE_SIZE) {
                val v = winding + rnd.nextFloat() * 0.05f
                pm.shade(x, y, 0.86f + v, 0.51f + v * 0.8f, 0.3f + v * 0.5f)
            }
        }
    }

    private fun createSolarTexture(): Texture = paintTexture { pm, rnd ->
        for (y in 0 until TEXTURE_SIZE) {
            for (x in 0 until TEXTURE_SIZE) {
                val seam = x % 64 < 3 || y % 64 < 3
                val bus = x % 64 == 22 || x % 64 == 43
                val v = rnd.nextFloat() * 0.04f + ((x + y) % 128) * 0.0006f
                when {
                    seam -> pm.shade(x, y, 0.8f, 0.82f, 0.85f)
                    bus -> pm.shade(x, y, 0.45f, 0.55f, 0.72f)
                    else -> pm.shade(x, y, 0.07f + v, 0.18f + v, 0.48f + v * 2f)
                }
            }
        }
    }

    // ---------------------------------------------------------------- materials

    private fun flat(id: String, r: Float, g: Float, b: Float, shininess: Float, specular: Float): Material {
        val m = Material(id)
        m.set(ColorAttribute.createDiffuse(r, g, b, 1f))
        m.set(ColorAttribute.createSpecular(specular, specular, specular, 1f))
        m.set(FloatAttribute.createShininess(shininess))
        return m
    }

    private fun textured(
        id: String,
        texture: Texture,
        r: Float,
        g: Float,
        b: Float,
        shininess: Float,
        specular: Float
    ): Material = flat(id, r, g, b, shininess, specular).apply { set(TextureAttribute.createDiffuse(texture)) }

    private fun glow(id: String, r: Float, g: Float, b: Float): Material =
        flat(id, r * 0.5f, g * 0.5f, b * 0.5f, 8f, 0f).apply {
            set(ColorAttribute.createEmissive(r * 0.75f, g * 0.75f, b * 0.75f, 1f))
        }

    // ---------------------------------------------------------------- geometry helpers

    private fun assemble(content: () -> Unit): Model {
        pendingAnims.clear()
        modelBuilder.begin()
        modelBuilder.node().id = "body"
        content()
        val model = modelBuilder.end()
        models.add(model)
        if (pendingAnims.isNotEmpty()) animations[model] = ArrayList(pendingAnims)
        return model
    }

    private fun part(material: Material, build: MeshPartBuilder.() -> Unit) {
        modelBuilder.part("part${partCounter++}", GL20.GL_TRIANGLES, ATTRS, material).build()
    }

    /** Starts an animated node at the pivot; following parts are modelled relative to it. */
    private fun moving(
        id: String,
        motion: Motion,
        x: Float,
        y: Float,
        z: Float,
        axis: Vector3,
        rate: Float,
        amount: Float = 0f,
        phase: Float = 0f
    ) {
        val node = modelBuilder.node()
        node.id = id
        node.translation.set(x, y, z)
        pendingAnims.add(Anim(id, motion, axis, rate, amount, phase))
    }

    private fun MeshPartBuilder.block(cx: Float, y0: Float, cz: Float, w: Float, h: Float, d: Float) {
        BoxShapeBuilder.build(this, cx, y0 + h * 0.5f, cz, w, h, d)
    }

    private fun MeshPartBuilder.placed(transform: Matrix4, draw: MeshPartBuilder.() -> Unit) {
        setVertexTransform(transform)
        draw()
        setVertexTransform(null)
    }

    private fun MeshPartBuilder.tilted(
        cx: Float, cy: Float, cz: Float,
        w: Float, h: Float, d: Float,
        axis: Vector3, degrees: Float
    ) {
        placed(tmp.setToTranslation(cx, cy, cz).rotate(axis, degrees)) { BoxShapeBuilder.build(this, w, h, d) }
    }

    private fun MeshPartBuilder.tube(cx: Float, y0: Float, cz: Float, diameter: Float, height: Float, sides: Int = 20) {
        placed(tmp.setToTranslation(cx, y0 + height * 0.5f, cz)) {
            CylinderShapeBuilder.build(this, diameter, height, diameter, sides)
        }
    }

    private fun MeshPartBuilder.tubeX(cx: Float, cy: Float, cz: Float, diameter: Float, length: Float, sides: Int = 20) {
        placed(tmp.setToTranslation(cx, cy, cz).rotate(Vector3.Z, 90f)) {
            CylinderShapeBuilder.build(this, diameter, length, diameter, sides)
        }
    }

    private fun MeshPartBuilder.tubeZ(cx: Float, cy: Float, cz: Float, diameter: Float, length: Float, sides: Int = 20) {
        placed(tmp.setToTranslation(cx, cy, cz).rotate(Vector3.X, 90f)) {
            CylinderShapeBuilder.build(this, diameter, length, diameter, sides)
        }
    }

    private fun MeshPartBuilder.ball(cx: Float, cy: Float, cz: Float, diameter: Float, u: Int = 14, v: Int = 10) {
        placed(tmp.setToTranslation(cx, cy, cz)) {
            SphereShapeBuilder.build(this, diameter, diameter, diameter, u, v)
        }
    }

    private fun MeshPartBuilder.spike(cx: Float, y0: Float, cz: Float, diameter: Float, height: Float) {
        placed(tmp.setToTranslation(cx, y0 + height * 0.5f, cz)) {
            ConeShapeBuilder.build(this, diameter, height, diameter, 14)
        }
    }

    /** Flat arrow head pointing towards +x. */
    private fun MeshPartBuilder.chevron(cx: Float, y: Float, cz: Float, size: Float) {
        tilted(cx, y, cz + size * 0.34f, size, 0.012f, size * 0.22f, Vector3.Y, 45f)
        tilted(cx, y, cz - size * 0.34f, size, 0.012f, size * 0.22f, Vector3.Y, -45f)
    }

    private fun corners(spread: Float, action: (Float, Float) -> Unit) {
        action(-spread, -spread)
        action(-spread, spread)
        action(spread, -spread)
        action(spread, spread)
    }

    /** Shared machine foundation with a cyan input pad (-x) and a gold output pad (+x). */
    private fun foundation() {
        part(graphite) { block(0f, 0f, 0f, 0.94f, 0.08f, 0.94f) }
        part(hazard) {
            block(0f, 0.08f, 0.45f, 0.82f, 0.025f, 0.04f)
            block(0f, 0.08f, -0.45f, 0.82f, 0.025f, 0.04f)
        }
        part(glowCyan) { block(-0.45f, 0.08f, 0f, 0.05f, 0.03f, 0.3f) }
        part(glowGold) { block(0.45f, 0.08f, 0f, 0.05f, 0.03f, 0.3f) }
    }

    // ---------------------------------------------------------------- logistics models

    private fun buildConveyor(): Model = assemble {
        part(alloy) {
            block(0f, 0.03f, 0f, 1f, 0.07f, 0.8f)
            block(0f, 0.08f, 0.39f, 1f, 0.13f, 0.08f)
            block(0f, 0.08f, -0.39f, 1f, 0.13f, 0.08f)
            tubeZ(-0.42f, 0.09f, 0f, 0.12f, 0.88f, 12)
            tubeZ(0.42f, 0.09f, 0f, 0.12f, 0.88f, 12)
        }
        part(graphite) { corners(0.34f) { x, z -> block(x, 0f, z, 0.1f, 0.04f, 0.12f) } }
        part(rubber) { block(0f, 0.1f, 0f, 1f, 0.05f, 0.68f) }
        moving("belt", Motion.SCROLL, 0f, 0f, 0f, Vector3.X, 1.5f, 1f / 3f)
        part(glowGold) {
            for (i in -1..1) chevron(i / 3f, 0.163f, 0f, 0.17f)
        }
    }

    private fun buildFastConveyor(): Model = assemble {
        part(graphite) {
            block(0f, 0.02f, 0f, 1f, 0.08f, 0.84f)
            corners(0.34f) { x, z -> block(x, 0f, z, 0.14f, 0.03f, 0.14f) }
        }
        part(gold) {
            block(0f, 0.08f, 0.4f, 1f, 0.15f, 0.07f)
            block(0f, 0.08f, -0.4f, 1f, 0.15f, 0.07f)
            tubeZ(-0.42f, 0.09f, 0f, 0.12f, 0.9f, 14)
            tubeZ(0.42f, 0.09f, 0f, 0.12f, 0.9f, 14)
        }
        part(rubber) { block(0f, 0.1f, 0f, 1f, 0.05f, 0.7f) }
        part(glowCyan) {
            block(0f, 0.23f, 0.4f, 1f, 0.02f, 0.03f)
            block(0f, 0.23f, -0.4f, 1f, 0.02f, 0.03f)
        }
        moving("belt", Motion.SCROLL, 0f, 0f, 0f, Vector3.X, 3.2f, 0.25f)
        part(glowCyan) {
            for (i in 0 until 4) chevron(-0.375f + i * 0.25f, 0.163f, 0f, 0.15f)
        }
    }

    private fun buildJunction(merger: Boolean): Model = assemble {
        val outGlow = glowGold
        val inGlow = glowCyan
        part(graphite) { block(0f, 0f, 0f, 0.98f, 0.12f, 0.98f) }
        part(rubber) {
            block(0f, 0.12f, 0f, 1f, 0.03f, 0.46f)
            block(0f, 0.12f, 0.365f, 0.46f, 0.03f, 0.27f)
            block(0f, 0.12f, -0.365f, 0.46f, 0.03f, 0.27f)
        }
        part(hazard) { corners(0.37f) { x, z -> block(x, 0.12f, z, 0.24f, 0.08f, 0.24f) } }
        part(alloy) {
            corners(0.37f) { x, z -> tube(x, 0.2f, z, 0.07f, 0.32f, 10) }
            block(0f, 0.5f, 0.37f, 0.8f, 0.04f, 0.05f)
            block(0f, 0.5f, -0.37f, 0.8f, 0.04f, 0.05f)
            block(0f, 0.5f, 0f, 0.06f, 0.04f, 0.74f)
        }
        part(outGlow) {
            block(0.46f, 0.153f, 0f, 0.05f, 0.012f, 0.4f)
            if (!merger) {
                block(0f, 0.153f, 0.46f, 0.4f, 0.012f, 0.05f)
                block(0f, 0.153f, -0.46f, 0.4f, 0.012f, 0.05f)
            }
        }
        part(inGlow) {
            block(-0.46f, 0.153f, 0f, 0.05f, 0.012f, 0.4f)
            if (merger) {
                block(0f, 0.153f, 0.46f, 0.4f, 0.012f, 0.05f)
                block(0f, 0.153f, -0.46f, 0.4f, 0.012f, 0.05f)
            }
        }
        part(if (merger) teal else orange) {
            tube(0f, 0.54f, 0f, 0.24f, 0.05f)
            chevron(0.25f, 0.55f, 0f, 0.18f)
        }
        moving("rotor", Motion.SPIN, 0f, 0.6f, 0f, Vector3.Y, if (merger) -140f else 140f)
        part(if (merger) inGlow else outGlow) {
            block(0f, 0f, 0f, 0.3f, 0.025f, 0.05f)
            block(0f, 0f, 0f, 0.05f, 0.025f, 0.3f)
        }
    }

    private fun buildUnderground(exit: Boolean): Model = assemble {
        val side = if (exit) -1f else 1f
        part(alloy) {
            block(0f, 0.02f, 0f, 1f, 0.08f, 0.82f)
            block(-side * 0.25f, 0.08f, 0.39f, 0.5f, 0.12f, 0.08f)
            block(-side * 0.25f, 0.08f, -0.39f, 0.5f, 0.12f, 0.08f)
        }
        part(rubber) {
            block(0f, 0.1f, 0f, 1f, 0.05f, 0.68f)
        }
        part(graphite) {
            block(side * 0.28f, 0.1f, 0.4f, 0.44f, 0.3f, 0.12f)
            block(side * 0.28f, 0.1f, -0.4f, 0.44f, 0.3f, 0.12f)
            block(side * 0.28f, 0.4f, 0f, 0.44f, 0.08f, 0.92f)
            block(side * 0.485f, 0.1f, 0f, 0.03f, 0.3f, 0.7f)
            tilted(-side * 0.03f, 0.27f, 0.4f, 0.3f, 0.07f, 0.1f, Vector3.Z, side * 38f)
            tilted(-side * 0.03f, 0.27f, -0.4f, 0.3f, 0.07f, 0.1f, Vector3.Z, side * 38f)
        }
        part(hazard) { block(side * 0.07f, 0.38f, 0f, 0.07f, 0.11f, 0.94f) }
        part(alloy) {
            block(side * 0.24f, 0.48f, 0f, 0.05f, 0.025f, 0.88f)
            block(side * 0.39f, 0.48f, 0f, 0.05f, 0.025f, 0.88f)
        }
        part(if (exit) glowGold else glowCyan) { block(side * 0.32f, 0.481f, 0f, 0.06f, 0.012f, 0.24f) }
        moving("belt", Motion.SCROLL, 0f, 0f, 0f, Vector3.X, 1.5f, 0.2f)
        part(glowGold) {
            chevron(-side * 0.38f, 0.163f, 0f, 0.14f)
            chevron(-side * 0.18f, 0.163f, 0f, 0.14f)
        }
    }

    private fun buildStorageIn(): Model = assemble {
        foundation()
        part(cream) { block(-0.04f, 0.08f, 0f, 0.74f, 0.54f, 0.74f) }
        part(teal) {
            block(-0.04f, 0.28f, 0f, 0.77f, 0.12f, 0.77f)
            block(0.39f, 0.1f, 0f, 0.14f, 0.1f, 0.44f)
        }
        part(alloy) {
            for (x in floatArrayOf(-0.41f, 0.33f)) {
                for (z in floatArrayOf(-0.37f, 0.37f)) block(x, 0.08f, z, 0.07f, 0.62f, 0.07f)
            }
            block(-0.04f, 0.62f, 0f, 0.82f, 0.06f, 0.82f)
        }
        part(rubber) { block(0.335f, 0.18f, 0f, 0.02f, 0.2f, 0.34f) }
        part(graphite) { tube(-0.04f, 0.68f, 0f, 0.44f, 0.05f) }
        part(glowCyan) { chevron(0.16f, 0.69f, 0.27f, 0.14f) }
        moving("lift", Motion.SLIDE, -0.04f, 0.83f, 0f, Vector3.Y, 2.2f, 0.05f)
        part(orange) { block(0f, -0.08f, 0f, 0.26f, 0.18f, 0.26f) }
        part(graphite) {
            block(0f, -0.085f, 0f, 0.05f, 0.19f, 0.27f)
            block(0f, -0.085f, 0f, 0.27f, 0.19f, 0.05f)
        }
    }

    private fun buildStorageOut(): Model = assemble {
        foundation()
        part(green) { block(0.04f, 0.08f, 0f, 0.74f, 0.5f, 0.78f) }
        part(rubber) { block(-0.335f, 0.12f, 0f, 0.02f, 0.28f, 0.42f) }
        part(hazard) {
            block(-0.345f, 0.4f, 0f, 0.05f, 0.07f, 0.52f)
            block(0.04f, 0.5f, 0f, 0.77f, 0.08f, 0.81f)
        }
        part(alloy) {
            block(0.04f, 0.58f, 0f, 0.8f, 0.05f, 0.84f)
            for (x in floatArrayOf(-0.1f, 0.04f, 0.18f)) block(x, 0.16f, 0.395f, 0.05f, 0.3f, 0.02f)
        }
        part(cream) {
            block(-0.1f, 0.63f, -0.17f, 0.28f, 0.2f, 0.28f)
            block(0.22f, 0.63f, -0.14f, 0.24f, 0.17f, 0.24f)
        }
        part(orange) { block(0.08f, 0.63f, 0.19f, 0.34f, 0.18f, 0.26f) }
        part(graphite) { tube(0.32f, 0.63f, 0.3f, 0.05f, 0.26f, 8) }
        moving("beacon", Motion.PULSE, 0.32f, 0.92f, 0.3f, Vector3.Y, 4f, 0.25f)
        part(glowGreen) { ball(0f, 0f, 0f, 0.11f) }
    }

    // ---------------------------------------------------------------- production models

    private fun buildCrusher(): Model = assemble {
        foundation()
        part(orange) {
            block(0f, 0.08f, 0.38f, 0.8f, 0.52f, 0.12f)
            block(0f, 0.08f, -0.38f, 0.8f, 0.52f, 0.12f)
        }
        part(graphite) {
            block(-0.37f, 0.08f, 0f, 0.07f, 0.24f, 0.64f)
            block(0.37f, 0.08f, 0f, 0.07f, 0.24f, 0.64f)
            block(0f, 0.08f, 0f, 0.5f, 0.1f, 0.5f)
        }
        part(hazard) {
            tilted(-0.37f, 0.66f, 0f, 0.2f, 0.04f, 0.66f, Vector3.Z, -35f)
            tilted(0.37f, 0.66f, 0f, 0.2f, 0.04f, 0.66f, Vector3.Z, 35f)
        }
        part(alloy) {
            block(0f, 0.6f, 0.38f, 0.86f, 0.06f, 0.15f)
            block(0f, 0.6f, -0.38f, 0.86f, 0.06f, 0.15f)
            for (x in floatArrayOf(-0.16f, 0.16f)) {
                tubeZ(x, 0.42f, 0.455f, 0.18f, 0.04f)
                tubeZ(x, 0.42f, -0.455f, 0.18f, 0.04f)
            }
        }
        roller("rollerIn", -0.16f, -220f, 0f)
        roller("rollerOut", 0.16f, 220f, 22.5f)
    }

    private fun roller(id: String, x: Float, degreesPerSec: Float, offset: Float) {
        moving(id, Motion.SPIN, x, 0.42f, 0f, Vector3.Z, degreesPerSec, phase = offset)
        part(graphite) { tubeZ(0f, 0f, 0f, 0.24f, 0.64f, 16) }
        part(alloy) {
            for (row in 0 until 4) {
                val z = -0.23f + row * 0.153f
                for (k in 0 until 8) {
                    val angle = k * 45f + row * 12f
                    tilted(
                        MathUtils.cosDeg(angle) * 0.13f, MathUtils.sinDeg(angle) * 0.13f, z,
                        0.055f, 0.045f, 0.07f, Vector3.Z, angle
                    )
                }
            }
        }
    }

    private fun buildSmelter(): Model = assemble {
        foundation()
        part(graphite) {
            block(0f, 0.08f, 0f, 0.82f, 0.44f, 0.82f)
            tube(-0.26f, 0.52f, -0.26f, 0.2f, 0.52f)
        }
        part(alloy) {
            block(0f, 0.14f, 0f, 0.85f, 0.05f, 0.85f)
            block(0f, 0.44f, 0f, 0.85f, 0.06f, 0.85f)
            tube(-0.26f, 1.04f, -0.26f, 0.26f, 0.05f)
        }
        part(red) { tube(0.04f, 0.52f, 0.04f, 0.62f, 0.2f, 24) }
        part(copper) {
            tube(0.04f, 0.58f, 0.04f, 0.66f, 0.05f, 24)
            tube(0.31f, 0.52f, -0.3f, 0.09f, 0.28f, 10)
            tubeX(0.08f, 0.8f, -0.3f, 0.09f, 0.5f, 10)
        }
        part(glowFire) {
            block(0.415f, 0.22f, 0f, 0.02f, 0.2f, 0.36f)
        }
        part(alloy) {
            for (z in floatArrayOf(-0.09f, 0.03f, 0.15f)) block(0.43f, 0.22f, z - 0.03f, 0.02f, 0.2f, 0.025f)
        }
        moving("melt", Motion.PULSE, 0.04f, 0.73f, 0.04f, Vector3.Y, 5f, 0.07f)
        part(glowFire) { tube(0f, -0.015f, 0f, 0.48f, 0.03f, 24) }
        part(glowGold) {
            ball(0.08f, 0.01f, 0.05f, 0.1f)
            ball(-0.1f, 0.01f, -0.04f, 0.07f)
        }
    }

    private fun buildMolding(): Model = assemble {
        foundation()
        part(blue) {
            block(0f, 0.08f, 0.34f, 0.2f, 0.92f, 0.14f)
            block(0f, 0.08f, -0.34f, 0.2f, 0.92f, 0.14f)
            block(0f, 0.88f, 0f, 0.36f, 0.16f, 0.86f)
        }
        part(graphite) {
            block(0f, 0.08f, 0f, 0.58f, 0.12f, 0.52f)
            tube(0f, 1.04f, 0f, 0.26f, 0.1f)
        }
        part(alloy) {
            tube(-0.2f, 0.2f, 0.18f, 0.05f, 0.7f, 8)
            tube(0.2f, 0.2f, -0.18f, 0.05f, 0.7f, 8)
        }
        part(glowFire) { block(0f, 0.2f, 0f, 0.36f, 0.05f, 0.32f) }
        part(copper) {
            tubeZ(0.14f, 0.96f, 0f, 0.07f, 0.9f, 10)
            tube(-0.3f, 0.08f, -0.3f, 0.18f, 0.34f)
        }
        part(cream) {
            block(0.32f, 0.08f, 0.16f, 0.16f, 0.07f, 0.16f)
            block(0.32f, 0.15f, 0.16f, 0.12f, 0.06f, 0.12f)
        }
        moving("ram", Motion.SLIDE, 0f, 0.52f, 0f, Vector3.Y, 4f, 0.13f)
        part(alloy) { tube(0f, 0f, 0f, 0.14f, 0.42f) }
        part(orange) { block(0f, -0.1f, 0f, 0.44f, 0.12f, 0.4f) }
        part(graphite) { block(0f, -0.14f, 0f, 0.32f, 0.04f, 0.28f) }
    }

    private fun buildMixer(): Model = assemble {
        foundation()
        val tankZ = floatArrayOf(-0.23f, 0.23f)
        part(alloy) {
            for (z in tankZ) {
                tube(-0.05f, 0.08f, z, 0.42f, 0.1f)
                tube(-0.05f, 0.68f, z, 0.42f, 0.07f)
                tube(-0.05f, 0.75f, z, 0.12f, 0.12f, 12)
            }
        }
        part(glowGreen) { tube(-0.05f, 0.18f, -0.23f, 0.31f, 0.28f) }
        part(glowPurple) { tube(-0.05f, 0.18f, 0.23f, 0.31f, 0.34f) }
        part(copper) {
            tubeZ(-0.05f, 0.85f, 0f, 0.07f, 0.46f, 10)
            tubeX(0.19f, 0.22f, -0.23f, 0.08f, 0.2f, 10)
            tubeX(0.19f, 0.22f, 0.23f, 0.08f, 0.2f, 10)
            tubeZ(0.29f, 0.22f, 0f, 0.08f, 0.54f, 10)
            tubeX(0.37f, 0.22f, 0f, 0.1f, 0.18f, 10)
            ball(0.29f, 0.22f, -0.23f, 0.1f)
            ball(0.29f, 0.22f, 0.23f, 0.1f)
        }
        part(graphite) { block(-0.37f, 0.08f, 0f, 0.14f, 0.5f, 0.22f) }
        part(glowGold) { block(-0.37f, 0.58f, 0f, 0.08f, 0.04f, 0.14f) }
        part(glass) { for (z in tankZ) tube(-0.05f, 0.18f, z, 0.38f, 0.5f, 24) }
        for ((index, z) in tankZ.withIndex()) {
            moving("stirrer$index", Motion.SPIN, -0.05f, 0.4f, z, Vector3.Y, if (index == 0) 260f else -200f)
            part(alloy) {
                tube(0f, -0.2f, 0f, 0.03f, 0.48f, 6)
                block(0f, 0.04f, 0f, 0.28f, 0.07f, 0.025f)
                block(0f, -0.12f, 0f, 0.025f, 0.07f, 0.28f)
            }
        }
    }

    private fun buildAssembler(): Model = assemble {
        foundation()
        part(alloy) {
            block(0f, 0.08f, 0f, 0.62f, 0.09f, 0.62f)
            block(0f, 0.86f, 0f, 0.08f, 0.06f, 0.84f)
        }
        part(cream) {
            corners(0.4f) { x, z -> block(x, 0.08f, z, 0.08f, 0.84f, 0.08f) }
            block(0f, 0.86f, 0.4f, 0.88f, 0.07f, 0.08f)
            block(0f, 0.86f, -0.4f, 0.88f, 0.07f, 0.08f)
            block(0.4f, 0.86f, 0f, 0.08f, 0.07f, 0.72f)
            block(-0.4f, 0.86f, 0f, 0.08f, 0.07f, 0.72f)
        }
        part(green) { block(0.2f, 0.17f, 0.08f, 0.2f, 0.02f, 0.2f) }
        part(gold) {
            block(0.17f, 0.19f, 0.05f, 0.05f, 0.04f, 0.05f)
            block(0.23f, 0.19f, 0.11f, 0.05f, 0.03f, 0.05f)
        }
        part(teal) {
            block(-0.26f, 0.17f, -0.24f, 0.16f, 0.14f, 0.16f)
            block(-0.26f, 0.17f, 0.24f, 0.16f, 0.09f, 0.16f)
        }
        part(glowGreen) { ball(0.4f, 0.95f, 0.4f, 0.08f) }
        moving("arm", Motion.SWING, 0f, 0.86f, 0f, Vector3.Y, 1.8f, 70f)
        part(purple) {
            block(0f, -0.14f, 0f, 0.18f, 0.14f, 0.18f)
            block(0f, -0.4f, 0f, 0.08f, 0.28f, 0.08f)
            tilted(0.11f, -0.47f, 0f, 0.28f, 0.07f, 0.07f, Vector3.Z, -30f)
        }
        part(alloy) {
            ball(0f, -0.4f, 0f, 0.13f)
            ball(0.23f, -0.54f, 0f, 0.09f)
            block(0.23f, -0.63f, 0.035f, 0.025f, 0.08f, 0.02f)
            block(0.23f, -0.63f, -0.035f, 0.025f, 0.08f, 0.02f)
        }
    }

    private fun buildPackaging(): Model = assemble {
        foundation()
        part(alloy) {
            block(0f, 0.08f, 0.3f, 0.94f, 0.14f, 0.05f)
            block(0f, 0.08f, -0.3f, 0.94f, 0.14f, 0.05f)
        }
        part(rubber) { block(0f, 0.08f, 0f, 0.94f, 0.08f, 0.55f) }
        part(orange) {
            block(0f, 0.08f, 0.4f, 0.24f, 0.74f, 0.11f)
            block(0f, 0.08f, -0.4f, 0.24f, 0.74f, 0.11f)
            block(0f, 0.74f, 0f, 0.26f, 0.12f, 0.91f)
        }
        part(cream) { block(0f, 0.16f, 0f, 0.32f, 0.22f, 0.32f) }
        part(gold) { block(0f, 0.38f, 0f, 0.33f, 0.016f, 0.07f) }
        part(graphite) {
            block(-0.32f, 0.08f, 0.39f, 0.18f, 0.32f, 0.12f)
        }
        part(glowGreen) { block(-0.32f, 0.4f, 0.39f, 0.1f, 0.03f, 0.07f) }
        moving("sealer", Motion.SLIDE, 0f, 0.52f, 0f, Vector3.Y, 3.4f, 0.08f)
        part(alloy) {
            tube(0f, 0f, 0f, 0.09f, 0.3f, 10)
            block(0f, -0.05f, 0f, 0.28f, 0.06f, 0.36f)
        }
        part(glowFire) { block(0f, -0.065f, 0f, 0.24f, 0.015f, 0.07f) }
        moving("tape", Motion.SPIN, 0.17f, 0.8f, 0f, Vector3.X, 180f)
        part(gold) { tubeX(0f, 0f, 0f, 0.22f, 0.07f, 14) }
        part(graphite) { block(0.04f, -0.02f, 0f, 0.01f, 0.04f, 0.2f) }
    }

    private fun buildQcStation(): Model = assemble {
        foundation()
        part(rubber) { block(0f, 0.08f, 0f, 0.94f, 0.07f, 0.58f) }
        part(ceramic) {
            block(0f, 0.08f, 0.38f, 0.5f, 0.74f, 0.11f)
            block(0f, 0.08f, -0.38f, 0.5f, 0.74f, 0.11f)
            block(0f, 0.8f, 0f, 0.52f, 0.14f, 0.87f)
        }
        part(teal) {
            block(0f, 0.5f, 0.441f, 0.42f, 0.16f, 0.015f)
            block(0f, 0.5f, -0.441f, 0.42f, 0.16f, 0.015f)
        }
        part(graphite) { tube(0f, 0.94f, 0f, 0.22f, 0.04f) }
        part(glowGreen) {
            block(0.16f, 0.94f, 0.3f, 0.08f, 0.025f, 0.08f)
        }
        part(glowGold) { block(0.16f, 0.94f, -0.3f, 0.08f, 0.025f, 0.08f) }
        moving("scan", Motion.SLIDE, 0f, 0f, 0f, Vector3.X, 3f, 0.2f)
        part(glowCyan) {
            block(0f, 0.77f, 0f, 0.035f, 0.03f, 0.64f)
            block(0f, 0.18f, 0.315f, 0.035f, 0.59f, 0.015f)
            block(0f, 0.18f, -0.315f, 0.035f, 0.59f, 0.015f)
        }
        moving("lens", Motion.PULSE, 0f, 0.98f, 0f, Vector3.Y, 3f, 0.12f)
        part(glass) { ball(0f, 0f, 0f, 0.17f) }
    }

    private fun buildIncinerator(): Model = assemble {
        foundation()
        part(graphite) {
            block(0f, 0.08f, 0f, 0.76f, 0.46f, 0.76f)
            tube(0.08f, 0.54f, 0f, 0.4f, 0.68f, 24)
        }
        part(red) {
            block(0f, 0.46f, 0f, 0.8f, 0.09f, 0.8f)
            tube(0.08f, 0.74f, 0f, 0.44f, 0.08f, 24)
            tube(0.08f, 1.02f, 0f, 0.44f, 0.08f, 24)
        }
        part(alloy) {
            tube(0.08f, 1.22f, 0f, 0.5f, 0.07f, 24)
            for (i in 0 until 4) {
                block(-0.05f, 0.14f + i * 0.08f, 0.39f, 0.46f, 0.03f, 0.025f)
                block(-0.05f, 0.14f + i * 0.08f, -0.39f, 0.46f, 0.03f, 0.025f)
            }
        }
        part(glowFire) {
            block(-0.385f, 0.14f, 0f, 0.015f, 0.24f, 0.34f)
            tube(0.08f, 1.29f, 0f, 0.34f, 0.012f, 24)
        }
        part(hazard) { block(-0.4f, 0.38f, 0f, 0.07f, 0.07f, 0.46f) }
        part(copper) { tube(-0.26f, 0.54f, 0.22f, 0.1f, 0.34f, 10) }
        moving("flame", Motion.PULSE, 0.08f, 1.3f, 0f, Vector3.Y, 11f, 0.18f)
        part(glowFire) { spike(0f, 0f, 0f, 0.26f, 0.22f) }
        part(glowGold) { spike(0.05f, 0f, 0.04f, 0.13f, 0.15f) }
    }

    // ---------------------------------------------------------------- utility models

    private fun buildGenerator(): Model = assemble {
        foundation()
        part(graphite) {
            block(-0.2f, 0.08f, 0f, 0.13f, 0.2f, 0.52f)
            block(0.18f, 0.08f, 0f, 0.13f, 0.2f, 0.52f)
        }
        part(teal) { tubeX(-0.02f, 0.52f, 0f, 0.6f, 0.68f, 28) }
        part(copper) {
            for (x in floatArrayOf(-0.22f, -0.02f, 0.18f)) tubeX(x, 0.52f, 0f, 0.68f, 0.1f, 28)
        }
        part(alloy) {
            tubeX(-0.39f, 0.52f, 0f, 0.46f, 0.06f, 24)
            tubeX(0.35f, 0.52f, 0f, 0.46f, 0.06f, 24)
            tubeX(0.4f, 0.52f, 0f, 0.1f, 0.1f, 12)
            block(-0.02f, 0.84f, 0f, 0.26f, 0.08f, 0.22f)
        }
        part(glowGold) { block(-0.02f, 0.92f, 0f, 0.16f, 0.03f, 0.12f) }
        moving("fan", Motion.SPIN, 0.43f, 0.52f, 0f, Vector3.X, 420f)
        part(gold) {
            for (k in 0 until 3) {
                placed(tmp.setToRotation(Vector3.X, k * 60f)) { block(0f, -0.24f, 0f, 0.03f, 0.48f, 0.07f) }
            }
        }
    }

    private fun buildSolarArray(): Model = assemble {
        part(graphite) {
            block(0f, 0f, 0f, 0.7f, 0.06f, 0.7f)
            tube(0f, 0.06f, 0f, 0.24f, 0.1f)
        }
        part(alloy) {
            tube(0f, 0.16f, 0f, 0.1f, 0.34f, 12)
            tubeX(0f, 0.5f, 0f, 0.11f, 0.3f, 12)
        }
        part(copper) { block(0.24f, 0.06f, 0.24f, 0.14f, 0.12f, 0.14f) }
        part(glowGreen) { block(0.24f, 0.18f, 0.24f, 0.06f, 0.025f, 0.06f) }
        moving("tracker", Motion.SWING, 0f, 0.55f, 0f, Vector3.Y, 0.35f, 14f)
        part(alloy) {
            placed(tmp.setToRotation(Vector3.X, 28f)) {
                block(0f, -0.03f, 0f, 0.86f, 0.035f, 0.8f)
                block(0f, -0.07f, 0f, 0.08f, 0.04f, 0.76f)
            }
        }
        part(solar) {
            placed(tmp.setToRotation(Vector3.X, 28f)) {
                block(-0.21f, 0.006f, 0f, 0.39f, 0.02f, 0.74f)
                block(0.21f, 0.006f, 0f, 0.39f, 0.02f, 0.74f)
            }
        }
    }

    private fun buildPowerPole(): Model = assemble {
        part(graphite) {
            block(0f, 0f, 0f, 0.42f, 0.08f, 0.42f)
            block(0f, 1.24f, 0f, 0.05f, 0.05f, 0.7f)
        }
        part(alloy) {
            corners(0.11f) { x, z -> block(x, 0.08f, z, 0.04f, 1.24f, 0.04f) }
            for (k in 0..4) {
                val y = 0.08f + 0.29f * k
                block(0f, y, 0.11f, 0.26f, 0.025f, 0.025f)
                block(0f, y, -0.11f, 0.26f, 0.025f, 0.025f)
                block(0.11f, y, 0f, 0.025f, 0.025f, 0.26f)
                block(-0.11f, y, 0f, 0.025f, 0.025f, 0.26f)
            }
            for (k in 0 until 4) {
                val y = 0.225f + 0.29f * k
                val angle = if (k % 2 == 0) 52f else -52f
                tilted(0f, y, 0.11f, 0.36f, 0.018f, 0.018f, Vector3.Z, angle)
                tilted(0f, y, -0.11f, 0.36f, 0.018f, 0.018f, Vector3.Z, -angle)
                tilted(0.11f, y, 0f, 0.018f, 0.018f, 0.36f, Vector3.X, angle)
                tilted(-0.11f, y, 0f, 0.018f, 0.018f, 0.36f, Vector3.X, -angle)
            }
        }
        part(ceramic) {
            for (z in floatArrayOf(-0.31f, 0.31f)) {
                tube(0f, 1.29f, z, 0.09f, 0.04f, 12)
                tube(0f, 1.34f, z, 0.07f, 0.04f, 12)
            }
        }
        part(copper) {
            tube(0f, 1.32f, 0f, 0.07f, 0.1f, 10)
            block(0f, 1.38f, 0f, 0.015f, 0.015f, 0.62f)
        }
        moving("lamp", Motion.PULSE, 0f, 1.47f, 0f, Vector3.Y, 3.5f, 0.2f)
        part(glowCyan) { ball(0f, 0f, 0f, 0.15f) }
    }

    private fun buildSubstation(): Model = assemble {
        part(graphite) { block(0f, 0f, 0f, 0.96f, 0.07f, 0.96f) }
        part(hazard) {
            block(0f, 0.07f, 0.45f, 0.94f, 0.04f, 0.05f)
            block(0f, 0.07f, -0.45f, 0.94f, 0.04f, 0.05f)
        }
        val coilZ = floatArrayOf(-0.21f, 0.21f)
        part(alloy) {
            for (z in coilZ) {
                block(-0.12f, 0.07f, z, 0.4f, 0.08f, 0.34f)
                tube(-0.12f, 0.15f, z, 0.2f, 0.46f)
                tube(-0.12f, 0.61f, z, 0.3f, 0.05f)
            }
            for (z in floatArrayOf(-0.28f, 0f, 0.28f)) tube(0.28f, 0.07f, z, 0.05f, 0.56f, 8)
        }
        part(copper) {
            for (z in coilZ) {
                for (i in 0 until 5) tube(-0.12f, 0.18f + i * 0.085f, z, 0.3f, 0.05f)
            }
            tubeZ(0.28f, 0.86f, 0f, 0.035f, 0.66f, 8)
        }
        part(ceramic) {
            for (z in floatArrayOf(-0.28f, 0f, 0.28f)) {
                for (i in 0 until 4) tube(0.28f, 0.63f + i * 0.055f, z, 0.13f - i * 0.012f, 0.028f, 12)
            }
            for (z in coilZ) tube(-0.12f, 0.66f, z, 0.07f, 0.16f, 10)
        }
        moving("arc", Motion.PULSE, -0.12f, 0.86f, 0f, Vector3.Y, 9f, 0.06f)
        part(glowCyan) {
            ball(0f, 0f, -0.21f, 0.1f)
            ball(0f, 0f, 0.21f, 0.1f)
        }
    }

    private fun buildBattery(): Model = assemble {
        part(graphite) {
            block(0f, 0f, 0f, 0.94f, 0.1f, 0.94f)
            block(0f, 0.76f, 0f, 0.86f, 0.06f, 0.5f)
        }
        part(alloy) {
            for (x in floatArrayOf(-0.41f, 0.41f)) {
                for (z in floatArrayOf(-0.23f, 0.23f)) block(x, 0.1f, z, 0.05f, 0.68f, 0.05f)
            }
        }
        val bankX = floatArrayOf(-0.26f, 0f, 0.26f)
        part(cream) {
            for (x in bankX) {
                for (level in 0 until 4) block(x, 0.12f + level * 0.16f, 0f, 0.2f, 0.11f, 0.42f)
            }
        }
        part(copper) {
            for (x in bankX) tube(x, 0.82f, 0f, 0.08f, 0.06f, 10)
            tubeX(0f, 0.86f, 0f, 0.035f, 0.54f, 8)
        }
        for ((index, x) in bankX.withIndex()) {
            moving("cells$index", Motion.PULSE, x, 0.43f, 0f, Vector3.Y, 2.6f, 0.035f, index * 2.1f)
            part(glowGreen) {
                for (level in 0 until 4) block(0f, -0.21f + level * 0.16f, 0f, 0.17f, 0.04f, 0.45f)
            }
        }
    }

    // ---------------------------------------------------------------- floor, items, halo, plinth

    private fun buildFloor(width: Int, depth: Int): Model {
        val light = textured("floorLight", concreteTexture, 0.98f, 0.96f, 0.92f, 8f, 0.06f)
        val shaded = textured("floorShaded", concreteTexture, 0.9f, 0.87f, 0.83f, 8f, 0.06f)
        return assemble {
            for (cz in 0 until depth step FLOOR_CHUNK) {
                for (cx in 0 until width step FLOOR_CHUNK) {
                    for (parity in 0..1) {
                        part(if (parity == 0) light else shaded) {
                            for (z in cz until minOf(depth, cz + FLOOR_CHUNK)) {
                                for (x in cx until minOf(width, cx + FLOOR_CHUNK)) {
                                    if ((x + z) % 2 != parity) continue
                                    rect(
                                        Vector3(x.toFloat(), 0f, z + 1f),
                                        Vector3(x + 1f, 0f, z + 1f),
                                        Vector3(x + 1f, 0f, z.toFloat()),
                                        Vector3(x.toFloat(), 0f, z.toFloat()),
                                        Vector3.Y
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val w = width.toFloat()
            val d = depth.toFloat()
            part(graphite) { block(w * 0.5f, -0.6f, d * 0.5f, w, 0.5f, d) }
            part(alloy) {
                block(w * 0.5f, -0.2f, -0.15f, w + 0.6f, 0.26f, 0.3f)
                block(w * 0.5f, -0.2f, d + 0.15f, w + 0.6f, 0.26f, 0.3f)
                block(-0.15f, -0.2f, d * 0.5f, 0.3f, 0.26f, d)
                block(w + 0.15f, -0.2f, d * 0.5f, 0.3f, 0.26f, d)
            }
            part(hazard) {
                for (x in floatArrayOf(-0.15f, w + 0.15f)) {
                    for (z in floatArrayOf(-0.15f, d + 0.15f)) block(x, -0.18f, z, 0.5f, 0.3f, 0.5f)
                }
            }
        }
    }

    private fun buildPlinth(): Model = assemble {
        part(graphite) { tube(0f, -0.12f, 0f, 1.36f, 0.09f, 40) }
        part(alloy) { tube(0f, -0.03f, 0f, 1.26f, 0.03f, 40) }
    }

    private fun buildItem(material: MaterialId): Model {
        val color = Color.valueOf(material.hexColor)
        val body = flat("item", color.r, color.g, color.b, 36f, 0.5f)
        body.set(ColorAttribute.createEmissive(color.r * 0.2f, color.g * 0.2f, color.b * 0.2f, 1f))
        return assemble {
            // Origin is the item centre; every shape fits a 0.22 cube.
            when (material) {
                MaterialId.RAW_ORE -> part(body) {
                    ball(0f, -0.02f, 0f, 0.18f, 6, 4)
                    ball(0.06f, 0.04f, 0.03f, 0.1f, 5, 3)
                }
                MaterialId.RAW_SILICON -> part(body) {
                    spike(0f, -0.1f, 0f, 0.14f, 0.21f)
                    spike(0.06f, -0.1f, 0.05f, 0.09f, 0.13f)
                }
                MaterialId.RAW_POLYMER -> part(body) {
                    ball(-0.05f, -0.05f, 0.03f, 0.11f)
                    ball(0.05f, -0.05f, 0.01f, 0.11f)
                    ball(0f, 0.02f, -0.03f, 0.11f)
                }
                MaterialId.RAW_COAL -> part(body) {
                    tilted(0f, -0.03f, 0f, 0.14f, 0.12f, 0.13f, Vector3.Y, 30f)
                    tilted(0.03f, 0.04f, 0.02f, 0.09f, 0.09f, 0.09f, Vector3.Z, 40f)
                }
                MaterialId.CRUSHED_ORE -> part(body) {
                    ball(-0.06f, -0.06f, -0.04f, 0.09f, 5, 3)
                    ball(0.06f, -0.06f, -0.01f, 0.1f, 5, 3)
                    ball(-0.01f, -0.06f, 0.06f, 0.09f, 5, 3)
                    ball(0f, 0f, 0f, 0.09f, 5, 3)
                }
                MaterialId.INGOT_STEEL -> part(body) {
                    block(0f, -0.09f, 0f, 0.24f, 0.07f, 0.13f)
                    block(0f, -0.02f, 0f, 0.19f, 0.04f, 0.09f)
                }
                MaterialId.WAFER_SILICON -> {
                    part(body) { tube(0f, -0.07f, 0f, 0.23f, 0.03f) }
                    part(alloy) { tube(0f, -0.04f, 0f, 0.1f, 0.012f) }
                }
                MaterialId.RESIN_MOLD -> part(body) {
                    block(0f, -0.09f, 0f, 0.2f, 0.08f, 0.2f)
                    corners(0.05f) { x, z -> tube(x, -0.01f, z, 0.06f, 0.05f, 10) }
                }
                MaterialId.CHEMICAL_SOLVENT -> {
                    part(body) { tube(0f, -0.1f, 0f, 0.15f, 0.15f) }
                    part(alloy) { tube(0f, 0.05f, 0f, 0.07f, 0.05f, 10) }
                }
                MaterialId.CIRCUIT_BOARD -> {
                    part(body) { block(0f, -0.07f, 0f, 0.23f, 0.03f, 0.18f) }
                    part(graphite) { block(-0.03f, -0.04f, 0f, 0.08f, 0.035f, 0.08f) }
                    part(gold) {
                        block(0.07f, -0.04f, 0.04f, 0.04f, 0.02f, 0.03f)
                        block(0.07f, -0.04f, -0.04f, 0.04f, 0.02f, 0.03f)
                    }
                }
                MaterialId.SERVO_UNIT -> {
                    part(body) { block(0f, -0.09f, 0f, 0.18f, 0.12f, 0.12f) }
                    part(alloy) {
                        tube(0.04f, 0.03f, 0f, 0.1f, 0.03f, 8)
                        tube(0.04f, 0.06f, 0f, 0.03f, 0.04f, 8)
                    }
                }
                MaterialId.BATTERY_CELL -> {
                    part(body) { tube(0f, -0.1f, 0f, 0.13f, 0.17f) }
                    part(alloy) { tube(0f, 0.07f, 0f, 0.06f, 0.04f, 10) }
                    part(graphite) { tube(0f, -0.04f, 0f, 0.135f, 0.04f) }
                }
                MaterialId.ENDFIELD_CORE -> {
                    part(body) { ball(0f, 0f, 0f, 0.15f, 8, 4) }
                    part(gold) {
                        block(0f, -0.012f, 0f, 0.23f, 0.024f, 0.03f)
                        block(0f, -0.012f, 0f, 0.03f, 0.024f, 0.23f)
                    }
                }
                MaterialId.PACKAGED_CRATE -> {
                    part(body) { block(0f, -0.1f, 0f, 0.2f, 0.18f, 0.2f) }
                    part(gold) {
                        block(0f, -0.103f, 0f, 0.05f, 0.186f, 0.206f)
                        block(0f, -0.103f, 0f, 0.206f, 0.186f, 0.05f)
                    }
                }
            }
        }
    }

    private fun buildHalo(status: StatusHalo): Model {
        val ring = when (status) {
            StatusHalo.BALANCED_GREEN -> glow("haloGreen", 0.2f, 1f, 0.4f)
            StatusHalo.STARVED_YELLOW -> glow("haloYellow", 1f, 0.85f, 0.1f)
            StatusHalo.BOTTLENECK_RED -> glow("haloRed", 1f, 0.18f, 0.15f)
            StatusHalo.NO_POWER_GRAY -> glow("haloGray", 0.55f, 0.58f, 0.62f)
        }
        return assemble {
            part(ring) {
                val segments = 20
                val radius = 0.2f
                val length = MathUtils.PI2 * radius / segments * 1.15f
                for (i in 0 until segments) {
                    val a = i * 360f / segments
                    tilted(
                        radius * MathUtils.cosDeg(a), 0f, radius * MathUtils.sinDeg(a),
                        length, 0.03f, 0.04f, Vector3.Y, -(a + 90f)
                    )
                }
                ball(0f, 0f, 0f, 0.09f)
            }
        }
    }
}
