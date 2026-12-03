package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.*
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.GridCoord

class LogisticsNode(val coord: GridCoord, val type: MachineType, var facing: Direction) {
    constructor(type: MachineType, x: Int, z: Int, facing: Direction) : this(GridCoord(x, z), type, facing)

    val itemsOnBelt: MutableList<ConveyorItem> = mutableListOf()
    val storageInventory: MutableMap<MaterialId, Int> = mutableMapOf()
    var selectedSourceMaterial: MaterialId = MaterialId.RAW_ORE
    var multiOutputMode: Boolean = false
    var splitterIndex: Int = 0
    var mergerIndex: Int = 0
    var isJammed: Boolean = false
    var itemsTransferredCount: Int = 0
    var nextNode: LogisticsNode? = null
    var targetMachine: MachineEntity? = null
    val metrics: MachineMetrics = MachineMetrics(
        standardCycleTime = type.baseCycleSec,
        actualCycleTime = type.baseCycleSec,
        transferTimeSec = IndustrialMath.calcMotionTransferTime(1, 0, 1.5f),
        utilizationRate = 0f,
        oeeScore = 100f,
        throughputPerMin = 0f,
        status = BottleneckStatus.BALANCED_GREEN,
        diagnosis = "Logistics Flow Normal"
    )

    internal var emitTimerSec: Float = 0f
    internal var rawCycleIndex: Int = 0

    fun getOutputDirections(): List<Direction> = when (type) {
        MachineType.CONVEYOR, MachineType.MERGER, MachineType.STORAGE_IN -> listOf(facing)
        MachineType.SPLITTER -> listOf(
            facing,
            facing.nextClockwise(),
            facing.opposite().nextClockwise()
        )
        else -> emptyList()
    }

    fun canAcceptItem(): Boolean =
        itemsOnBelt.size < MAX_ITEMS &&
            (itemsOnBelt.isEmpty() || itemsOnBelt.last().progress >= MIN_SPACING)

    fun tryReceiveItem(material: MaterialId): Boolean {
        if (type == MachineType.STORAGE_OUT) {
            addStock(material, 1)
            itemsTransferredCount++
            metrics.status = BottleneckStatus.BALANCED_GREEN
            return true
        }
        if (type != MachineType.CONVEYOR && type != MachineType.SPLITTER && type != MachineType.MERGER) {
            return false
        }
        if (!canAcceptItem()) return false
        itemsOnBelt.add(
            ConveyorItem(
                id = System.nanoTime(),
                material = material,
                entryDirection = facing.opposite(),
                exitDirection = facing
            )
        )
        return true
    }

    fun addStock(material: MaterialId, amount: Int) {
        require(amount >= 0) { "amount must not be negative" }
        storageInventory[material] = (storageInventory[material] ?: 0) + amount
    }

    internal fun markBlocked() {
        metrics.status = BottleneckStatus.BOTTLENECK_RED
        metrics.diagnosis = "Downstream Bottleneck: Belt Jammed"
    }

    internal fun markFlowing() {
        metrics.status = BottleneckStatus.BALANCED_GREEN
        metrics.diagnosis = "Logistics Flow Normal"
    }

    companion object {
        const val MAX_ITEMS: Int = 3
        const val MIN_SPACING: Float = 0.32f
    }
}
