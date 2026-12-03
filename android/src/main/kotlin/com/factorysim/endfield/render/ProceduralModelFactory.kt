package com.factorysim.endfield.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.*
import java.util.Random

enum class StatusHalo {
    BALANCED_GREEN,
    STARVED_YELLOW,
    BOTTLENECK_RED,
    NO_POWER_GRAY;

    companion object {
        fun fromAny(status: Any?): StatusHalo {
            val s = status?.toString()?.uppercase() ?: return NO_POWER_GRAY
            return when {
                s.startsWith("BALANCED") || s.contains("GREEN") -> BALANCED_GREEN
                s.startsWith("STARVED") || s.contains("YELLOW") -> STARVED_YELLOW
                s.startsWith("BOTTLENECK") || s.endsWith("_RED") -> BOTTLENECK_RED
                else -> NO_POWER_GRAY
            }
        }
    }
}

class ProceduralModelFactory : Disposable {

    companion object {
        const val GRID_SIZE = 32

        private val ATTRS: Long = (VertexAttributes.Usage.Position or
                VertexAttributes.Usage.Normal or
                VertexAttributes.Usage.TextureCoordinates).toLong()

        fun parseColor(value: Any?): Color {
            return when (value) {
                is Color -> Color(value)
                is Int -> intToColor(value)
                is Long -> intToColor(value.toInt())
                is Number -> intToColor(value.toInt())
                is String -> stringToColor(value)
                else -> Color(1f, 1f, 1f, 1f)
            }
        }

        private fun intToColor(v: Int): Color {
            return if ((v ushr 24) == 0) {
                Color((v shl 8) or 0xFF)
            } else {
                val c = Color()
                Color.argb8888ToColor(c, v)
                c
            }
        }

        private fun stringToColor(raw: String): Color {
            val s = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
            return try {
                Color.valueOf(s)
            } catch (e: Exception) {
                Color(1f, 1f, 1f, 1f)
            }
        }

        fun isCylinderItem(material: Any?): Boolean {
            val n = material?.toString()?.uppercase() ?: return false
            return n.contains("INGOT") || n.contains("BAR") || n.contains("ROD") ||
                    n.contains("PIPE") || n.contains("WIRE") || n.contains("COIL") ||
                    n.contains("CAPSULE") || n.contains("CYLINDER")
        }
    }

    private val textures = ArrayList<Texture>()
    private val models = ArrayList<Model>()
    private val modelBuilder = ModelBuilder()
    private val tmpMatrix = Matrix4()
    private val machineCache = HashMap<MachineType, Model>()
    private val itemCache = HashMap<Long, Model>()
    private val haloCache = HashMap<StatusHalo, Model>()

    val metalTexture: Texture = createMetalTexture()
    val hazardTexture: Texture = createHazardTexture()
    val floorTileTexture: Texture = createFloorTexture()
    val floorModel: Model = buildFloorModel()

    fun getMachineModel(type: MachineType): Model {
        return machineCache.getOrPut(type) {
            when (type) {
                MachineType.CONVEYOR -> buildConveyor()
                MachineType.SPLITTER -> buildJunction(false)
                MachineType.MERGER -> buildJunction(true)
                MachineType.STORAGE_IN -> buildStorage(0.1f, 0.38f, 0.95f, false)
                MachineType.STORAGE_OUT -> buildStorage(0.05f, 0.78f, 0.42f, true)
                MachineType.SMELTER -> buildSmelter()
                MachineType.MOLDING_MACHINE -> buildMolding()
                MachineType.ASSEMBLER -> buildAssembler()
                MachineType.QC_STATION -> buildQcStation()
                MachineType.POWER_GENERATOR -> buildGenerator()
                MachineType.POWER_POLE -> buildPowerPole()
            }
        }
    }

    fun getMachineHeight(type: MachineType): Float {
        return when (type) {
            MachineType.CONVEYOR -> 0.25f
            MachineType.SPLITTER, MachineType.MERGER -> 0.4f
            MachineType.STORAGE_IN, MachineType.STORAGE_OUT -> 0.95f
            MachineType.SMELTER -> 1.05f
            MachineType.MOLDING_MACHINE -> 1.15f
            MachineType.ASSEMBLER -> 0.98f
            MachineType.QC_STATION -> 1.1f
            MachineType.POWER_GENERATOR -> 1.0f
            MachineType.POWER_POLE -> 1.6f
        }
    }

    fun getItemModel(material: MaterialId): Model {
        val color = parseColor(material.hexColor)
        val cylinder = isCylinderItem(material)
        val key = (color.toIntBits().toLong() shl 1) or (if (cylinder) 1L else 0L)
        return itemCache.getOrPut(key) { buildItemModel(color, cylinder) }
    }

    fun getHaloModel(status: StatusHalo): Model {
        return haloCache.getOrPut(status) { buildHalo(status) }
    }

    override fun dispose() {
        for (m in models) m.dispose()
        models.clear()
        machineCache.clear()
        itemCache.clear()
        haloCache.clear()
        for (t in textures) t.dispose()
        textures.clear()
    }

    private fun registerTexture(pm: Pixmap): Texture {
        val t = Texture(pm, Pixmap.Format.RGBA8888, true)
        t.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        t.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat)
        pm.dispose()
        textures.add(t)
        return t
    }

    private fun createFloorTexture(): Texture {
        val size = 128
        val pm = Pixmap(size, size, Pixmap.Format.RGBA8888)
        val rnd = Random(4242L)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val n = rnd.nextFloat() * 0.03f
                val streak = if ((y / 2) % 7 == 0) 0.012f else 0f
                pm.setColor(0.115f + n + streak, 0.13f + n + streak, 0.155f + n + streak, 1f)
                pm.drawPixel(x, y)
            }
        }
        pm.setColor(0.09f, 0.1f, 0.125f, 1f)
        pm.drawRectangle(14, 14, 100, 100)
        pm.setColor(0.02f, 0.025f, 0.035f, 1f)
        pm.drawRectangle(0, 0, size, size)
        pm.drawRectangle(1, 1, size - 2, size - 2)
        pm.setColor(0.24f, 0.28f, 0.34f, 1f)
        pm.drawRectangle(2, 2, size - 4, size - 4)
        pm.setColor(0.32f, 0.35f, 0.4f, 1f)
        pm.fillCircle(9, 9, 2)
        pm.fillCircle(size - 10, 9, 2)
        pm.fillCircle(9, size - 10, 2)
        pm.fillCircle(size - 10, size - 10, 2)
        return registerTexture(pm)
    }

    private fun createMetalTexture(): Texture {
        val size = 64
        val pm = Pixmap(size, size, Pixmap.Format.RGBA8888)
        val rnd = Random(777L)
        for (y in 0 until size) {
            val row = 0.52f + rnd.nextFloat() * 0.05f
            for (x in 0 until size) {
                val n = rnd.nextFloat() * 0.05f
                pm.setColor(row + n, row + n + 0.01f, row + n + 0.03f, 1f)
                pm.drawPixel(x, y)
            }
        }
        pm.setColor(0.27f, 0.29f, 0.33f, 1f)
        pm.drawRectangle(0, 0, 32, 32)
        pm.drawRectangle(32, 0, 32, 32)
        pm.drawRectangle(0, 32, 32, 32)
        pm.drawRectangle(32, 32, 32, 32)
        pm.setColor(0.78f, 0.8f, 0.85f, 1f)
        for (cx in intArrayOf(5, 27, 37, 59)) {
            for (cy in intArrayOf(5, 27, 37, 59)) {
                pm.fillCircle(cx, cy, 1)
            }
        }
        return registerTexture(pm)
    }

    private fun createHazardTexture(): Texture {
        val size = 64
        val pm = Pixmap(size, size, Pixmap.Format.RGBA8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (((x + y) / 8) % 2 == 0) {
                    pm.setColor(0.98f, 0.78f, 0.06f, 1f)
                } else {
                    pm.setColor(0.07f, 0.07f, 0.08f, 1f)
                }
                pm.drawPixel(x, y)
            }
        }
        return registerTexture(pm)
    }

    private fun material(
        id: String,
        r: Float, g: Float, b: Float,
        texture: Texture?,
        emissive: Color?,
        shininess: Float,
        specular: Float
    ): Material {
        val m = Material(id)
        m.set(ColorAttribute.createDiffuse(r, g, b, 1f))
        m.set(ColorAttribute.createSpecular(specular, specular, specular, 1f))
        m.set(FloatAttribute.createShininess(shininess))
        if (texture != null) m.set(TextureAttribute.createDiffuse(texture))
        if (emissive != null) m.set(ColorAttribute.createEmissive(emissive))
        return m
    }

    private fun steelMat(): Material = material("steel", 0.66f, 0.69f, 0.74f, metalTexture, null, 40f, 0.6f)
    private fun darkIronMat(): Material = material("darkIron", 0.17f, 0.17f, 0.19f, metalTexture, null, 30f, 0.45f)
    private fun rubberMat(): Material = material("rubber", 0.06f, 0.06f, 0.07f, null, null, 4f, 0.05f)
    private fun hazardMat(): Material = material("hazard", 1f, 1f, 1f, hazardTexture, null, 16f, 0.15f)
    private fun paintMat(id: String, r: Float, g: Float, b: Float): Material =
        material(id, r, g, b, metalTexture, null, 28f, 0.35f)

    private fun glowMat(id: String, r: Float, g: Float, b: Float, strength: Float): Material =
        material(id, r, g, b, null, Color(r * strength, g * strength, b * strength, 1f), 8f, 0f)

    private fun ModelBuilder.group(id: String, mat: Material, build: MeshPartBuilder.() -> Unit) {
        val p = part(id, GL20.GL_TRIANGLES, ATTRS, mat)
        p.build()
    }

    private fun finishModel(): Model {
        val m = modelBuilder.end()
        models.add(m)
        return m
    }

    private fun MeshPartBuilder.block(cx: Float, y0: Float, cz: Float, w: Float, h: Float, d: Float) {
        box(cx, y0 + h * 0.5f, cz, w, h, d)
    }

    private fun MeshPartBuilder.tiltBox(
        cx: Float, cy: Float, cz: Float,
        w: Float, h: Float, d: Float,
        axis: Vector3, degrees: Float
    ) {
        setVertexTransform(tmpMatrix.setToTranslation(cx, cy, cz).rotate(axis, degrees))
        box(w, h, d)
        setVertexTransform(null)
    }

    private fun MeshPartBuilder.cylY(cx: Float, y0: Float, cz: Float, diameter: Float, height: Float, divisions: Int = 24) {
        setVertexTransform(tmpMatrix.setToTranslation(cx, y0 + height * 0.5f, cz))
        cylinder(diameter, height, diameter, divisions)
        setVertexTransform(null)
    }

    private fun MeshPartBuilder.cylX(cx: Float, cy: Float, cz: Float, diameter: Float, length: Float, divisions: Int = 24) {
        setVertexTransform(tmpMatrix.setToTranslation(cx, cy, cz).rotate(Vector3.Z, 90f))
        cylinder(diameter, length, diameter, divisions)
        setVertexTransform(null)
    }

    private fun MeshPartBuilder.cylZ(cx: Float, cy: Float, cz: Float, diameter: Float, length: Float, divisions: Int = 24) {
        setVertexTransform(tmpMatrix.setToTranslation(cx, cy, cz).rotate(Vector3.X, 90f))
        cylinder(diameter, length, diameter, divisions)
        setVertexTransform(null)
    }

    private fun MeshPartBuilder.ball(cx: Float, cy: Float, cz: Float, diameter: Float) {
        setVertexTransform(tmpMatrix.setToTranslation(cx, cy, cz))
        sphere(diameter, diameter, diameter, 20, 14)
        setVertexTransform(null)
    }

    private fun buildFloorModel(): Model {
        val tileA = material("floorTileA", 0.92f, 0.94f, 0.98f, floorTileTexture, null, 14f, 0.2f)
        val tileB = material("floorTileB", 1.08f, 1.1f, 1.14f, floorTileTexture, null, 14f, 0.2f)
        val steel = steelMat()
        val hazard = hazardMat()
        val dark = darkIronMat()
        val n = GRID_SIZE

        modelBuilder.begin()
        modelBuilder.group("floorTilesA", tileA) {
            for (z in 0 until n) {
                for (x in 0 until n) {
                    if ((x + z) % 2 == 0) {
                        rect(
                            x.toFloat(), 0f, z.toFloat(),
                            x.toFloat(), 0f, z + 1f,
                            x + 1f, 0f, z + 1f,
                            x + 1f, 0f, z.toFloat(),
                            0f, 1f, 0f
                        )
                    }
                }
            }
        }
        modelBuilder.group("floorTilesB", tileB) {
            for (z in 0 until n) {
                for (x in 0 until n) {
                    if ((x + z) % 2 != 0) {
                        rect(
                            x.toFloat(), 0f, z.toFloat(),
                            x.toFloat(), 0f, z + 1f,
                            x + 1f, 0f, z + 1f,
                            x + 1f, 0f, z.toFloat(),
                            0f, 1f, 0f
                        )
                    }
                }
            }
        }
        val s = n.toFloat()
        val half = s * 0.5f
        modelBuilder.group("floorSlab", dark) {
            box(half, -0.3f, half, s, 0.5f, s)
        }
        modelBuilder.group("floorRim", steel) {
            box(half, -0.07f, -0.15f, s + 0.6f, 0.26f, 0.3f)
            box(half, -0.07f, s + 0.15f, s + 0.6f, 0.26f, 0.3f)
            box(-0.15f, -0.07f, half, 0.3f, 0.26f, s)
            box(s + 0.15f, -0.07f, half, 0.3f, 0.26f, s)
        }
        modelBuilder.group("floorCorners", hazard) {
            box(-0.15f, -0.05f, -0.15f, 0.5f, 0.3f, 0.5f)
            box(s + 0.15f, -0.05f, -0.15f, 0.5f, 0.3f, 0.5f)
            box(-0.15f, -0.05f, s + 0.15f, 0.5f, 0.3f, 0.5f)
            box(s + 0.15f, -0.05f, s + 0.15f, 0.5f, 0.3f, 0.5f)
        }
        return finishModel()
    }

    private fun buildConveyor(): Model {
        val steel = steelMat()
        val rubber = rubberMat()
        val chevron = glowMat("chevron", 1f, 0.82f, 0.1f, 0.55f)
        modelBuilder.begin()
        modelBuilder.group("frame", steel) {
            block(0f, 0f, 0f, 1f, 0.08f, 0.86f)
            block(0f, 0.08f, 0.4f, 1f, 0.14f, 0.1f)
            block(0f, 0.08f, -0.4f, 1f, 0.14f, 0.1f)
            cylZ(0.46f, 0.15f, 0f, 0.12f, 0.7f, 16)
            cylZ(-0.46f, 0.15f, 0f, 0.12f, 0.7f, 16)
        }
        modelBuilder.group("belt", rubber) {
            block(0f, 0.08f, 0f, 1f, 0.07f, 0.68f)
        }
        modelBuilder.group("chevrons", chevron) {
            for (x0 in floatArrayOf(-0.3f, 0f, 0.3f)) {
                tiltBox(x0, 0.162f, 0.1f, 0.3f, 0.014f, 0.05f, Vector3.Y, 45f)
                tiltBox(x0, 0.162f, -0.1f, 0.3f, 0.014f, 0.05f, Vector3.Y, -45f)
            }
        }
        return finishModel()
    }

    private fun MeshPartBuilder.portGuide(dx: Float, dz: Float) {
        if (dx != 0f) {
            val x = dx * 0.43f
            block(x, 0.2f, 0f, 0.14f, 0.07f, 0.34f)
            block(x, 0.2f, 0.18f, 0.14f, 0.12f, 0.03f)
            block(x, 0.2f, -0.18f, 0.14f, 0.12f, 0.03f)
        } else {
            val z = dz * 0.43f
            block(0f, 0.2f, z, 0.34f, 0.07f, 0.14f)
            block(0.18f, 0.2f, z, 0.03f, 0.12f, 0.14f)
            block(-0.18f, 0.2f, z, 0.03f, 0.12f, 0.14f)
        }
    }

    private fun buildJunction(merger: Boolean): Model {
        val hazard = hazardMat()
        val dark = darkIronMat()
        val steel = steelMat()
        val orange = glowMat("portOut", 1f, 0.5f, 0.1f, 0.4f)
        val cyan = glowMat("portIn", 0.2f, 0.7f, 1f, 0.4f)
        val arrow = glowMat("arrow", 0.95f, 0.95f, 0.95f, 0.7f)
        modelBuilder.begin()
        modelBuilder.group("housing", hazard) {
            block(0f, 0f, 0f, 0.9f, 0.26f, 0.9f)
        }
        modelBuilder.group("plate", dark) {
            block(0f, 0.26f, 0f, 0.62f, 0.03f, 0.62f)
            if (!merger) portGuide(-1f, 0f)
        }
        modelBuilder.group("hub", steel) {
            cylY(0f, 0.29f, 0f, 0.26f, 0.08f)
            if (!merger) cylY(0f, 0.29f, 0f, 0.1f, 0.12f)
        }
        modelBuilder.group("guideOut", orange) {
            if (merger) {
                portGuide(1f, 0f)
            } else {
                portGuide(1f, 0f)
                portGuide(0f, 1f)
                portGuide(0f, -1f)
            }
        }
        if (merger) {
            modelBuilder.group("guideIn", cyan) {
                portGuide(-1f, 0f)
                portGuide(0f, 1f)
                portGuide(0f, -1f)
            }
        }
        modelBuilder.group("arrow", arrow) {
            tiltBox(0.2f, 0.298f, 0.09f, 0.22f, 0.012f, 0.045f, Vector3.Y, 45f)
            tiltBox(0.2f, 0.298f, -0.09f, 0.22f, 0.012f, 0.045f, Vector3.Y, -45f)
        }
        return finishModel()
    }

    private fun buildStorage(r: Float, g: Float, b: Float, outputSide: Boolean): Model {
        val paint = paintMat("crate", r, g, b)
        val steel = steelMat()
        val dark = darkIronMat()
        val hazard = hazardMat()
        val lamp = glowMat("lamp", minOf(1f, r + 0.35f), minOf(1f, g + 0.35f), minOf(1f, b + 0.35f), 0.9f)
        val portSign = if (outputSide) 1f else -1f
        modelBuilder.begin()
        modelBuilder.group("hazardBand", hazard) {
            block(0f, 0.08f, 0f, 0.86f, 0.12f, 0.86f)
        }
        modelBuilder.group("base", dark) {
            block(0f, 0f, 0f, 0.94f, 0.08f, 0.94f)
            block(portSign * 0.43f, 0.4f, 0f, 0.05f, 0.26f, 0.32f)
        }
        modelBuilder.group("body", paint) {
            block(0f, 0.2f, 0f, 0.84f, 0.66f, 0.84f)
        }
        modelBuilder.group("frame", steel) {
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    block(sx * 0.43f, 0.08f, sz * 0.43f, 0.07f, 0.8f, 0.07f)
                }
            }
            block(0f, 0.86f, 0f, 0.9f, 0.06f, 0.9f)
            block(0f, 0.44f, 0f, 0.88f, 0.05f, 0.88f)
        }
        modelBuilder.group("lamp", lamp) {
            block(0f, 0.92f, 0f, 0.22f, 0.03f, 0.22f)
        }
        return finishModel()
    }

    private fun buildSmelter(): Model {
        val dark = darkIronMat()
        val steel = steelMat()
        val glow = glowMat("furnaceGlow", 1f, 0.45f, 0.05f, 1f)
        modelBuilder.begin()
        modelBuilder.group("ironBody", dark) {
            block(0f, 0f, 0f, 0.96f, 0.1f, 0.96f)
            block(0f, 0.1f, 0f, 0.9f, 0.5f, 0.9f)
            cylY(0f, 0.6f, 0f, 0.68f, 0.2f)
            cylY(-0.28f, 0.6f, -0.28f, 0.18f, 0.42f)
        }
        modelBuilder.group("armor", steel) {
            block(0f, 0.1f, 0f, 0.93f, 0.05f, 0.93f)
            block(0f, 0.55f, 0f, 0.93f, 0.05f, 0.93f)
            cylY(-0.28f, 1.02f, -0.28f, 0.24f, 0.04f)
            block(0.455f, 0.16f, 0f, 0.03f, 0.3f, 0.5f)
        }
        modelBuilder.group("core", glow) {
            cylY(0f, 0.62f, 0f, 0.5f, 0.21f)
            block(0.46f, 0.21f, 0f, 0.04f, 0.2f, 0.4f)
        }
        return finishModel()
    }

    private fun buildMolding(): Model {
        val dark = darkIronMat()
        val frame = paintMat("pressFrame", 0.2f, 0.45f, 0.75f)
        val steel = steelMat()
        val die = material("hotDie", 0.9f, 0.4f, 0.1f, null, Color(0.3f, 0.12f, 0.02f, 1f), 12f, 0.2f)
        modelBuilder.begin()
        modelBuilder.group("base", dark) {
            block(0f, 0f, 0f, 0.96f, 0.1f, 0.96f)
            cylY(0f, 1.02f, 0f, 0.22f, 0.1f)
        }
        modelBuilder.group("hFrame", frame) {
            block(0f, 0.1f, 0.36f, 0.14f, 0.92f, 0.14f)
            block(0f, 0.1f, -0.36f, 0.14f, 0.92f, 0.14f)
            block(0f, 0.88f, 0f, 0.34f, 0.14f, 0.9f)
            block(0f, 0.42f, 0f, 0.26f, 0.1f, 0.78f)
        }
        modelBuilder.group("steelParts", steel) {
            cylY(0f, 0.52f, 0f, 0.16f, 0.36f)
            block(0f, 0.28f, 0f, 0.42f, 0.14f, 0.42f)
        }
        modelBuilder.group("lowerDie", die) {
            block(0f, 0.1f, 0f, 0.5f, 0.14f, 0.5f)
        }
        return finishModel()
    }

    private fun buildAssembler(): Model {
        val dark = darkIronMat()
        val steel = steelMat()
        val frame = paintMat("gantry", 0.78f, 0.8f, 0.84f)
        val arm = paintMat("arm", 0.62f, 0.38f, 0.95f)
        val lamp = glowMat("statusLamp", 0.3f, 1f, 0.5f, 1f)
        val work = glowMat("workpiece", 1f, 0.7f, 0.2f, 0.5f)
        modelBuilder.begin()
        modelBuilder.group("base", dark) {
            block(0f, 0f, 0f, 0.96f, 0.08f, 0.96f)
            block(0f, 0.08f, 0f, 0.6f, 0.1f, 0.6f)
        }
        modelBuilder.group("steelParts", steel) {
            block(0f, 0.18f, 0f, 0.64f, 0.02f, 0.64f)
            block(0f, 0.86f, 0f, 0.07f, 0.06f, 0.84f)
            cylY(0.246f, 0.25f, 0.1f, 0.06f, 0.07f, 16)
        }
        modelBuilder.group("gantry", frame) {
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    block(sx * 0.42f, 0.08f, sz * 0.42f, 0.07f, 0.82f, 0.07f)
                }
            }
            block(0f, 0.86f, 0.42f, 0.91f, 0.06f, 0.07f)
            block(0f, 0.86f, -0.42f, 0.91f, 0.06f, 0.07f)
            block(0.42f, 0.86f, 0f, 0.07f, 0.06f, 0.77f)
            block(-0.42f, 0.86f, 0f, 0.07f, 0.06f, 0.77f)
        }
        modelBuilder.group("arm", arm) {
            block(0f, 0.72f, 0.1f, 0.16f, 0.14f, 0.16f)
            block(0f, 0.46f, 0.1f, 0.07f, 0.26f, 0.07f)
            ball(0f, 0.46f, 0.1f, 0.12f)
            tiltBox(0.123f, 0.374f, 0.1f, 0.3f, 0.06f, 0.06f, Vector3.Z, -35f)
        }
        modelBuilder.group("workpiece", work) {
            block(0.246f, 0.2f, 0.1f, 0.1f, 0.05f, 0.1f)
        }
        modelBuilder.group("lamp", lamp) {
            ball(0.42f, 0.95f, 0.42f, 0.08f)
        }
        return finishModel()
    }

    private fun buildQcStation(): Model {
        val steel = steelMat()
        val rubber = rubberMat()
        val arch = material("scannerArch", 0.86f, 0.89f, 0.93f, null, null, 60f, 0.8f)
        val beam = glowMat("inspectBeam", 0.1f, 0.9f, 1f, 1f)
        val glass = material("scannerGlass", 0.05f, 0.1f, 0.15f, null, Color(0f, 0.2f, 0.28f, 1f), 80f, 0.9f)
        modelBuilder.begin()
        modelBuilder.group("base", steel) {
            block(0f, 0f, 0f, 1f, 0.08f, 0.86f)
        }
        modelBuilder.group("belt", rubber) {
            block(0f, 0.08f, 0f, 1f, 0.06f, 0.6f)
        }
        modelBuilder.group("arch", arch) {
            block(0f, 0.08f, 0.4f, 0.22f, 0.74f, 0.1f)
            block(0f, 0.08f, -0.4f, 0.22f, 0.74f, 0.1f)
            block(0f, 0.82f, 0f, 0.24f, 0.14f, 0.9f)
        }
        modelBuilder.group("beam", beam) {
            block(0f, 0.68f, 0f, 0.05f, 0.04f, 0.72f)
            block(0f, 0.2f, 0.34f, 0.06f, 0.5f, 0.02f)
            block(0f, 0.2f, -0.34f, 0.06f, 0.5f, 0.02f)
        }
        modelBuilder.group("dome", glass) {
            ball(0f, 0.98f, 0f, 0.16f)
        }
        return finishModel()
    }

    private fun buildGenerator(): Model {
        val dark = darkIronMat()
        val housing = material("turbineHousing", 0.3f, 0.33f, 0.38f, metalTexture, null, 50f, 0.6f)
        val copper = material("copperCoil", 0.85f, 0.45f, 0.2f, null, null, 60f, 0.9f)
        val light = glowMat("powerLamp", 1f, 0.9f, 0.2f, 1f)
        modelBuilder.begin()
        modelBuilder.group("base", dark) {
            block(0f, 0f, 0f, 0.96f, 0.12f, 0.96f)
            block(0.2f, 0.12f, 0f, 0.14f, 0.12f, 0.5f)
            block(-0.2f, 0.12f, 0f, 0.14f, 0.12f, 0.5f)
            block(0f, 0.87f, 0f, 0.3f, 0.1f, 0.3f)
        }
        modelBuilder.group("turbine", housing) {
            cylX(0f, 0.5f, 0f, 0.66f, 0.74f, 28)
            cylX(0.39f, 0.5f, 0f, 0.5f, 0.04f, 28)
            cylX(-0.39f, 0.5f, 0f, 0.5f, 0.04f, 28)
            cylX(0.43f, 0.5f, 0f, 0.2f, 0.04f, 20)
        }
        modelBuilder.group("coils", copper) {
            cylX(-0.24f, 0.5f, 0f, 0.74f, 0.1f, 28)
            cylX(0f, 0.5f, 0f, 0.74f, 0.1f, 28)
            cylX(0.24f, 0.5f, 0f, 0.74f, 0.1f, 28)
        }
        modelBuilder.group("lamp", light) {
            block(0f, 0.97f, 0f, 0.12f, 0.02f, 0.12f)
        }
        return finishModel()
    }

    private fun buildPowerPole(): Model {
        val steel = steelMat()
        val dark = darkIronMat()
        val ceramic = material("insulator", 0.9f, 0.95f, 1f, null, Color(0.15f, 0.3f, 0.4f, 1f), 80f, 0.9f)
        modelBuilder.begin()
        modelBuilder.group("base", dark) {
            block(0f, 0f, 0f, 0.4f, 0.08f, 0.4f)
            block(0f, 1.15f, 0f, 0.6f, 0.04f, 0.04f)
            cylY(0f, 1.28f, 0f, 0.06f, 0.1f, 12)
        }
        modelBuilder.group("lattice", steel) {
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    block(sx * 0.12f, 0.08f, sz * 0.12f, 0.04f, 1.2f, 0.04f)
                }
            }
            for (k in 0..4) {
                val y = 0.08f + 0.3f * k
                block(0f, y, 0.12f, 0.28f, 0.025f, 0.025f)
                block(0f, y, -0.12f, 0.28f, 0.025f, 0.025f)
                block(0.12f, y, 0f, 0.025f, 0.025f, 0.28f)
                block(-0.12f, y, 0f, 0.025f, 0.025f, 0.28f)
            }
            for (k in 0 until 4) {
                val yMid = 0.08f + 0.3f * k + 0.15f
                val sign = if (k % 2 == 0) 1f else -1f
                val angle = 51.3f * sign
                tiltBox(0f, yMid, 0.12f, 0.384f, 0.02f, 0.02f, Vector3.Z, angle)
                tiltBox(0f, yMid, -0.12f, 0.384f, 0.02f, 0.02f, Vector3.Z, -angle)
                tiltBox(0.12f, yMid, 0f, 0.02f, 0.02f, 0.384f, Vector3.X, angle)
                tiltBox(-0.12f, yMid, 0f, 0.02f, 0.02f, 0.384f, Vector3.X, -angle)
            }
        }
        modelBuilder.group("insulator", ceramic) {
            ball(0f, 1.42f, 0f, 0.2f)
        }
        return finishModel()
    }

    private fun buildItemModel(color: Color, cylinder: Boolean): Model {
        val mat = material(
            "item",
            color.r, color.g, color.b,
            null,
            Color(color.r * 0.2f, color.g * 0.2f, color.b * 0.2f, 1f),
            32f, 0.5f
        )
        modelBuilder.begin()
        modelBuilder.group("item", mat) {
            if (cylinder) {
                cylinder(0.22f, 0.2f, 0.22f, 16)
            } else {
                box(0f, 0f, 0f, 0.22f, 0.22f, 0.22f)
            }
        }
        return finishModel()
    }

    private fun buildHalo(status: StatusHalo): Model {
        val c = when (status) {
            StatusHalo.BALANCED_GREEN -> Color(0.2f, 1f, 0.4f, 1f)
            StatusHalo.STARVED_YELLOW -> Color(1f, 0.85f, 0.1f, 1f)
            StatusHalo.BOTTLENECK_RED -> Color(1f, 0.18f, 0.15f, 1f)
            StatusHalo.NO_POWER_GRAY -> Color(0.55f, 0.58f, 0.62f, 1f)
        }
        val ring = glowMat("halo_" + status.name, c.r, c.g, c.b, 0.9f)
        modelBuilder.begin()
        modelBuilder.group("ring", ring) {
            val segments = 28
            val radius = 0.34f
            val segLen = (2f * MathUtils.PI * radius / segments) * 1.1f
            for (i in 0 until segments) {
                val a = i * 360f / segments
                val x = radius * MathUtils.cosDeg(a)
                val z = radius * MathUtils.sinDeg(a)
                tiltBox(x, 0f, z, segLen, 0.045f, 0.06f, Vector3.Y, -(a + 90f))
            }
            ball(0f, 0f, 0f, 0.12f)
        }
        return finishModel()
    }
}
