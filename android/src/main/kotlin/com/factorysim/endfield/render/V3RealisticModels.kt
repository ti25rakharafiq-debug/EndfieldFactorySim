package com.factorysim.endfield.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import kotlin.math.cos
import kotlin.math.sin

class V3RealisticModels(private val baseFactory: ProceduralModelFactory) : Disposable {

    private val andonModels: MutableMap<AndonState, Model> = HashMap()
    private var wastePipeModel: Model? = null
    private var capacitorModel: Model? = null

    private val lamps: MutableMap<GridCoord, LampEntry> = HashMap()
    private val seenCoords: MutableSet<GridCoord> = HashSet()

    fun getAndonLampModel(state: AndonState): Model =
        andonModels.getOrPut(state) { buildAndonTower(state) }

    fun getWastePipeModel(): Model {
        var m = wastePipeModel
        if (m == null) {
            m = buildWastePipe()
            wastePipeModel = m
        }
        return m
    }

    fun getCapacitorPropModel(): Model {
        var m = capacitorModel
        if (m == null) {
            m = buildCapacitorBank()
            capacitorModel = m
        }
        return m
    }

    fun renderAndonTowers(batch: ModelBatch, env: Environment, grid: FactoryGrid, time: Float) {
        seenCoords.clear()
        val machines = grid.getAllMachines()
        for (machine in machines) {
            if (machine.type.isLogistics) continue
            val coord = machine.coord
            seenCoords.add(coord)

            val state: AndonState = V3RuntimeState.andonByCoord[coord]
                ?: when {
                    V3RuntimeState.workers[coord]?.isBroken == true -> AndonState.BROKEN_RED
                    !machine.isPowered -> AndonState.NO_POWER_GRAY
                    else -> AndonState.RUNNING_GREEN
                }

            var entry = lamps[coord]
            if (entry == null || entry.state != state) {
                entry = LampEntry(state, ModelInstance(getAndonLampModel(state)))
                lamps[coord] = entry
            }

            val phase = coord.x * 0.37f + coord.z * 0.61f
            applyGlow(entry, pulseFactor(state, time, phase))

            val center = coord.toWorldCenter(grid.tileSize)
            val topY = baseFactory.getMachineHeight(machine.type)
            entry.instance.transform.setToTranslation(
                center.first + TOWER_OFFSET,
                topY,
                center.second - TOWER_OFFSET
            )
            batch.render(entry.instance, env)
        }

        val it = lamps.entries.iterator()
        while (it.hasNext()) {
            if (!seenCoords.contains(it.next().key)) it.remove()
        }
    }

    override fun dispose() {
        for (m in andonModels.values) m.dispose()
        andonModels.clear()
        wastePipeModel?.dispose()
        wastePipeModel = null
        capacitorModel?.dispose()
        capacitorModel = null
        lamps.clear()
        seenCoords.clear()
    }

    private class LampEntry(val state: AndonState, val instance: ModelInstance) {
        val glow: Material? = instance.getMaterial(GLOW_ID)
    }

    private fun smoothstep(s: Float): Float = s * s * (3f - 2f * s)

    private fun pulseFactor(state: AndonState, time: Float, phase: Float): Float = when (state) {
        AndonState.RUNNING_GREEN -> 1f
        AndonState.WARNING_YELLOW -> {
            val s = 0.5f + 0.5f * sin(TWO_PI * 0.8f * time + phase)
            0.25f + 0.75f * smoothstep(s)
        }
        AndonState.BROKEN_RED -> {
            val s = 0.5f + 0.5f * sin(TWO_PI * 1.8f * time + phase)
            0.10f + 0.90f * smoothstep(s)
        }
        AndonState.NO_POWER_GRAY -> 0.6f
    }

    private fun applyGlow(entry: LampEntry, f: Float) {
        val glow = entry.glow ?: return
        val e = Palette.emissive(entry.state)
        val d = Palette.diffuse(entry.state)
        (glow.get(ColorAttribute.Emissive) as? ColorAttribute)?.color?.set(e.r * f, e.g * f, e.b * f, 1f)
        val k = 0.6f + 0.4f * f
        (glow.get(ColorAttribute.Diffuse) as? ColorAttribute)?.color?.set(d.r * k, d.g * k, d.b * k, 1f)
    }

    private fun buildAndonTower(state: AndonState): Model {
        val mb = ModelBuilder()
        mb.begin()

        val steelDark = pbr("andon_steel_dark", Color(0.20f, 0.22f, 0.25f, 1f), 0.75f, 48f)
        val steelLight = pbr("andon_steel_light", Color(0.62f, 0.65f, 0.69f, 1f), 0.95f, 72f)
        val rubber = pbr("andon_rubber", Color(0.07f, 0.07f, 0.08f, 1f), 0.15f, 8f)
        val safetyYellow = pbr("andon_safety_yellow", Color(0.98f, 0.78f, 0.04f, 1f), 0.35f, 24f)
        val safetyBlack = pbr("andon_safety_black", Color(0.05f, 0.05f, 0.05f, 1f), 0.2f, 12f)
        val glow = pbr(
            GLOW_ID, Palette.diffuse(state), 1.0f, 96f, Palette.emissive(state)
        )

        var p = mb.part("andon_base", GL20.GL_TRIANGLES, ATTR, steelDark)
        p.boxAt(0f, 0.02f, 0f, 0.26f, 0.04f, 0.26f)
        for (sx in intArrayOf(-1, 1)) {
            for (sz in intArrayOf(-1, 1)) {
                p.cylAt(sx * 0.095f, 0.052f, sz * 0.095f, 0.04f, 0.025f, 6, AXIS_Y)
            }
        }

        p = mb.part("andon_pole", GL20.GL_TRIANGLES, ATTR, steelLight)
        p.cylAt(0f, 0.37f, 0f, 0.05f, 0.66f, 20, AXIS_Y)
        p.cylAt(0f, 0.075f, 0f, 0.078f, 0.04f, 20, AXIS_Y)

        p = mb.part("andon_band_yellow", GL20.GL_TRIANGLES, ATTR, safetyYellow)
        p.cylAt(0f, 0.20f, 0f, 0.058f, 0.05f, 20, AXIS_Y)
        p.cylAt(0f, 0.32f, 0f, 0.058f, 0.05f, 20, AXIS_Y)
        p.cylAt(0f, 0.44f, 0f, 0.058f, 0.05f, 20, AXIS_Y)
        p = mb.part("andon_band_black", GL20.GL_TRIANGLES, ATTR, safetyBlack)
        p.cylAt(0f, 0.26f, 0f, 0.058f, 0.05f, 20, AXIS_Y)
        p.cylAt(0f, 0.38f, 0f, 0.058f, 0.05f, 20, AXIS_Y)

        p = mb.part("andon_junction", GL20.GL_TRIANGLES, ATTR, steelDark)
        p.boxAt(0f, 0.14f, 0.055f, 0.07f, 0.09f, 0.05f)

        p = mb.part("andon_housing", GL20.GL_TRIANGLES, ATTR, rubber)
        p.cylAt(0f, 0.72f, 0f, 0.15f, 0.04f, 24, AXIS_Y)
        p.cylAt(0f, 0.91f, 0f, 0.11f, 0.03f, 24, AXIS_Y)

        p = mb.part("andon_lens", GL20.GL_TRIANGLES, ATTR, glow)
        p.cylAt(0f, 0.755f, 0f, 0.135f, 0.03f, 24, AXIS_Y)
        p.cylAt(0f, 0.785f, 0f, 0.150f, 0.03f, 24, AXIS_Y)
        p.cylAt(0f, 0.815f, 0f, 0.135f, 0.03f, 24, AXIS_Y)
        p.cylAt(0f, 0.845f, 0f, 0.150f, 0.03f, 24, AXIS_Y)
        p.sphereAt(0f, 0.855f, 0f, 0.12f, 0.10f, 0.12f, 20, 12)

        return mb.end()
    }

    private fun buildWastePipe(): Model {
        val mb = ModelBuilder()
        mb.begin()

        val pipeMat = pbr("pipe_body", Color(0.30f, 0.36f, 0.32f, 1f), 0.45f, 28f)
        val flangeMat = pbr("pipe_flange", Color(0.22f, 0.24f, 0.26f, 1f), 0.70f, 48f)
        val bandMat = pbr("pipe_band", Color(0.82f, 0.58f, 0.08f, 1f), 0.30f, 16f)
        val valveMat = pbr("pipe_valve", Color(0.78f, 0.10f, 0.08f, 1f), 0.50f, 30f)
        val bracketMat = pbr("pipe_bracket", Color(0.16f, 0.17f, 0.19f, 1f), 0.40f, 20f)

        val py = 0.22f

        var p = mb.part("pipe_main", GL20.GL_TRIANGLES, ATTR, pipeMat)
        p.cylAt(0f, py, 0f, 0.26f, 1.0f, 24, AXIS_X)
        p.cylAt(0f, py + 0.20f, 0f, 0.13f, 0.22f, 20, AXIS_Y)

        p = mb.part("pipe_flanges", GL20.GL_TRIANGLES, ATTR, flangeMat)
        for (side in intArrayOf(-1, 1)) {
            val fx = side * 0.44f
            p.cylAt(fx, py, 0f, 0.36f, 0.06f, 24, AXIS_X)
            for (k in 0 until 6) {
                val a = k * (TWO_PI / 6f)
                p.cylAt(fx, py + 0.15f * sin(a), 0.15f * cos(a), 0.035f, 0.09f, 6, AXIS_X)
            }
        }
        p.cylAt(0f, py + 0.30f, 0f, 0.18f, 0.03f, 20, AXIS_Y)

        p = mb.part("pipe_bands", GL20.GL_TRIANGLES, ATTR, bandMat)
        p.cylAt(-0.20f, py, 0f, 0.275f, 0.07f, 24, AXIS_X)
        p.cylAt(0.20f, py, 0f, 0.275f, 0.07f, 24, AXIS_X)

        p = mb.part("pipe_valve", GL20.GL_TRIANGLES, ATTR, valveMat)
        p.cylAt(0f, py + 0.38f, 0f, 0.02f, 0.06f, 8, AXIS_Y)
        p.cylAt(0f, py + 0.355f, 0f, 0.16f, 0.02f, 20, AXIS_Y)
        p.boxAt(0f, py + 0.37f, 0f, 0.17f, 0.014f, 0.02f)
        p.boxAt(0f, py + 0.37f, 0f, 0.02f, 0.014f, 0.17f)

        p = mb.part("pipe_brackets", GL20.GL_TRIANGLES, ATTR, bracketMat)
        p.boxAt(-0.24f, 0.045f, 0f, 0.10f, 0.09f, 0.24f)
        p.boxAt(0.24f, 0.045f, 0f, 0.10f, 0.09f, 0.24f)

        return mb.end()
    }

    private fun buildCapacitorBank(): Model {
        val mb = ModelBuilder()
        mb.begin()

        val plinth = pbr("cap_plinth", Color(0.14f, 0.15f, 0.17f, 1f), 0.35f, 16f)
        val aluminium = pbr("cap_can", Color(0.76f, 0.78f, 0.81f, 1f), 0.95f, 80f)
        val sleeve = pbr("cap_sleeve", Color(0.10f, 0.25f, 0.65f, 1f), 0.45f, 32f)
        val copper = pbr("cap_copper", Color(0.72f, 0.45f, 0.20f, 1f), 0.90f, 64f)
        val darkCap = pbr("cap_top", Color(0.10f, 0.10f, 0.11f, 1f), 0.30f, 16f)
        val housing = pbr("filter_housing", Color(0.28f, 0.31f, 0.34f, 1f), 0.60f, 36f)
        val louver = pbr("filter_louver", Color(0.10f, 0.11f, 0.12f, 1f), 0.30f, 14f)
        val warning = pbr("cap_warning", Color(0.98f, 0.78f, 0.04f, 1f), 0.35f, 24f)
        val led = pbr("filter_led", Color(0.08f, 0.75f, 0.22f, 1f), 1.0f, 96f, Color(0.10f, 0.95f, 0.30f, 1f))

        var p = mb.part("cap_plinth", GL20.GL_TRIANGLES, ATTR, plinth)
        p.boxAt(0f, 0.025f, 0f, 0.92f, 0.05f, 0.92f)

        val colsX = floatArrayOf(-0.28f, 0f, 0.28f)
        val rowsZ = floatArrayOf(-0.30f, -0.02f)

        p = mb.part("cap_cans", GL20.GL_TRIANGLES, ATTR, aluminium)
        for (rz in rowsZ) for (cx in colsX) p.cylAt(cx, 0.26f, rz, 0.24f, 0.42f, 24, AXIS_Y)

        p = mb.part("cap_sleeves", GL20.GL_TRIANGLES, ATTR, sleeve)
        for (rz in rowsZ) for (cx in colsX) p.cylAt(cx, 0.24f, rz, 0.246f, 0.26f, 24, AXIS_Y)

        p = mb.part("cap_tops", GL20.GL_TRIANGLES, ATTR, darkCap)
        for (rz in rowsZ) for (cx in colsX) p.cylAt(cx, 0.472f, rz, 0.20f, 0.012f, 20, AXIS_Y)

        p = mb.part("cap_terminals", GL20.GL_TRIANGLES, ATTR, copper)
        for (rz in rowsZ) {
            for (cx in colsX) {
                p.cylAt(cx - 0.06f, 0.495f, rz, 0.05f, 0.05f, 10, AXIS_Y)
                p.cylAt(cx + 0.06f, 0.495f, rz, 0.05f, 0.05f, 10, AXIS_Y)
            }
            p.boxAt(0f, 0.525f, rz, 0.68f, 0.012f, 0.025f)
        }

        p = mb.part("filter_housing", GL20.GL_TRIANGLES, ATTR, housing)
        p.boxAt(0f, 0.20f, 0.30f, 0.80f, 0.30f, 0.22f)

        p = mb.part("filter_louvers", GL20.GL_TRIANGLES, ATTR, louver)
        for (i in 0 until 5) p.boxAt(-0.05f, 0.11f + i * 0.055f, 0.415f, 0.60f, 0.012f, 0.012f)

        p = mb.part("cap_warning", GL20.GL_TRIANGLES, ATTR, warning)
        p.boxAt(0.31f, 0.24f, 0.413f, 0.12f, 0.12f, 0.006f)

        p = mb.part("filter_led", GL20.GL_TRIANGLES, ATTR, led)
        p.sphereAt(0.32f, 0.37f, 0.30f, 0.05f, 0.05f, 0.05f, 10, 8)

        return mb.end()
    }

    private fun pbr(id: String, base: Color, specular: Float, shininess: Float, emissive: Color? = null): Material {
        val m = Material(id)
        m.set(ColorAttribute.createDiffuse(base))
        m.set(ColorAttribute.createSpecular(specular, specular, specular, 1f))
        m.set(FloatAttribute.createShininess(shininess))
        if (emissive != null) m.set(ColorAttribute.createEmissive(emissive))
        return m
    }

    private object Palette {
        private val diffGreen = Color(0.08f, 0.75f, 0.22f, 1f)
        private val diffYellow = Color(0.95f, 0.72f, 0.05f, 1f)
        private val diffRed = Color(0.85f, 0.06f, 0.05f, 1f)
        private val diffGray = Color(0.32f, 0.34f, 0.37f, 1f)

        private val emiGreen = Color(0.10f, 0.95f, 0.30f, 1f)
        private val emiYellow = Color(1.00f, 0.80f, 0.08f, 1f)
        private val emiRed = Color(1.00f, 0.12f, 0.08f, 1f)
        private val emiGray = Color(0.04f, 0.04f, 0.05f, 1f)

        fun diffuse(state: AndonState): Color = when (state) {
            AndonState.RUNNING_GREEN -> diffGreen
            AndonState.WARNING_YELLOW -> diffYellow
            AndonState.BROKEN_RED -> diffRed
            AndonState.NO_POWER_GRAY -> diffGray
        }

        fun emissive(state: AndonState): Color = when (state) {
            AndonState.RUNNING_GREEN -> emiGreen
            AndonState.WARNING_YELLOW -> emiYellow
            AndonState.BROKEN_RED -> emiRed
            AndonState.NO_POWER_GRAY -> emiGray
        }
    }

    companion object {
        private const val GLOW_ID = "lens_glow"
        private const val TWO_PI = 6.2831855f
        private const val TOWER_OFFSET = 0.32f
        private const val AXIS_Y = 0
        private const val AXIS_X = 1
        private const val AXIS_Z = 2

        private val ATTR: Long =
            (Usage.Position or Usage.Normal or Usage.TextureCoordinates).toLong()

        private val tmpM = Matrix4()

        private fun MeshPartBuilder.boxAt(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float) {
            setVertexTransform(tmpM.setToTranslation(x, y, z))
            box(w, h, d)
            setVertexTransform(null)
        }

        private fun MeshPartBuilder.cylAt(
            x: Float, y: Float, z: Float, dia: Float, length: Float, divisions: Int, axis: Int
        ) {
            tmpM.setToTranslation(x, y, z)
            when (axis) {
                AXIS_X -> tmpM.rotate(Vector3.Z, 90f)
                AXIS_Z -> tmpM.rotate(Vector3.X, 90f)
                else -> {}
            }
            setVertexTransform(tmpM)
            cylinder(dia, length, dia, divisions)
            setVertexTransform(null)
        }

        private fun MeshPartBuilder.sphereAt(
            x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, divU: Int, divV: Int
        ) {
            setVertexTransform(tmpM.setToTranslation(x, y, z))
            sphere(w, h, d, divU, divV)
            setVertexTransform(null)
        }
    }
}
