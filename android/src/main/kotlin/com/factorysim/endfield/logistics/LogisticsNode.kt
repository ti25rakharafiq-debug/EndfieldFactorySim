package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.MachineMetrics
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.GridCoord
import java.util.concurrent.atomic.AtomicLong

/** Item travelling underground; owned by the tunnel entrance until the exit takes it. */
internal class TunnelTransit(val item: ConveyorItem, var remainingSec: Float)

class LogisticsNode(val coord: GridCoord, val type: MachineType, var facing: Direction) {

    val itemsOnBelt: MutableList<ConveyorItem> = mutableListOf()
    val storageInventory: MutableMap<MaterialId, Int> = mutableMapOf()
    var selectedSourceMaterial: MaterialId = MaterialId.RAW_ORE
    var multiOutputMode: Boolean = false
    var isJammed: Boolean = false
    var itemsTransferredCount: Int = 0
    var nextNode: LogisticsNode? = null
    var targetMachine: MachineEntity? = null
    var metrics: MachineMetrics = MachineMetrics()

    /** FIFO transit buffer, only used by an UNDERGROUND_BELT entrance. */
    internal val tunnelTransit: MutableList<TunnelTransit> = mutableListOf()

    internal var blockedSec = 0f
    internal var outputCursor = 0
    internal var sourceCursor = 0
    internal var sourceTimerSec = 0f
    internal var lastMergeInput: Direction? = null
    internal var countedForRate = 0
    internal var windowSec = 0f
    internal var windowStartCount = 0

    internal val isBeltLike: Boolean
        get() = type == MachineType.CONVEYOR || type == MachineType.FAST_CONVEYOR ||
            type == MachineType.SPLITTER || type == MachineType.MERGER ||
            type == MachineType.UNDERGROUND_BELT

    fun canAcceptItem(): Boolean = when {
        type == MachineType.STORAGE_OUT ->
            CheatFlags.unlimitedStorage || storageInventory.values.sum() < STORAGE_CAPACITY
        isBeltLike -> {
            val tail = itemsOnBelt.lastOrNull()
            itemsOnBelt.size < BELT_CAPACITY && (tail == null || tail.progress >= ITEM_SPACING)
        }
        else -> false
    }

    fun tryReceiveItem(material: MaterialId): Boolean {
        if (!canAcceptItem()) return false
        accept(ConveyorItem(nextItemId(), material, 0f, facing, facing), facing)
        return true
    }

    /** Takes over an item travelling in [travel]. Caller must have checked canAcceptItem(). */
    internal fun accept(item: ConveyorItem, travel: Direction) {
        if (type == MachineType.STORAGE_OUT) {
            addStock(item.material, 1)
            itemsTransferredCount++
            return
        }
        item.progress = 0f
        item.entryDirection = travel
        item.exitDirection = facing
        itemsOnBelt.add(item)
    }

    fun addStock(material: MaterialId, amount: Int) {
        val updated = (storageInventory[material] ?: 0).toLong() + amount
        if (updated <= 0L) {
            storageInventory.remove(material)
        } else {
            val limit = if (CheatFlags.unlimitedStorage) Int.MAX_VALUE else STORAGE_CAPACITY
            storageInventory[material] = updated.coerceAtMost(limit.toLong()).toInt()
        }
    }

    fun getOutputDirections(): List<Direction> = when {
        type == MachineType.STORAGE_OUT -> emptyList()
        type == MachineType.SPLITTER ->
            listOf(facing, facing.nextClockwise(), facing.nextClockwise().opposite())
        type == MachineType.STORAGE_IN && multiOutputMode ->
            listOf(facing, facing.nextClockwise(), facing.opposite(), facing.nextClockwise().opposite())
        else -> listOf(facing)
    }

    companion object {
        const val BELT_CAPACITY = 3
        const val ITEM_SPACING = 0.33f
        const val STORAGE_CAPACITY = 500
        private val idSequence = AtomicLong(1L)

        internal fun nextItemId(): Long = idSequence.getAndIncrement()
    }
}
