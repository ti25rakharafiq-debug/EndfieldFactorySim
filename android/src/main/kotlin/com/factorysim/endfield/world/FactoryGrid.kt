package com.factorysim.endfield.world

import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.core.RecipeRegistry
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.machines.MachineEntity
import kotlin.math.abs
import kotlin.math.floor

data class TileCell(
    val coord: GridCoord,
    var machine: MachineEntity? = null,
    var logistics: LogisticsNode? = null,
    var isPowered: Boolean = false
)

class FactoryGrid(
    val width: Int = 32,
    val height: Int = 32,
    val tileSize: Float = 1.0f
) {
    private val cells: Array<TileCell> = Array(width * height) { index ->
        TileCell(GridCoord(index % width, index / width))
    }

    private var machineCache: List<MachineEntity> = emptyList()
    private var logisticsCache: List<LogisticsNode> = emptyList()
    private var cacheDirty: Boolean = true

    fun isValid(coord: GridCoord): Boolean =
        coord.x >= 0 && coord.x < width && coord.z >= 0 && coord.z < height

    fun getCell(coord: GridCoord): TileCell? =
        if (isValid(coord)) cells[coord.z * width + coord.x] else null

    fun getCellXZ(x: Int, z: Int): TileCell? =
        if (x >= 0 && x < width && z >= 0 && z < height) cells[z * width + x] else null

    fun canPlace(coord: GridCoord): Boolean {
        val cell = getCell(coord) ?: return false
        return cell.machine == null && cell.logistics == null
    }

    fun placeBuilding(coord: GridCoord, type: MachineType, facing: Direction): Boolean {
        if (!placeInternal(coord, type, facing)) return false
        cacheDirty = true
        refreshConnectionsAround(coord)
        return true
    }

    /**
     * Finger drag-path builder. Exclusively accepts CONVEYOR and FAST_CONVEYOR.
     * Each tile faces the next coordinate in the path; the last tile keeps the previous segment direction.
     * Returns the number of belts actually placed on valid empty tiles.
     */
    fun placeConveyorPath(path: List<GridCoord>, beltType: MachineType): Int {
        if (beltType != MachineType.CONVEYOR && beltType != MachineType.FAST_CONVEYOR) return 0
        val route = dedupeConsecutive(path)
        if (route.isEmpty()) return 0

        var placed = 0
        var travel = Direction.EAST
        val placedCoords = ArrayList<GridCoord>()
        for (i in route.indices) {
            val current = route[i]
            if (i + 1 < route.size) {
                travel = directionToward(current, route[i + 1], travel)
            }
            if (placeInternal(current, beltType, travel)) {
                placed++
                placedCoords.add(current)
            }
        }
        if (placed > 0) {
            cacheDirty = true
            for (coord in placedCoords) refreshConnectionsAround(coord)
        }
        return placed
    }

    /** Fills gaps between sampled finger points so the result is a contiguous 4-connected path. */
    fun connectDragPoints(points: List<GridCoord>): List<GridCoord> {
        val result = ArrayList<GridCoord>()
        for (point in points) {
            if (!isValid(point)) continue
            if (result.isEmpty()) {
                result.add(point)
                continue
            }
            var current = result[result.size - 1]
            while (current != point) {
                current = if (current.x != point.x) {
                    GridCoord(if (point.x > current.x) current.x + 1 else current.x - 1, current.z)
                } else {
                    GridCoord(current.x, if (point.z > current.z) current.z + 1 else current.z - 1)
                }
                result.add(current)
            }
        }
        return result
    }

    /** L-shaped drag preview between two tiles. */
    fun buildDragPath(start: GridCoord, end: GridCoord, horizontalFirst: Boolean = true): List<GridCoord> {
        val corner = if (horizontalFirst) GridCoord(end.x, start.z) else GridCoord(start.x, end.z)
        return connectDragPoints(listOf(start, corner, end))
    }

    fun removeBuilding(coord: GridCoord): Boolean {
        val cell = getCell(coord) ?: return false
        if (cell.machine == null && cell.logistics == null) return false
        cell.machine = null
        cell.logistics = null
        cell.isPowered = false
        cacheDirty = true
        refreshConnectionsAround(coord)
        return true
    }

    fun rotateBuilding(coord: GridCoord): Boolean {
        val cell = getCell(coord) ?: return false
        val node = cell.logistics
        val machine = cell.machine
        when {
            node != null -> node.facing = node.facing.nextClockwise()
            machine != null -> machine.facing = machine.facing.nextClockwise()
            else -> return false
        }
        refreshConnectionsAround(coord)
        return true
    }

    fun getAllMachines(): List<MachineEntity> {
        rebuildCacheIfDirty()
        return machineCache
    }

    fun getAllLogistics(): List<LogisticsNode> {
        rebuildCacheIfDirty()
        return logisticsCache
    }

    fun worldToGrid(worldX: Float, worldZ: Float): GridCoord? {
        val gx = floor(worldX / tileSize).toInt()
        val gz = floor(worldZ / tileSize).toInt()
        val coord = GridCoord(gx, gz)
        return if (isValid(coord)) coord else null
    }

    fun setAllPowered(value: Boolean) {
        for (cell in cells) cell.isPowered = value
    }

    fun syncPowerFlags() {
        for (cell in cells) {
            val machine = cell.machine
            if (machine != null) cell.isPowered = machine.isPowered
        }
    }

    fun clearAll() {
        for (cell in cells) {
            cell.machine = null
            cell.logistics = null
            cell.isPowered = false
        }
        cacheDirty = true
    }

    fun seedStarterFactory() {
        clearAll()

        // Power block: generator + solar + buffer battery, chained through poles.
        placeBuilding(GridCoord(7, 11), MachineType.POWER_GENERATOR, Direction.NORTH)
        placeBuilding(GridCoord(9, 11), MachineType.SOLAR_ARRAY, Direction.NORTH)
        placeBuilding(GridCoord(5, 11), MachineType.BUFFER_BATTERY, Direction.NORTH)
        placeBuilding(GridCoord(7, 12), MachineType.POWER_POLE, Direction.NORTH)
        placeBuilding(GridCoord(7, 13), MachineType.POWER_POLE, Direction.NORTH)

        // Line A: silicon -> smelter (wafer) -> quality control -> storage out.
        val lineA = 15
        placeBuilding(GridCoord(4, lineA), MachineType.STORAGE_IN, Direction.EAST)
        placeConveyorPath(listOf(GridCoord(5, lineA)), MachineType.CONVEYOR)
        placeBuilding(GridCoord(6, lineA), MachineType.SMELTER, Direction.EAST)
        placeConveyorPath(listOf(GridCoord(7, lineA)), MachineType.CONVEYOR)
        placeBuilding(GridCoord(8, lineA), MachineType.QC_STATION, Direction.EAST)
        placeConveyorPath(listOf(GridCoord(9, lineA)), MachineType.CONVEYOR)
        placeBuilding(GridCoord(10, lineA), MachineType.STORAGE_OUT, Direction.EAST)

        getCell(GridCoord(4, lineA))?.logistics?.selectedSourceMaterial = MaterialId.RAW_SILICON
        val waferRecipe = RecipeRegistry.getById("smelt_wafer")
        if (waferRecipe != null) {
            getCell(GridCoord(6, lineA))?.machine?.activeRecipe = waferRecipe
        }

        // Line B: polymer -> molding machine (resin) -> storage out.
        val lineB = 18
        placeBuilding(GridCoord(4, lineB), MachineType.STORAGE_IN, Direction.EAST)
        placeConveyorPath(listOf(GridCoord(5, lineB)), MachineType.CONVEYOR)
        placeBuilding(GridCoord(6, lineB), MachineType.MOLDING_MACHINE, Direction.EAST)
        placeConveyorPath(listOf(GridCoord(7, lineB)), MachineType.CONVEYOR)
        placeBuilding(GridCoord(8, lineB), MachineType.STORAGE_OUT, Direction.EAST)

        getCell(GridCoord(4, lineB))?.logistics?.selectedSourceMaterial = MaterialId.RAW_POLYMER
    }

    private fun placeInternal(coord: GridCoord, type: MachineType, facing: Direction): Boolean {
        if (!canPlace(coord)) return false
        val cell = getCell(coord) ?: return false
        if (type.isLogistics) {
            val node = LogisticsNode(coord, type, facing)
            if (type == MachineType.STORAGE_IN) seedRawStock(node)
            cell.logistics = node
        } else {
            cell.machine = MachineEntity(coord, type, facing)
        }
        return true
    }

    private fun seedRawStock(node: LogisticsNode) {
        for (material in MaterialId.values()) {
            if (material.tier == 1) node.addStock(material, 500)
        }
    }

    private fun dedupeConsecutive(path: List<GridCoord>): List<GridCoord> {
        val route = ArrayList<GridCoord>(path.size)
        for (coord in path) {
            if (route.isEmpty() || route[route.size - 1] != coord) route.add(coord)
        }
        return route
    }

    private fun directionToward(from: GridCoord, to: GridCoord, fallback: Direction): Direction {
        val dx = to.x - from.x
        val dz = to.z - from.z
        if (dx == 0 && dz == 0) return fallback
        return if (abs(dx) >= abs(dz)) {
            if (dx > 0) Direction.EAST else Direction.WEST
        } else {
            if (dz > 0) Direction.SOUTH else Direction.NORTH
        }
    }

    private fun rebuildCacheIfDirty() {
        if (!cacheDirty) return
        val machines = ArrayList<MachineEntity>()
        val logistics = ArrayList<LogisticsNode>()
        for (cell in cells) {
            cell.machine?.let { machines.add(it) }
            cell.logistics?.let { logistics.add(it) }
        }
        machineCache = machines
        logisticsCache = logistics
        cacheDirty = false
    }

    private fun refreshConnectionsAround(center: GridCoord) {
        refreshConnection(center)
        for (d in Direction.values()) {
            refreshConnection(center.step(d))
        }
    }

    private fun refreshConnection(coord: GridCoord) {
        val cell = getCell(coord) ?: return
        val node = cell.logistics
        if (node != null) {
            val frontCell = getCell(coord.step(node.facing))
            val nextNode = frontCell?.logistics
            node.nextNode = nextNode
            node.targetMachine = if (nextNode == null) frontCell?.machine else null
        }
        val machine = cell.machine
        if (machine != null) {
            val frontCell = getCell(coord.step(machine.facing))
            machine.outputNode = frontCell?.logistics
        }
    }
}
