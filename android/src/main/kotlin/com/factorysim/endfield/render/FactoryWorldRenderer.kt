package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.*
import com.factorysim.endfield.logistics.*
import com.factorysim.endfield.machines.*
import com.factorysim.endfield.world.*

class GhostPreview(
    val type: MachineType,
    val coord: GridCoord,
    val facingQuarterTurns: Int,
    val valid: Boolean
)

private object RenderBindings {
    fun machineType(m: MachineEntity): MachineType = m.type
    fun machineCoord(m: MachineEntity): GridCoord = m.coord
    fun machineFacing(m: MachineEntity): Any? = m.facing
    fun machineStatus(m: MachineEntity): Any? = m.metrics.status
    fun nodeType(n: LogisticsNode): MachineType = n.type
    fun nodeCoord(n: LogisticsNode): GridCoord = n.coord
    fun nodeFacing(n: LogisticsNode): Any? = n.facing
    fun nodeItems(n: LogisticsNode): Iterable<ConveyorItem> = n.itemsOnBelt
    fun itemMaterial(i: ConveyorItem): MaterialId = i.material
    fun itemProgress(i: ConveyorItem): Float = i.progress
    fun coordX(c: GridCoord): Int = c.x
    fun coordZ(c: GridCoord): Int = c.z
}

private object FacingMath {
    private fun quarter(q: Int, out: Vector2): Vector2 {
        return when (((q % 4) + 4) % 4) {
            0 -> out.set(1f, 0f)
            1 -> out.set(0f, 1f)
            2 -> out.set(-1f, 0f)
            else -> out.set(0f, -1f)
        }
    }

    fun direction(facing: Any?, out: Vector2): Vector2 {
        if (facing == null) return out.set(1f, 0f)
        if (facing is Number) return quarter(facing.toInt(), out)
        val name = facing.toString().uppercase()
        return when {
            name.contains("NORTH") || name == "UP" -> out.set(0f, -1f)
            name.contains("SOUTH") || name == "DOWN" -> out.set(0f, 1f)
            name.contains("EAST") || name == "RIGHT" -> out.set(1f, 0f)
            name.contains("WEST") || name == "LEFT" -> out.set(-1f, 0f)
            facing is Enum<*> -> quarter(facing.ordinal, out)
            else -> out.set(1f, 0f)
        }
    }

    fun yawDegrees(dir: Vector2): Float {
        return MathUtils.atan2(-dir.y, dir.x) * MathUtils.radiansToDegrees
    }
}

class FactoryWorldRenderer(private val cameraController: IsometricCameraController) : Disposable {

    companion object {
        private const val ITEM_Y = 0.3f
        private const val ITEM_TRAVEL = 0.92f
    }

    val modelFactory: ProceduralModelFactory = ProceduralModelFactory()

    var selectedTile: GridCoord? = null
    var ghost: GhostPreview? = null
    var powerCoverageTiles: Collection<GridCoord> = emptyList()

    private var time = 0f
    private val modelBatch = ModelBatch()
    private val shapeRenderer = ShapeRenderer()
    private val environment = Environment()
    private val dir = Vector2()

    private val floorInstance = ModelInstance(modelFactory.floorModel)
    private val machineInstances = HashMap<MachineType, ModelInstance>()
    private val ghostInstances = HashMap<Pair<MachineType, Boolean>, ModelInstance>()
    private val itemModels = HashMap<MaterialId, Model>()
    private val itemInstances = HashMap<Model, ModelInstance>()
    private val haloInstances = HashMap<StatusHalo, ModelInstance>()

    init {
        environment.set(ColorAttribute(ColorAttribute.AmbientLight, 0.42f, 0.45f, 0.52f, 1f))
        environment.add(DirectionalLight().set(1f, 0.96f, 0.86f, -0.55f, -1f, -0.35f))
        environment.add(DirectionalLight().set(0.28f, 0.34f, 0.46f, 0.6f, -0.35f, 0.7f))
    }

    fun resize(width: Int, height: Int) {
        cameraController.resize(width, height)
    }

    fun render(delta: Float, machines: Collection<MachineEntity>, logisticsNodes: Collection<LogisticsNode>) {
        time += delta
        cameraController.update(delta)
        val camera = cameraController.camera

        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        Gdx.gl.glClearColor(0.035f, 0.04f, 0.055f, 1f)
        val coverage = if (Gdx.graphics.bufferFormat.coverageSampling) GL20.GL_COVERAGE_BUFFER_BIT_NV else 0
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT or coverage)

        modelBatch.begin(camera)
        modelBatch.render(floorInstance, environment)
        for (machine in machines) {
            renderMachine(machine)
        }
        for (node in logisticsNodes) {
            renderLogisticsNode(node)
            renderNodeItems(node)
        }
        renderGhost()
        modelBatch.end()

        renderOverlays()
    }

    private fun renderMachine(machine: MachineEntity) {
        val type = RenderBindings.machineType(machine)
        val coord = RenderBindings.machineCoord(machine)
        val cx = RenderBindings.coordX(coord) + 0.5f
        val cz = RenderBindings.coordZ(coord) + 0.5f

        FacingMath.direction(RenderBindings.machineFacing(machine), dir)
        val yaw = FacingMath.yawDegrees(dir)

        val instance = machineInstances.getOrPut(type) { ModelInstance(modelFactory.getMachineModel(type)) }
        instance.transform.idt().translate(cx, 0f, cz).rotate(Vector3.Y, yaw)
        modelBatch.render(instance, environment)

        val status = StatusHalo.fromAny(RenderBindings.machineStatus(machine))
        val halo = haloInstances.getOrPut(status) { ModelInstance(modelFactory.getHaloModel(status)) }
        val bob = MathUtils.sin(time * 2.2f + cx * 0.7f + cz * 0.9f) * 0.05f
        val pulse = if (status == StatusHalo.NO_POWER_GRAY) 1f else 1f + 0.06f * MathUtils.sin(time * 4f + cx)
        val hy = modelFactory.getMachineHeight(type) + 0.3f + bob
        halo.transform.idt().translate(cx, hy, cz).scale(pulse, pulse, pulse)
        modelBatch.render(halo, environment)
    }

    private fun renderLogisticsNode(node: LogisticsNode) {
        val type = RenderBindings.nodeType(node)
        val coord = RenderBindings.nodeCoord(node)
        val cx = RenderBindings.coordX(coord) + 0.5f
        val cz = RenderBindings.coordZ(coord) + 0.5f

        FacingMath.direction(RenderBindings.nodeFacing(node), dir)
        val yaw = FacingMath.yawDegrees(dir)

        val instance = machineInstances.getOrPut(type) { ModelInstance(modelFactory.getMachineModel(type)) }
        instance.transform.idt().translate(cx, 0f, cz).rotate(Vector3.Y, yaw)
        modelBatch.render(instance, environment)
    }

    private fun renderNodeItems(node: LogisticsNode) {
        val coord = RenderBindings.nodeCoord(node)
        val cx = RenderBindings.coordX(coord) + 0.5f
        val cz = RenderBindings.coordZ(coord) + 0.5f
        FacingMath.direction(RenderBindings.nodeFacing(node), dir)
        val dx = dir.x
        val dz = dir.y
        val yaw = FacingMath.yawDegrees(dir)

        for (item in RenderBindings.nodeItems(node)) {
            val material = RenderBindings.itemMaterial(item)
            val progress = MathUtils.clamp(RenderBindings.itemProgress(item), 0f, 1f)
            val model = itemModels.getOrPut(material) { modelFactory.getItemModel(material) }
            val instance = itemInstances.getOrPut(model) { ModelInstance(model) }
            val along = (progress - 0.5f) * ITEM_TRAVEL
            instance.transform.idt()
                .translate(cx + dx * along, ITEM_Y, cz + dz * along)
                .rotate(Vector3.Y, yaw)
            modelBatch.render(instance, environment)
        }
    }

    private fun ghostInstance(type: MachineType, valid: Boolean): ModelInstance {
        return ghostInstances.getOrPut(Pair(type, valid)) {
            val instance = ModelInstance(modelFactory.getMachineModel(type))
            val tint = if (valid) Color(0.2f, 1f, 0.9f, 1f) else Color(1f, 0.25f, 0.2f, 1f)
            for (m in instance.materials) {
                m.remove(TextureAttribute.Diffuse)
                m.set(ColorAttribute.createDiffuse(tint))
                m.set(ColorAttribute.createEmissive(tint.r * 0.6f, tint.g * 0.6f, tint.b * 0.6f, 1f))
                m.set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 0.4f))
                m.set(DepthTestAttribute(GL20.GL_LEQUAL, false))
            }
            instance
        }
    }

    private fun renderGhost() {
        val g = ghost ?: return
        val instance = ghostInstance(g.type, g.valid)
        val opacity = 0.34f + 0.14f * MathUtils.sin(time * 5f)
        for (m in instance.materials) {
            m.get(BlendingAttribute::class.java, BlendingAttribute.Type)?.opacity = opacity
        }
        val cx = RenderBindings.coordX(g.coord) + 0.5f
        val cz = RenderBindings.coordZ(g.coord) + 0.5f
        val yaw = -90f * g.facingQuarterTurns
        instance.transform.idt().translate(cx, 0f, cz).rotate(Vector3.Y, yaw)
        modelBatch.render(instance, environment)
    }

    private fun frame(x: Float, z: Float, w: Float, d: Float, t: Float) {
        shapeRenderer.rect(x, z, w, t)
        shapeRenderer.rect(x, z + d - t, w, t)
        shapeRenderer.rect(x, z + t, t, d - 2f * t)
        shapeRenderer.rect(x + w - t, z + t, t, d - 2f * t)
    }

    private fun beginFloorLayer(height: Float) {
        shapeRenderer.identity()
        shapeRenderer.rotate(1f, 0f, 0f, 90f)
        shapeRenderer.translate(0f, 0f, -height)
        shapeRenderer.begin(ShapeRenderer.ShapeType.Filled)
    }

    private fun renderOverlays() {
        val hasCoverage = powerCoverageTiles.isNotEmpty()
        val g = ghost
        val cursor = selectedTile
        if (!hasCoverage && g == null && cursor == null) return

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        shapeRenderer.setProjectionMatrix(cameraController.camera.combined)

        if (hasCoverage) {
            beginFloorLayer(0.02f)
            for (tile in powerCoverageTiles) {
                val x = RenderBindings.coordX(tile).toFloat()
                val z = RenderBindings.coordZ(tile).toFloat()
                shapeRenderer.setColor(0.15f, 0.75f, 1f, 0.15f)
                shapeRenderer.rect(x, z, 1f, 1f)
                shapeRenderer.setColor(0.35f, 0.9f, 1f, 0.4f)
                frame(x, z, 1f, 1f, 0.025f)
            }
            shapeRenderer.end()
        }

        if (g != null) {
            beginFloorLayer(0.03f)
            val x = RenderBindings.coordX(g.coord).toFloat()
            val z = RenderBindings.coordZ(g.coord).toFloat()
            if (g.valid) {
                shapeRenderer.setColor(0.2f, 1f, 0.6f, 0.3f)
            } else {
                shapeRenderer.setColor(1f, 0.2f, 0.2f, 0.35f)
            }
            shapeRenderer.rect(x, z, 1f, 1f)
            shapeRenderer.end()
        }

        if (cursor != null) {
            beginFloorLayer(0.05f)
            val x = RenderBindings.coordX(cursor).toFloat()
            val z = RenderBindings.coordZ(cursor).toFloat()
            val pulse = 0.65f + 0.35f * MathUtils.sin(time * 6f)
            shapeRenderer.setColor(1f, 0.9f, 0.2f, pulse)
            frame(x, z, 1f, 1f, 0.07f)
            shapeRenderer.setColor(1f, 1f, 1f, pulse)
            val b = 0.28f
            val t = 0.1f
            shapeRenderer.rect(x - 0.03f, z - 0.03f, b, t)
            shapeRenderer.rect(x - 0.03f, z - 0.03f, t, b)
            shapeRenderer.rect(x + 1.03f - b, z - 0.03f, b, t)
            shapeRenderer.rect(x + 1.03f - t, z - 0.03f, t, b)
            shapeRenderer.rect(x - 0.03f, z + 1.03f - t, b, t)
            shapeRenderer.rect(x - 0.03f, z + 1.03f - b, t, b)
            shapeRenderer.rect(x + 1.03f - b, z + 1.03f - t, b, t)
            shapeRenderer.rect(x + 1.03f - t, z + 1.03f - b, t, b)
            shapeRenderer.end()
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
    }

    override fun dispose() {
        modelBatch.dispose()
        shapeRenderer.dispose()
        machineInstances.clear()
        ghostInstances.clear()
        itemInstances.clear()
        itemModels.clear()
        haloInstances.clear()
        modelFactory.dispose()
    }
}
