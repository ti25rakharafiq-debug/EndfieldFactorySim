package com.factorysim.endfield.world

import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.machines.MachineEntity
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

    fun canPlace(coord: GridCoord): Boolean {
        val cell = getCell(coord) ?: return false
        return cell.machine == null && cell.logistics == null
    }

    fun placeBuilding(coord: GridCoord, type: MachineType, facing: Direction): Boolean {
        if (!canPlace(coord)) return false
        val cell = getCell(coord) ?: return false
        if (type.isLogistics) {
            val node = LogisticsNode(coord, type, facing)
            if (type == MachineType.STORAGE_IN) {
                node.addStock(MaterialId.RAW_ORE, 500)
                node.addStock(MaterialId.RAW_SILICON, 500)
                node.addStock(MaterialId.RAW_POLYMER, 500)
            }
            cell.logistics = node
        } else {
            cell.machine = MachineEntity(coord, type, facing)
        }
        cacheDirty = true
        refreshConnectionsAround(coord)
        return true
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

    fun syncPowerFlags() {
        for (cell in cells) {
            cell.isPowered = cell.machine?.isPowered ?: false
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
        val lineZ = 15

        placeBuilding(GridCoord(7, 11), MachineType.POWER_GENERATOR, Direction.NORTH)
        placeBuilding(GridCoord(7, 12), MachineType.POWER_POLE, Direction.NORTH)
        placeBuilding(GridCoord(7, 13), MachineType.POWER_POLE, Direction.NORTH)

        placeBuilding(GridCoord(4, lineZ), MachineType.STORAGE_IN, Direction.EAST)
        placeBuilding(GridCoord(5, lineZ), MachineType.CONVEYOR, Direction.EAST)
        placeBuilding(GridCoord(6, lineZ), MachineType.SMELTER, Direction.EAST)
        placeBuilding(GridCoord(7, lineZ), MachineType.CONVEYOR, Direction.EAST)
        placeBuilding(GridCoord(8, lineZ), MachineType.MOLDING_MACHINE, Direction.EAST)
        placeBuilding(GridCoord(9, lineZ), MachineType.CONVEYOR, Direction.EAST)
        placeBuilding(GridCoord(10, lineZ), MachineType.STORAGE_OUT, Direction.EAST)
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
