package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import com.factorysim.endfield.machines.MachineEntity
import kotlin.math.max
import kotlin.math.min

class LogisticsManager(private val grid: FactoryGrid) {
    private val nodes = LinkedHashMap<GridCoord, LogisticsNode>()
    private val machines = HashMap<GridCoord, MachineEntity>()
    private val outputTimestamps = ArrayDeque<Float>()
    private val rawMaterials = listOf(MaterialId.RAW_ORE, MaterialId.RAW_SILICON, MaterialId.RAW_POLYMER)
    private var nextItemId: Long = 1L
    private var simTimeSec: Float = 0f

    var totalItemsStored: Long = 0L
        private set

    fun syncFromGrid() {
        nodes.clear()
        for (node in grid.getAllLogistics()) {
            nodes[node.coord] = node
        }
        machines.clear()
        for (machine in grid.getAllMachines()) {
            machines[machine.coord] = machine
        }
    }

    fun getOutputRatePerMinute(): Float {
        pruneOutputWindow()
        if (outputTimestamps.isEmpty()) return 0f
        val span = max(1f, min(simTimeSec, RATE_WINDOW_SEC))
        return outputTimestamps.size * 60f / span
    }

    fun update(nodeList: List<LogisticsNode>, dt: Float) = tick(dt)

    fun tick(dt: Float) {
        if (dt <= 0f) return
        syncFromGrid()
        var remaining = min(dt, MAX_FRAME_SEC)
        while (remaining > 0f) {
            val step = min(remaining, MAX_STEP_SEC)
            simulate(step)
            remaining -= step
        }
    }

    fun clearJammedBelts() {
        syncFromGrid()
        for (node in nodes.values) {
            if (node.isJammed) {
                node.itemsOnBelt.clear()
                node.isJammed = false
                node.markFlowing()
            }
        }
    }

    private fun simulate(dt: Float) {
        simTimeSec += dt
        pruneOutputWindow()
        for (node in nodes.values) {
            if (isBelt(node)) advanceItems(node, dt)
        }
        processHandoffs()
        for (node in nodes.values) {
            if (node.type == MachineType.STORAGE_IN) updateSource(node, dt)
        }
    }

    private fun isBelt(node: LogisticsNode): Boolean =
        node.type == MachineType.CONVEYOR ||
            node.type == MachineType.SPLITTER ||
            node.type == MachineType.MERGER

    private fun advanceItems(node: LogisticsNode, dt: Float) {
        var limit = 1f
        for (item in node.itemsOnBelt) {
            if (node.type != MachineType.SPLITTER) item.exitDirection = node.facing
            val turning = item.exitDirection != item.entryDirection &&
                item.exitDirection != item.entryDirection.opposite()
            val speed = if (turning) BASE_SPEED * TURN_FACTOR else BASE_SPEED
            node.metrics.transferTimeSec = IndustrialMath.calcMotionTransferTime(1, if (turning) 1 else 0, BASE_SPEED)
            val target = min(item.progress + speed * dt, limit)
            item.progress = max(item.progress, target)
            item.elapsedTransferSec += dt
            limit = item.progress - LogisticsNode.MIN_SPACING
        }
    }

    private fun processHandoffs() {
        val ready = nodes.values.filter {
            isBelt(it) && it.itemsOnBelt.isNotEmpty() && it.itemsOnBelt.first().progress >= 1f
        }
        for (node in nodes.values) {
            if (isBelt(node) && node !in ready) {
                node.isJammed = false
                node.markFlowing()
            }
        }
        val ordered = ready.sortedBy { mergerPriority(it) }
        for (node in ordered) {
            val moved = tryHandoff(node)
            node.isJammed = !moved
            if (moved) node.markFlowing() else node.markBlocked()
        }
    }

    private fun mergerPriority(source: LogisticsNode): Int {
        val item = source.itemsOnBelt.first()
        val target = nodes[source.coord.step(item.exitDirection)] ?: return 0
        if (target.type != MachineType.MERGER) return 0
        return Math.floorMod(sideIndex(target, item.exitDirection.opposite()) - target.mergerIndex, 4)
    }

    private fun sideIndex(node: LogisticsNode, side: Direction): Int {
        var current = node.facing
        for (index in 0 until 4) {
            if (current == side) return index
            current = current.nextClockwise()
        }
        return 0
    }

    private fun tryHandoff(node: LogisticsNode): Boolean {
        val item = node.itemsOnBelt.first()
        if (node.type != MachineType.SPLITTER) {
            if (!deliver(node.coord, node.facing, item.material)) return false
            completeTransfer(node)
            return true
        }
        val outputs = node.getOutputDirections()
        val start = Math.floorMod(node.splitterIndex, outputs.size)
        for (offset in outputs.indices) {
            val index = (start + offset) % outputs.size
            val direction = outputs[index]
            if (direction == item.entryDirection.opposite()) continue
            item.exitDirection = direction
            if (deliver(node.coord, direction, item.material)) {
                node.splitterIndex = (index + 1) % outputs.size
                completeTransfer(node)
                return true
            }
        }
        return false
    }

    private fun completeTransfer(node: LogisticsNode) {
        node.itemsOnBelt.removeAt(0)
        node.itemsTransferredCount++
    }

    private fun deliver(from: GridCoord, travel: Direction, material: MaterialId): Boolean {
        val targetCoord = from.step(travel)
        val target = nodes[targetCoord]
        if (target == null) {
            val machine = machines[targetCoord] ?: return false
            return machine.tryAcceptInput(material)
        }
        if (target.type == MachineType.STORAGE_OUT) {
            target.addStock(material, 1)
            target.itemsTransferredCount++
            totalItemsStored++
            outputTimestamps.addLast(simTimeSec)
            return true
        }
        if (!isBelt(target) || !target.canAcceptItem()) return false
        if (travel == target.facing.opposite()) return false
        val exit = if (target.type == MachineType.SPLITTER) {
            val outputs = target.getOutputDirections()
            outputs[Math.floorMod(target.splitterIndex, outputs.size)]
        } else {
            target.facing
        }
        target.itemsOnBelt.add(
            ConveyorItem(
                id = nextItemId++,
                material = material,
                entryDirection = travel,
                exitDirection = exit
            )
        )
        if (target.type == MachineType.MERGER) {
            target.mergerIndex = (sideIndex(target, travel.opposite()) + 1) % 4
        }
        return true
    }

    private fun updateSource(node: LogisticsNode, dt: Float) {
        if (CheatFlags.unlimitedStorage) {
            for (material in rawMaterials) node.storageInventory[material] = UNLIMITED_STOCK
        }
        node.emitTimerSec = min(node.emitTimerSec + dt, EMIT_INTERVAL_SEC)
        if (node.emitTimerSec < EMIT_INTERVAL_SEC) return

        var cycleIndex = node.rawCycleIndex
        var material = node.selectedSourceMaterial
        if (node.multiOutputMode) {
            val offset = rawMaterials.indices.firstOrNull {
                (node.storageInventory[rawMaterials[(node.rawCycleIndex + it) % rawMaterials.size]] ?: 0) > 0
            } ?: return
            cycleIndex = (node.rawCycleIndex + offset) % rawMaterials.size
            material = rawMaterials[cycleIndex]
        }
        val stock = node.storageInventory[material] ?: 0
        if (stock <= 0) return

        if (!deliver(node.coord, node.facing, material)) {
            node.markBlocked()
            return
        }
        node.markFlowing()
        node.emitTimerSec = 0f
        node.itemsTransferredCount++
        if (!CheatFlags.unlimitedStorage) node.storageInventory[material] = stock - 1
        if (node.multiOutputMode) node.rawCycleIndex = (cycleIndex + 1) % rawMaterials.size
    }

    private fun pruneOutputWindow() {
        while (outputTimestamps.isNotEmpty() && simTimeSec - outputTimestamps.first() > RATE_WINDOW_SEC) {
            outputTimestamps.removeFirst()
        }
    }

    private companion object {
        const val BASE_SPEED = 1.5f
        const val TURN_FACTOR = 0.75f
        const val EMIT_INTERVAL_SEC = 0.6f
        const val UNLIMITED_STOCK = 9999
        const val RATE_WINDOW_SEC = 60f
        const val MAX_STEP_SEC = 0.1f
        const val MAX_FRAME_SEC = 1f
    }
}
