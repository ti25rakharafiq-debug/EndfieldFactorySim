package com.factorysim.endfield.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MachineCategory
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.core.UiThemeState
import com.factorysim.endfield.logistics.LogisticsManager
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.GridCoord
import kotlin.math.atan2
import kotlin.math.min

class GhostPreview(val type: MachineType, val coord: GridCoord, val facing: Direction, val valid: Boolean)

/**
 * Model di sini prosedural (sudah menghadap +X), sehingga koreksi yaw GLB dari
 * V4AssetManager.getYawOffsetDeg tidak diterapkan di renderer ini.
 *
 * Isi [logisticsManager] agar status pintu keluar terowongan diambil dari
 * LogisticsManager; selama null, renderer memindai grid sendiri.
 */
class FactoryWorldRenderer(
    private val cameraController: IsometricCameraController,
    var logisticsManager: LogisticsManager? = null
) : Disposable {

    companion object {
        private const val ITEM_Y = 0.27f
        private const val TUNNEL_RANGE = 4
        private const val DEFAULT_GRID = 32
        private const val TURN_START = 0.25f
        private const val TURN_END = 0.75f
        private const val TUNNEL_EXIT_YAW = 180f
    }

    private class AnimClock(var time: Float)

    val modelFactory: ProceduralModelFactory = ProceduralModelFactory()

    var selectedTile: GridCoord? = null
    var ghost: GhostPreview? = null
    var dragGhostPath: List<Pair<GridCoord, Direction>> = emptyList()
    var powerCoverageTiles: Collection<GridCoord> = emptyList()

    private var time = 0f
    private val modelBatch = ModelBatch()
    private val shapeRenderer = ShapeRenderer()
    private val ambient = ColorAttribute(ColorAttribute.AmbientLight, 0.55f, 0.52f, 0.48f, 1f)
    private val sun = DirectionalLight().set(0.62f, 0.56f, 0.46f, -0.55f, -1f, -0.35f)
    private val fill = DirectionalLight().set(0.18f, 0.22f, 0.3f, 0.6f, -0.35f, 0.7f)
    private val environment = Environment().apply {
        set(ambient)
        add(sun)
        add(fill)
    }

    private var floorInstance: ModelInstance? = null
    private var floorWidth = 0
    private var floorDepth = 0
    private val machineInstances = HashMap<MachineType, ModelInstance>()
    private var tunnelExitInstance: ModelInstance? = null
    private val ghostInstances = HashMap<Pair<MachineType, Boolean>, ModelInstance>()
    private val itemInstances = HashMap<MaterialId, ModelInstance>()
    private val haloInstances = HashMap<StatusHalo, ModelInstance>()
    private val clocks = HashMap<MachineEntity, AnimClock>()

    fun resize(width: Int, height: Int) {
        cameraController.resize(width, height)
    }

    fun render(delta: Float, machines: Collection<MachineEntity>, logisticsNodes: Collection<LogisticsNode>) {
        time += delta
        cameraController.update(delta)
        applyTheme()

        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        Gdx.gl.glDepthMask(true)
        val coverage = if (Gdx.graphics.bufferFormat.coverageSampling) GL20.GL_COVERAGE_BUFFER_BIT_NV else 0
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT or coverage)

        modelBatch.begin(cameraController.camera)
        modelBatch.render(floor(), environment)
        for (machine in machines) renderMachine(machine, delta)
        if (clocks.size > machines.size) clocks.keys.retainAll(machines.toHashSet())
        for (node in logisticsNodes) {
            val x = node.coord.x + 0.5f
            val z = node.coord.z + 0.5f
            if (!visible(x, z)) continue
            renderNode(node, x, z)
            renderItems(node, x, z)
        }
        renderGhost()
        renderDragPath()
        modelBatch.end()

        renderOverlays()
    }

    private fun applyTheme() {
        if (UiThemeState.isDarkTheme) {
            Gdx.gl.glClearColor(0.075f, 0.07f, 0.08f, 1f)
            ambient.color.set(0.34f, 0.35f, 0.42f, 1f)
            sun.color.set(0.5f, 0.44f, 0.38f, 1f)
            fill.color.set(0.18f, 0.24f, 0.38f, 1f)
        } else {
            Gdx.gl.glClearColor(0.87f, 0.84f, 0.78f, 1f)
            ambient.color.set(0.55f, 0.52f, 0.48f, 1f)
            sun.color.set(0.62f, 0.56f, 0.46f, 1f)
            fill.color.set(0.18f, 0.22f, 0.3f, 1f)
        }
    }

    private fun floor(): ModelInstance {
        val width = cameraController.grid?.width ?: DEFAULT_GRID
        val depth = cameraController.grid?.height ?: DEFAULT_GRID
        val current = floorInstance
        if (current != null && width == floorWidth && depth == floorDepth) return current
        floorWidth = width
        floorDepth = depth
        return ModelInstance(modelFactory.getFloorModel(width, depth)).also { floorInstance = it }
    }

    private fun visible(x: Float, z: Float): Boolean =
        cameraController.camera.frustum.sphereInFrustum(x, 0.6f, z, 1.2f)

    private fun yawOf(direction: Direction): Float = when (direction) {
        Direction.EAST -> 0f
        Direction.NORTH -> 90f
        Direction.WEST -> 180f
        Direction.SOUTH -> -90f
    }

    private fun instanceOf(type: MachineType): ModelInstance =
        machineInstances.getOrPut(type) { ModelInstance(modelFactory.getMachineModel(type)) }

    private fun place(instance: ModelInstance, x: Float, z: Float, facing: Direction, extraYaw: Float = 0f) {
        instance.transform.idt().translate(x, 0f, z).rotate(Vector3.Y, yawOf(facing) + extraYaw)
    }

    private fun renderMachine(machine: MachineEntity, delta: Float) {
        val x = machine.coord.x + 0.5f
        val z = machine.coord.z + 0.5f
        val status = machine.metrics.status
        val working = status != BottleneckStatus.NO_POWER_GRAY &&
            (machine.isCrafting || machine.type.category == MachineCategory.UTILITY)
        val clock = clocks.getOrPut(machine) { AnimClock((machine.coord.x * 7 + machine.coord.z * 13) * 0.1f) }
        if (working) clock.time += delta
        if (!visible(x, z)) return

        val instance = instanceOf(machine.type)
        modelFactory.animate(instance, clock.time)
        place(instance, x, z, machine.facing)
        modelBatch.render(instance, environment)

        val haloStatus = StatusHalo.from(status)
        val halo = haloInstances.getOrPut(haloStatus) { ModelInstance(modelFactory.getHaloModel(haloStatus)) }
        val bob = MathUtils.sin(time * 2.2f + x * 0.7f + z * 0.9f) * 0.04f
        halo.transform.idt().translate(x, modelFactory.getMachineHeight(machine.type) + 0.28f + bob, z)
        modelBatch.render(halo, environment)
    }

    private fun renderNode(node: LogisticsNode, x: Float, z: Float) {
        val tunnelExit = node.type == MachineType.UNDERGROUND_BELT && isTunnelExit(node)
        val instance = if (tunnelExit) {
            tunnelExitInstance
                ?: ModelInstance(modelFactory.getUndergroundExitModel()).also { tunnelExitInstance = it }
        } else {
            instanceOf(node.type)
        }
        modelFactory.animate(instance, time)
        place(instance, x, z, node.facing, if (tunnelExit) TUNNEL_EXIT_YAW else 0f)
        modelBatch.render(instance, environment)
    }

    private fun isTunnelExit(node: LogisticsNode): Boolean =
        logisticsManager?.isTunnelExit(node) ?: isTunnelExitByScan(node)

    /** An underground belt with no partner ahead but one behind is drawn as the exit. */
    private fun isTunnelExitByScan(node: LogisticsNode): Boolean =
        !hasTunnelPartner(node, node.facing) && hasTunnelPartner(node, node.facing.opposite())

    private fun hasTunnelPartner(node: LogisticsNode, search: Direction): Boolean {
        val grid = cameraController.grid ?: return false
        var coord = node.coord
        repeat(TUNNEL_RANGE) {
            coord = coord.step(search)
            val other = grid.getCell(coord)?.logistics
            if (other != null && other.type == MachineType.UNDERGROUND_BELT && other.facing == node.facing) {
                return true
            }
        }
        return false
    }

    private fun renderItems(node: LogisticsNode, x: Float, z: Float) {
        for (item in node.itemsOnBelt) {
            var progress = item.progress.coerceIn(0f, 1f)
            val entry = item.entryDirection
            var exit = node.facing
            // A splitter only picks the branch on release, so its items wait at the hub.
            if (node.type == MachineType.SPLITTER) {
                progress = min(progress, 0.5f)
                exit = entry
            }
            val instance = itemInstances.getOrPut(item.material) {
                ModelInstance(modelFactory.getItemModel(item.material))
            }
            placeItem(instance, x, z, entry, exit, progress)
            modelBatch.render(instance, environment)
        }
    }

    /**
     * Belokan 90 derajat mengikuti kurva Bezier kuadratik pada progress
     * TURN_START..TURN_END; yaw mengikuti garis singgung kurva.
     */
    private fun placeItem(
        instance: ModelInstance,
        x: Float,
        z: Float,
        entry: Direction,
        exit: Direction,
        progress: Float
    ) {
        val turning = entry != exit && entry != exit.opposite()
        val px: Float
        val pz: Float
        val yaw: Float
        if (turning && progress > TURN_START && progress < TURN_END) {
            val t = (progress - TURN_START) / (TURN_END - TURN_START)
            val arm = 0.5f - TURN_START
            val fromEntry = arm * (1f - t) * (1f - t)
            val toExit = arm * t * t
            px = x - entry.dx * fromEntry + exit.dx * toExit
            pz = z - entry.dz * fromEntry + exit.dz * toExit
            val tangentX = entry.dx * (1f - t) + exit.dx * t
            val tangentZ = entry.dz * (1f - t) + exit.dz * t
            yaw = atan2(-tangentZ, tangentX) * MathUtils.radiansToDegrees
        } else {
            val travel = if (progress < 0.5f) entry else exit
            val offset = progress - 0.5f
            px = x + travel.dx * offset
            pz = z + travel.dz * offset
            yaw = yawOf(travel)
        }
        instance.transform.idt().translate(px, ITEM_Y, pz).rotate(Vector3.Y, yaw)
    }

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
        val instance = ghostInstance(type, valid)
        val opacity = 0.48f + 0.14f * MathUtils.sin(time * 5f)
        for (material in instance.materials) {
            (material.get(BlendingAttribute.Type) as? BlendingAttribute)?.opacity = opacity
        }
        modelFactory.animate(instance, time)
        place(instance, coord.x + 0.5f, coord.z + 0.5f, facing)
        modelBatch.render(instance, environment)
    }

    private fun renderGhost() {
        val preview = ghost ?: return
        renderTranslucent(preview.type, preview.valid, preview.coord, preview.facing)
    }

    /** The drag preview uses the express belt when the current ghost is one, otherwise the normal belt. */
    private fun renderDragPath() {
        val type = if (ghost?.type == MachineType.FAST_CONVEYOR) MachineType.FAST_CONVEYOR else MachineType.CONVEYOR
        for ((coord, facing) in dragGhostPath) {
            renderTranslucent(type, isFree(coord), coord, facing)
        }
    }

    private fun isFree(coord: GridCoord): Boolean = cameraController.grid?.canPlace(coord) ?: true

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

    private fun renderOverlays() {
        val preview = ghost
        val cursor = selectedTile
        if (powerCoverageTiles.isEmpty() && preview == null && cursor == null && dragGhostPath.isEmpty()) return

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shapeRenderer.projectionMatrix = cameraController.camera.combined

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

    private fun tileColor(valid: Boolean) {
        if (valid) {
            shapeRenderer.setColor(0.1f, 0.8f, 0.45f, 0.35f)
        } else {
            shapeRenderer.setColor(0.95f, 0.2f, 0.15f, 0.4f)
        }
    }

    override fun dispose() {
        modelBatch.dispose()
        shapeRenderer.dispose()
        machineInstances.clear()
        ghostInstances.clear()
        itemInstances.clear()
        haloInstances.clear()
        clocks.clear()
        modelFactory.dispose()
    }
}
