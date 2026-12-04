package com.factorysim.endfield.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.WorkerType
import net.mgsx.gltf.scene3d.attributes.PBRColorAttribute
import net.mgsx.gltf.scene3d.attributes.PBRFloatAttribute
import net.mgsx.gltf.scene3d.attributes.PBRTextureAttribute
import kotlin.math.sin

/**
 * Converts a classic libGDX material set (Diffuse/Specular/Shininess) into the attributes the
 * gdx-gltf PBR shader reads (base colour, metallic, roughness). Works on the ModelInstance's own
 * material copies, so the shared ProceduralModelFactory models are never modified.
 */
internal fun pbrify(instance: ModelInstance) {
    for (m in instance.materials) {
        if (!m.has(PBRColorAttribute.BaseColorFactor)) {
            val diffuse = (m.get(ColorAttribute.Diffuse) as? ColorAttribute)?.color
            m.set(PBRColorAttribute.createBaseColorFactor(if (diffuse != null) Color(diffuse) else Color(Color.WHITE)))
        }
        if (!m.has(PBRTextureAttribute.BaseColorTexture)) {
            val tex = (m.get(TextureAttribute.Diffuse) as? TextureAttribute)?.textureDescription?.texture
            if (tex != null) m.set(PBRTextureAttribute(PBRTextureAttribute.BaseColorTexture, tex))
        }
        if (!m.has(PBRFloatAttribute.Metallic) && !m.has(PBRFloatAttribute.Roughness)) {
            val spec = (m.get(ColorAttribute.Specular) as? ColorAttribute)?.color?.r ?: 0.3f
            val shin = (m.get(FloatAttribute.Shininess) as? FloatAttribute)?.value ?: 16f
            val metallic = ((spec - 0.55f) * 2.2f).coerceIn(0f, 1f)
            val roughness = (1f - shin / 110f).coerceIn(0.18f, 0.95f)
            m.set(PBRFloatAttribute.createMetallic(metallic))
            m.set(PBRFloatAttribute.createRoughness(roughness))
        }
    }
}

/** Shared Andon lens colours (diffuse + emissive) for Green / Yellow / Red / Gray. */
object AndonPalette {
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

/**
 * A 3D worker (human operator or 6-axis robot arm) with cached skeleton nodes and a small
 * procedural idle / working animation. Feet rest on y = 0 of the instance's local space.
 */
class WorkerRig internal constructor(val type: WorkerType, val instance: ModelInstance) {

    private val armR: Node? = instance.getNode("arm_r", true)
    private val armL: Node? = instance.getNode("arm_l", true)
    private val head: Node? = instance.getNode("head", true)

    private val turret: Node? = instance.getNode("turret", true)
    private val arm1: Node? = instance.getNode("arm1", true)
    private val arm2: Node? = instance.getNode("arm2", true)
    private val grip: Node? = instance.getNode("grip", true)

    private val qYaw = Quaternion()
    private val q1 = Quaternion()
    private val q2 = Quaternion()
    private val qTmp = Quaternion()
    private val vTmp = Vector3()

    fun animate(time: Float, working: Boolean, fatigued: Boolean, broken: Boolean) {
        if (type == WorkerType.HUMAN) animateHuman(time, working, fatigued, broken)
        else animateRobot(time, working, fatigued, broken)
        instance.calculateTransforms()
    }

    private fun animateHuman(t: Float, working: Boolean, fatigued: Boolean, broken: Boolean) {
        val speed = if (fatigued) 3.2f else 5.2f
        val breathe = sin(t * 1.6f)
        val reachR: Float
        val reachL: Float
        var nod: Float
        when {
            broken -> { reachR = 4f; reachL = 4f; nod = 22f }
            working -> {
                reachR = -52f + sin(t * speed) * (if (fatigued) 10f else 18f)
                reachL = -40f + sin(t * speed + MathUtils.PI) * (if (fatigued) 8f else 14f)
                nod = 8f + sin(t * 2f) * 3f
            }
            else -> {
                reachR = 3f + breathe * 2f
                reachL = 3f - breathe * 2f
                nod = 2f + breathe * 1.5f
            }
        }
        if (fatigued && !broken) nod += 14f
        armR?.rotation?.setFromAxis(Vector3.X, reachR)
        armL?.rotation?.setFromAxis(Vector3.X, reachL)
        head?.let {
            it.rotation.setFromAxis(Vector3.X, nod)
            it.translation.set(0f, 0.40f + breathe * 0.002f, 0f)
        }
    }

    private fun animateRobot(t: Float, working: Boolean, fatigued: Boolean, broken: Boolean) {
        val k = if (fatigued) 0.6f else 1f
        val yaw: Float
        val a1: Float
        val a2: Float
        val a3: Float
        when {
            broken -> { yaw = 0f; a1 = 38f; a2 = -78f; a3 = 12f }
            working -> {
                yaw = sin(t * 0.9f * k) * 38f
                a1 = 22f + sin(t * 1.7f * k) * 18f
                a2 = -38f + sin(t * 2.3f * k + 1f) * 24f
                a3 = sin(t * 3.1f * k) * 22f
            }
            else -> {
                yaw = sin(t * 0.25f) * 8f
                a1 = 6f + sin(t * 0.6f) * 2f
                a2 = -12f + sin(t * 0.7f) * 3f
                a3 = 0f
            }
        }
        qYaw.setFromAxis(Vector3.Y, yaw)
        turret?.rotation?.set(qYaw)

        q1.set(qYaw).mul(qTmp.setFromAxis(Vector3.X, a1))
        arm1?.rotation?.set(q1)

        vTmp.set(0f, V3RealisticModels.ARM1_LEN, 0f)
        q1.transform(vTmp)
        vTmp.add(V3RealisticModels.PIVOT_ARM1)
        arm2?.translation?.set(vTmp)
        q2.set(q1).mul(qTmp.setFromAxis(Vector3.X, a2))
        arm2?.rotation?.set(q2)

        vTmp.set(0f, V3RealisticModels.ARM2_LEN, 0f)
        q2.transform(vTmp)
        vTmp.add(arm2?.translation ?: Vector3.Zero)
        grip?.translation?.set(vTmp)
        q2.mul(qTmp.setFromAxis(Vector3.X, a3))
        grip?.rotation?.set(q2)
    }
}

class V3RealisticModels(private val baseFactory: ProceduralModelFactory) : Disposable {

    private val andonModels: MutableMap<AndonState, Model> = HashMap()
    private var humanModel: Model? = null
    private var robotModel: Model? = null
    private var wastePipeModel: Model? = null
    private var capacitorModel: Model? = null

    /** Compact floor-mounted status beacon (height ~0.26). NO tower, NO pole, NO halo ring. */
    fun getGroundAndonModel(state: AndonState): Model =
        andonModels.getOrPut(state) { buildGroundAndon(state) }

    /** Kept only as an alias for older callers: always returns the compact ground beacon. */
    fun getAndonLampModel(state: AndonState): Model = getGroundAndonModel(state)

    /** No-op: overhead Andon towers were removed in V4. */
    @Deprecated("Overhead Andon towers were removed in V4; the renderer draws ground beacons itself.")
    @Suppress("UNUSED_PARAMETER")
    fun renderAndonTowers(vararg ignored: Any?) { /* intentionally empty */ }

    fun createWorkerRig(type: WorkerType): WorkerRig {
        val model = when (type) {
            WorkerType.HUMAN -> humanModel ?: buildWorkerHuman().also { humanModel = it }
            WorkerType.ROBOT -> robotModel ?: buildWorkerRobot().also { robotModel = it }
        }
        val instance = ModelInstance(model)
        pbrify(instance)
        return WorkerRig(type, instance)
    }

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

    override fun dispose() {
        for (m in andonModels.values) m.dispose()
        andonModels.clear()
        humanModel?.dispose(); humanModel = null
        robotModel?.dispose(); robotModel = null
        wastePipeModel?.dispose(); wastePipeModel = null
        capacitorModel?.dispose(); capacitorModel = null
    }

    // ------------------------------------------------------------------ ground Andon beacon

    private fun buildGroundAndon(state: AndonState): Model {
        val mb = ModelBuilder()
        mb.begin()

        val steelDark = pbr("andon_steel_dark", Color(0.20f, 0.22f, 0.25f, 1f), 0.75f, 48f)
        val steelLight = pbr("andon_steel_light", Color(0.62f, 0.65f, 0.69f, 1f), 0.95f, 72f)
        val rubber = pbr("andon_rubber", Color(0.07f, 0.07f, 0.08f, 1f), 0.15f, 8f)
        val safetyYellow = pbr("andon_safety_yellow", Color(0.98f, 0.78f, 0.04f, 1f), 0.35f, 24f)
        val glow = pbr(GLOW_ID, AndonPalette.diffuse(state), 1.0f, 96f, AndonPalette.emissive(state))

        mb.node().id = "andon_ground"

        var p = mb.part("andon_foot", GL20.GL_TRIANGLES, ATTR, steelDark)
        p.cylAt(0f, 0.008f, 0f, 0.12f, 0.016f, 20, AXIS_Y)
        for (sx in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
            p.cylAt(sx * 0.038f, 0.019f, sz * 0.038f, 0.014f, 0.008f, 6, AXIS_Y)
        }

        p = mb.part("andon_post", GL20.GL_TRIANGLES, ATTR, steelLight)
        p.cylAt(0f, 0.085f, 0f, 0.040f, 0.138f, 16, AXIS_Y)

        p = mb.part("andon_band", GL20.GL_TRIANGLES, ATTR, safetyYellow)
        p.cylAt(0f, 0.060f, 0f, 0.050f, 0.016f, 16, AXIS_Y)

        p = mb.part("andon_collar", GL20.GL_TRIANGLES, ATTR, rubber)
        p.cylAt(0f, 0.162f, 0f, 0.094f, 0.026f, 20, AXIS_Y)

        p = mb.part("andon_lens", GL20.GL_TRIANGLES, ATTR, glow)
        p.cylAt(0f, 0.200f, 0f, 0.082f, 0.052f, 20, AXIS_Y)
        p.sphereAt(0f, 0.226f, 0f, 0.082f, 0.068f, 0.082f, 20, 10)

        return mb.end()
    }

    // ------------------------------------------------------------------ human operator (height ~0.55)

    private fun buildWorkerHuman(): Model {
        val mb = ModelBuilder()
        mb.begin()

        val trousers = pbr("w_trousers", Color(0.12f, 0.16f, 0.28f, 1f), 0.15f, 8f)
        val boots = pbr("w_boots", Color(0.07f, 0.07f, 0.08f, 1f), 0.25f, 12f)
        val shirt = pbr("w_shirt", Color(0.22f, 0.30f, 0.42f, 1f), 0.12f, 8f)
        val vest = pbr("w_vest", Color(1.00f, 0.45f, 0.05f, 1f), 0.25f, 12f)
        val stripe = pbr("w_stripe", Color(0.86f, 0.89f, 0.91f, 1f), 0.9f, 60f)
        val skin = pbr("w_skin", Color(0.85f, 0.64f, 0.50f, 1f), 0.15f, 10f)
        val helmet = pbr("w_helmet", Color(0.98f, 0.82f, 0.05f, 1f), 0.55f, 40f)
        val visor = pbr("w_visor", Color(0.08f, 0.10f, 0.12f, 1f), 0.8f, 70f)

        mb.node().id = "body"
        var p = mb.part("legs", GL20.GL_TRIANGLES, ATTR, trousers)
        p.boxAt(-0.032f, 0.125f, 0f, 0.052f, 0.18f, 0.060f)
        p.boxAt(0.032f, 0.125f, 0f, 0.052f, 0.18f, 0.060f)
        p = mb.part("boots", GL20.GL_TRIANGLES, ATTR, boots)
        p.boxAt(-0.032f, 0.017f, 0.008f, 0.056f, 0.034f, 0.088f)
        p.boxAt(0.032f, 0.017f, 0.008f, 0.056f, 0.034f, 0.088f)
        p = mb.part("shirt", GL20.GL_TRIANGLES, ATTR, shirt)
        p.boxAt(0f, 0.305f, 0f, 0.150f, 0.190f, 0.084f)
        p = mb.part("vest", GL20.GL_TRIANGLES, ATTR, vest)
        p.boxAt(0f, 0.300f, 0f, 0.168f, 0.165f, 0.096f)
        p = mb.part("vest_stripes", GL20.GL_TRIANGLES, ATTR, stripe)
        p.boxAt(0f, 0.262f, 0f, 0.172f, 0.014f, 0.100f)
        p.boxAt(0f, 0.335f, 0f, 0.172f, 0.014f, 0.100f)
        p.boxAt(-0.045f, 0.300f, 0f, 0.014f, 0.150f, 0.100f)
        p.boxAt(0.045f, 0.300f, 0f, 0.014f, 0.150f, 0.100f)
        p = mb.part("neck", GL20.GL_TRIANGLES, ATTR, skin)
        p.cylAt(0f, 0.405f, 0f, 0.034f, 0.028f, 12, AXIS_Y)

        val headNode = mb.node()
        headNode.id = "head"
        headNode.translation.set(0f, 0.40f, 0f)
        p = mb.part("head_skin", GL20.GL_TRIANGLES, ATTR, skin)
        p.sphereAt(0f, 0.050f, 0.002f, 0.082f, 0.090f, 0.082f, 16, 10)
        p = mb.part("head_visor", GL20.GL_TRIANGLES, ATTR, visor)
        p.boxAt(0f, 0.056f, 0.038f, 0.076f, 0.016f, 0.012f)
        p = mb.part("head_helmet", GL20.GL_TRIANGLES, ATTR, helmet)
        p.sphereAt(0f, 0.082f, 0f, 0.104f, 0.100f, 0.108f, 18, 10)
        p.boxAt(0f, 0.066f, 0.034f, 0.112f, 0.008f, 0.120f)
        p.boxAt(0f, 0.133f, 0f, 0.020f, 0.032f, 0.100f)

        for (side in intArrayOf(-1, 1)) {
            val arm = mb.node()
            arm.id = if (side > 0) "arm_r" else "arm_l"
            arm.translation.set(side * 0.105f, 0.385f, 0f)
            p = mb.part("sleeve", GL20.GL_TRIANGLES, ATTR, shirt)
            p.boxAt(0f, -0.065f, 0f, 0.040f, 0.130f, 0.046f)
            p = mb.part("hand", GL20.GL_TRIANGLES, ATTR, skin)
            p.sphereAt(0f, -0.150f, 0.004f, 0.040f, 0.044f, 0.040f, 10, 8)
        }
        return mb.end()
    }

    // ------------------------------------------------------------------ 6-axis robot arm (height ~0.62)

    private fun buildWorkerRobot(): Model {
        val mb = ModelBuilder()
        mb.begin()

        val paint = pbr("r_paint", Color(0.96f, 0.42f, 0.04f, 1f), 0.55f, 40f)
        val steel = pbr("r_steel", Color(0.55f, 0.58f, 0.62f, 1f), 0.95f, 80f)
        val dark = pbr("r_dark", Color(0.10f, 0.11f, 0.13f, 1f), 0.45f, 28f)
        val led = pbr("r_led", Color(0.10f, 0.75f, 0.25f, 1f), 1.0f, 96f, Color(0.10f, 0.95f, 0.30f, 1f))

        mb.node().id = "base"
        var p = mb.part("base_plate", GL20.GL_TRIANGLES, ATTR, dark)
        p.boxAt(0f, 0.015f, 0f, 0.300f, 0.030f, 0.300f)
        for (sx in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
            p.cylAt(sx * 0.12f, 0.034f, sz * 0.12f, 0.030f, 0.012f, 8, AXIS_Y)
        }
        p = mb.part("base_pedestal", GL20.GL_TRIANGLES, ATTR, steel)
        p.cylAt(0f, 0.060f, 0f, 0.200f, 0.060f, 24, AXIS_Y)
        p = mb.part("base_led", GL20.GL_TRIANGLES, ATTR, led)
        p.sphereAt(0.07f, 0.075f, 0.09f, 0.018f, 0.018f, 0.018f, 8, 6)

        val turret = mb.node()
        turret.id = "turret"
        turret.translation.set(PIVOT_TURRET)
        p = mb.part("turret_body", GL20.GL_TRIANGLES, ATTR, paint)
        p.cylAt(0f, 0.040f, 0f, 0.170f, 0.080f, 24, AXIS_Y)
        p = mb.part("turret_motor", GL20.GL_TRIANGLES, ATTR, dark)
        p.boxAt(0f, 0.070f, -0.075f, 0.090f, 0.100f, 0.060f)

        val a1 = mb.node()
        a1.id = "arm1"
        a1.translation.set(PIVOT_ARM1)
        p = mb.part("arm1_joint", GL20.GL_TRIANGLES, ATTR, dark)
        p.cylAt(0f, 0f, 0f, 0.105f, 0.120f, 20, AXIS_Z)
        p = mb.part("arm1_link", GL20.GL_TRIANGLES, ATTR, paint)
        p.boxAt(0f, ARM1_LEN * 0.5f, 0f, 0.056f, ARM1_LEN, 0.074f)

        val a2 = mb.node()
        a2.id = "arm2"
        a2.translation.set(PIVOT_ARM1.x, PIVOT_ARM1.y + ARM1_LEN, PIVOT_ARM1.z)
        p = mb.part("arm2_joint", GL20.GL_TRIANGLES, ATTR, dark)
        p.cylAt(0f, 0f, 0f, 0.080f, 0.100f, 20, AXIS_Z)
        p = mb.part("arm2_link", GL20.GL_TRIANGLES, ATTR, paint)
        p.boxAt(0f, ARM2_LEN * 0.5f, 0f, 0.046f, ARM2_LEN, 0.056f)

        val g = mb.node()
        g.id = "grip"
        g.translation.set(PIVOT_ARM1.x, PIVOT_ARM1.y + ARM1_LEN + ARM2_LEN, PIVOT_ARM1.z)
        p = mb.part("grip_wrist", GL20.GL_TRIANGLES, ATTR, steel)
        p.cylAt(0f, 0f, 0f, 0.050f, 0.080f, 16, AXIS_Z)
        p.boxAt(0f, 0.022f, 0f, 0.064f, 0.028f, 0.048f)
        p = mb.part("grip_fingers", GL20.GL_TRIANGLES, ATTR, dark)
        p.boxAt(-0.022f, 0.050f, 0f, 0.012f, 0.050f, 0.022f)
        p.boxAt(0.022f, 0.050f, 0f, 0.012f, 0.050f, 0.022f)

        return mb.end()
    }

    // ------------------------------------------------------------------ props kept from V3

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
                p.cylAt(fx, py + 0.15f * sin(a), 0.15f * kotlin.math.cos(a), 0.035f, 0.09f, 6, AXIS_X)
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

    companion object {
        const val GLOW_ID = "lens_glow"

        /** Robot skeleton constants shared with [WorkerRig]. */
        val PIVOT_TURRET: Vector3 = Vector3(0f, 0.09f, 0f)
        val PIVOT_ARM1: Vector3 = Vector3(0f, 0.17f, 0f)
        const val ARM1_LEN = 0.22f
        const val ARM2_LEN = 0.15f

        private const val TWO_PI = 6.2831855f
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
