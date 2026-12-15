package com.factorysim.endfield.logistics

import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.IndustrialMath
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.machines.MachineEntity
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

class LogisticsManager(private val grid: FactoryGrid) {

    /**
     * Hand-off into a production machine. Return true when the machine consumed the item.
     * The machine layer must assign this; until then items wait in front of the machine.
     */
    var machineInput: (MachineEntity, MaterialId) -> Boolean = { _, _ -> false }

    private val nodes = ArrayList<LogisticsNode>()
    private val index = HashMap<Long, LogisticsNode>()
    private val deliveryTimes = ArrayDeque<Float>()
    private var clockSec = 0f

    private val rawMaterials = MaterialId.values().filter { it.tier == 1 }

    fun update(nodeList: List<LogisticsNode>, dt: Float) {
        if (nodeList !== nodes) {
            nodes.clear()
            nodes.addAll(nodeList)
        }
        tick(dt)
    }

    /** Advances the nodes last passed to update(). CheatFlags.simSpeedMultiplier is applied here. */
    fun tick(dt: Float) {
        rebuildIndex()
        val scaled = (dt * CheatFlags.simSpeedMultiplier).coerceIn(0f, MAX_FRAME_SEC)
        if (scaled <= 0f) return
        val steps = ceil(scaled / MAX_STEP_SEC).toInt().coerceAtLeast(1)
        val step = scaled / steps
        repeat(steps) { simulate(step) }
    }

    fun clearJammedBelts() {
        nodes.forEach { node ->
            if (node.isJammed) {
                node.itemsOnBelt.clear()
                node.tunnelTransit.clear()
                node.isJammed = false
                node.blockedSec = 0f
            }
        }
    }

    fun getOutputRatePerMinute(): Float {
        val span = min(clockSec, RATE_WINDOW_SEC).coerceAtLeast(MIN_RATE_SPAN_SEC)
        return deliveryTimes.size * 60f / span
    }

    /** True when [node] is the output end of a tunnel pair. */
    fun isTunnelExit(node: LogisticsNode): Boolean {
        if (node.type != MachineType.UNDERGROUND_BELT) return false
        // Tunnels in one line pair up from upstream: entrance, exit, entrance, exit, ...
        var behind = nearestTunnel(node, -1)
        var exit = false
        while (behind != null) {
            exit = !exit
            behind = nearestTunnel(behind, -1)
        }
        return exit
    }

    /** The other end of the tunnel, or null for non-tunnels and unpaired entrances. */
    fun findPairedTunnelNode(node: LogisticsNode): LogisticsNode? {
        if (node.type != MachineType.UNDERGROUND_BELT) return null
        return nearestTunnel(node, if (isTunnelExit(node)) -1 else 1)
    }

    /**
     * Travel direction of the flow entering [node] (same convention as ConveyorItem.entryDirection),
     * so the input side is the opposite of the result. Straight input wins over side inputs.
     * Returns null when nothing feeds the node.
     */
    fun resolveIncomingDirection(node: LogisticsNode): Direction? {
        if (isTunnelExit(node)) return node.facing
        val preference = listOf(
            node.facing,
            node.facing.nextClockwise(),
            node.facing.nextClockwise().opposite(),
            node.facing.opposite()
        )
        return preference.firstOrNull { travel ->
            !(node.isBeltLike && travel == node.facing.opposite()) && feedsInto(node, travel)
        }
    }

    private fun feedsInto(node: LogisticsNode, travel: Direction): Boolean {
        val cell = grid.getCellXZ(node.coord.x - travel.dx, node.coord.z - travel.dz) ?: return false
        val feeder = cell.logistics
        if (feeder != null) {
            return travel in feeder.getOutputDirections() && findTunnelExit(feeder) == null
        }
        val machine = cell.machine ?: return false
        return machine.facing == travel && machine.type !in NON_PRODUCERS
    }

    /** Nearest same-facing tunnel within range; [sign] is 1 for downstream, -1 for upstream. */
    private fun nearestTunnel(from: LogisticsNode, sign: Int): LogisticsNode? {
        for (distance in 1..TUNNEL_RANGE) {
            val offset = distance * sign
            val candidate = grid.getCellXZ(
                from.coord.x + from.facing.dx * offset,
                from.coord.z + from.facing.dz * offset
            )?.logistics ?: continue
            if (candidate.type == MachineType.UNDERGROUND_BELT && candidate.facing == from.facing) {
                return candidate
            }
        }
        return null
    }

    private fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)

    private fun key(coord: GridCoord): Long = key(coord.x, coord.z)

    private fun nodeAt(from: LogisticsNode, direction: Direction, distance: Int = 1): LogisticsNode? =
        index[key(from.coord.x + direction.dx * distance, from.coord.z + direction.dz * distance)]

    private fun rebuildIndex() {
        index.clear()
        nodes.forEach { index[key(it.coord)] = it }
        nodes.forEach { it.nextNode = nodeAt(it, it.facing) }
    }

    private fun speedOf(type: MachineType): Float =
        if (type == MachineType.FAST_CONVEYOR) FAST_SPEED else BELT_SPEED

    private fun simulate(dt: Float) {
        clockSec += dt
        nodes.forEach { advance(it, dt) }
        nodes.forEach { advanceTunnel(it, dt) }
        nodes.forEach { node ->
            if (node.type == MachineType.STORAGE_IN) emit(node, dt)
            else if (node.isBeltLike) discharge(node, dt)
        }
        recordDeliveries()
        nodes.forEach { refreshMetrics(it, dt) }
    }

    private fun advance(node: LogisticsNode, dt: Float) {
        val speed = speedOf(node.type)
        var limit = 1f
        node.itemsOnBelt.forEach { item ->
            val target = min(item.progress + speed * dt, limit)
            if (target > item.progress) item.progress = target
            item.elapsedTransferSec += dt
            limit = (item.progress - LogisticsNode.ITEM_SPACING).coerceAtLeast(0f)
        }
    }

    private fun advanceTunnel(node: LogisticsNode, dt: Float) {
        val transit = node.tunnelTransit
        if (transit.isEmpty()) return
        transit.forEach {
            it.remainingSec -= dt
            it.item.elapsedTransferSec += dt
        }
        val head = transit.first()
        val exit = findTunnelExit(node)
        if (exit == null) {
            // The pair was removed or rotated: resurface at this node so the item is not lost.
            if (node.canAcceptItem()) {
                transit.removeAt(0)
                node.accept(head.item, node.facing)
            }
            return
        }
        if (head.remainingSec <= 0f && handOver(head.item, exit, node.facing)) transit.removeAt(0)
    }

    private fun enterTunnel(entrance: LogisticsNode, exit: LogisticsNode, item: ConveyorItem): Boolean {
        val distance = abs(exit.coord.x - entrance.coord.x) + abs(exit.coord.z - entrance.coord.z)
        // Bounded like a surface belt of the same length, so a blocked exit backs up the entrance.
        if (entrance.tunnelTransit.size > distance * LogisticsNode.BELT_CAPACITY) return false
        val totalSec = distance.toFloat() / speedOf(entrance.type)
        item.exitDirection = entrance.facing
        entrance.tunnelTransit.add(TunnelTransit(item, totalSec))
        return true
    }

    private fun discharge(node: LogisticsNode, dt: Float) {
        val head = node.itemsOnBelt.firstOrNull()
        if (head == null || head.progress < 1f) {
            node.blockedSec = 0f
            node.isJammed = false
            return
        }
        if (moveHead(node, head)) {
            node.itemsOnBelt.removeAt(0)
            node.itemsTransferredCount++
            node.metrics.transferTimeSec = head.elapsedTransferSec
            node.blockedSec = 0f
            node.isJammed = false
        } else {
            feedMissingInput(node, head)
            node.blockedSec += dt
            node.isJammed = node.blockedSec >= JAM_THRESHOLD_SEC
        }
    }

    /**
     * Anti-deadlock: kepala sabuk ditolak karena jatah materialnya penuh, sementara mesin tidak bisa
     * mulai karena material lain tertahan di belakangnya. Ambil SATU unit material yang kurang itu
     * dari jalur pemasok. Tidak ada item yang dibuang dan batas buffer tetap dipatuhi.
     */
    private fun feedMissingInput(intake: LogisticsNode, head: ConveyorItem) {
        val machine = intake.targetMachine ?: return
        val recipe = machine.activeRecipe ?: return
        if (machine.isCrafting) return
        if ((machine.inputBuffer[head.material] ?: 0) < machine.inputCapacityFor(head.material)) return
        val missing = recipe.inputs
            .filter { (material, qty) -> (machine.inputBuffer[material] ?: 0) < qty }
            .keys
        if (missing.isEmpty()) return

        // Telusuri ke hulu, mulai dari yang paling dekat dengan mesin.
        val queue = ArrayDeque<LogisticsNode>()
        val visited = HashSet<LogisticsNode>()
        queue.add(intake)
        visited.add(intake)
        while (queue.isNotEmpty() && visited.size <= MAX_PULL_NODES) {
            val node = queue.removeFirst()
            if (node.type == MachineType.STORAGE_IN) {
                if (pullFromSource(node, machine, missing)) return
                continue
            }

            val onBelt = node.itemsOnBelt.indexOfFirst { it.material in missing }
            if (onBelt >= 0 && machineInput(machine, node.itemsOnBelt[onBelt].material)) {
                node.itemsOnBelt.removeAt(onBelt)
                node.itemsTransferredCount++
                return
            }
            val underground = node.tunnelTransit.indexOfFirst { it.item.material in missing }
            if (underground >= 0 && machineInput(machine, node.tunnelTransit[underground].item.material)) {
                node.tunnelTransit.removeAt(underground)
                return
            }

            for (travel in Direction.values()) {
                if (node.isBeltLike && travel == node.facing.opposite()) continue
                val feeder = nodeAt(node, travel.opposite())
                if (feeder != null) {
                    if (travel in feeder.getOutputDirections() && findTunnelExit(feeder) == null &&
                        visited.add(feeder)
                    ) {
                        queue.add(feeder)
                    }
                    continue
                }
                val producer = grid.getCellXZ(node.coord.x - travel.dx, node.coord.z - travel.dz)?.machine
                if (producer != null && producer !== machine && producer.facing == travel &&
                    pullFromProducer(producer, machine, missing)
                ) {
                    return
                }
            }
            if (isTunnelExit(node)) {
                val entrance = findPairedTunnelNode(node)
                if (entrance != null && visited.add(entrance)) queue.add(entrance)
            }
        }
    }

    /** Sumber yang menempel langsung ke Merger tidak punya sabuk pemasok untuk ditelusuri. */
    private fun pullFromSource(source: LogisticsNode, machine: MachineEntity, missing: Set<MaterialId>): Boolean {
        if (source.sourceTimerSec < IndustrialMath.effectiveCycleTime(source.type.baseCycleSec)) return false
        val material =
            if (source.multiOutputMode) missing.firstOrNull { it in rawMaterials }
            else source.selectedSourceMaterial.takeIf { it in missing }
        if (material == null || !machineInput(machine, material)) return false
        source.sourceTimerSec = 0f
        source.itemsTransferredCount++
        return true
    }

    private fun pullFromProducer(producer: MachineEntity, machine: MachineEntity, missing: Set<MaterialId>): Boolean {
        val material = missing.firstOrNull { (producer.outputBuffer[it] ?: 0) > 0 } ?: return false
        if (!machineInput(machine, material)) return false
        val remaining = (producer.outputBuffer[material] ?: 0) - 1
        if (remaining > 0) producer.outputBuffer[material] = remaining else producer.outputBuffer.remove(material)
        return true
    }

    private fun moveHead(node: LogisticsNode, head: ConveyorItem): Boolean {
        if (node.type == MachineType.UNDERGROUND_BELT) {
            val exit = findTunnelExit(node)
            if (exit != null) return enterTunnel(node, exit, head)
        }
        val machine = node.targetMachine
        if (machine != null && machineInput(machine, head.material)) return true
        val outputs = node.getOutputDirections()
        for (offset in outputs.indices) {
            val slot = (node.outputCursor + offset) % outputs.size
            val direction = outputs[slot]
            val target = nodeAt(node, direction) ?: continue
            head.exitDirection = direction
            if (handOver(head, target, direction)) {
                node.outputCursor = (slot + 1) % outputs.size
                return true
            }
        }
        return false
    }

    /** Exit fed by [entrance]; an exit is never treated as the entrance of the next pair. */
    private fun findTunnelExit(entrance: LogisticsNode): LogisticsNode? =
        if (isTunnelExit(entrance)) null else findPairedTunnelNode(entrance)

    private fun handOver(item: ConveyorItem, target: LogisticsNode, travel: Direction): Boolean {
        if (target.isBeltLike && target.facing == travel.opposite()) return false
        if (!target.canAcceptItem()) return false
        if (target.type == MachineType.MERGER) {
            if (target.lastMergeInput == travel && hasOtherWaitingInput(target, travel)) return false
            target.lastMergeInput = travel
        }
        target.accept(item, travel)
        return true
    }

    private fun hasOtherWaitingInput(merger: LogisticsNode, current: Direction): Boolean =
        Direction.values().any { travel ->
            if (travel == current || travel == merger.facing.opposite()) {
                false
            } else {
                val feeder = nodeAt(merger, travel.opposite())
                val head = feeder?.itemsOnBelt?.firstOrNull()
                feeder != null && head != null && head.progress >= 1f &&
                    travel in feeder.getOutputDirections() && findTunnelExit(feeder) == null
            }
        }

    private fun emit(source: LogisticsNode, dt: Float) {
        val interval = IndustrialMath.effectiveCycleTime(source.type.baseCycleSec)
        source.sourceTimerSec = min(source.sourceTimerSec + dt, interval)
        if (source.sourceTimerSec < interval) return

        val material =
            if (source.multiOutputMode) rawMaterials[source.sourceCursor % rawMaterials.size]
            else source.selectedSourceMaterial
        val item = ConveyorItem(LogisticsNode.nextItemId(), material, 0f, source.facing, source.facing)

        if (moveFromSource(source, item)) {
            source.sourceTimerSec = 0f
            source.sourceCursor = (source.sourceCursor + 1) % rawMaterials.size
            source.itemsTransferredCount++
            source.blockedSec = 0f
        } else {
            source.blockedSec += dt
        }
    }

    private fun moveFromSource(source: LogisticsNode, item: ConveyorItem): Boolean {
        val machine = source.targetMachine
        if (machine != null && machineInput(machine, item.material)) return true
        val outputs = source.getOutputDirections()
        for (offset in outputs.indices) {
            val slot = (source.outputCursor + offset) % outputs.size
            val direction = outputs[slot]
            val target = nodeAt(source, direction) ?: continue
            item.exitDirection = direction
            if (handOver(item, target, direction)) {
                source.outputCursor = (slot + 1) % outputs.size
                return true
            }
        }
        return false
    }

    private fun recordDeliveries() {
        nodes.forEach { node ->
            if (node.type == MachineType.STORAGE_OUT) {
                repeat(node.itemsTransferredCount - node.countedForRate) { deliveryTimes.addLast(clockSec) }
                node.countedForRate = node.itemsTransferredCount
            }
        }
        while (deliveryTimes.isNotEmpty() && clockSec - deliveryTimes.first() > RATE_WINDOW_SEC) {
            deliveryTimes.removeFirst()
        }
    }

    private fun refreshMetrics(node: LogisticsNode, dt: Float) {
        if (!node.type.isLogistics) return
        val metrics = node.metrics
        metrics.standardCycleTime =
            if (node.isBeltLike) 1f / speedOf(node.type) else node.type.baseCycleSec

        node.windowSec += dt
        if (node.windowSec >= NODE_WINDOW_SEC) {
            val moved = node.itemsTransferredCount - node.windowStartCount
            metrics.throughputPerMin = moved * 60f / node.windowSec
            metrics.actualCycleTime = if (moved > 0) node.windowSec / moved else 0f
            node.windowSec = 0f
            node.windowStartCount = node.itemsTransferredCount
        }

        val blocked = node.blockedSec >= JAM_THRESHOLD_SEC ||
            (node.type == MachineType.STORAGE_OUT && !node.canAcceptItem())
        val idle = when {
            node.isBeltLike -> node.itemsOnBelt.isEmpty() && node.tunnelTransit.isEmpty()
            node.type == MachineType.STORAGE_OUT -> node.itemsTransferredCount == 0
            else -> false
        }
        metrics.status = when {
            blocked -> BottleneckStatus.BOTTLENECK_RED
            idle -> BottleneckStatus.STARVED_YELLOW
            else -> BottleneckStatus.BALANCED_GREEN
        }
        // Skala 0..100, sama dengan ProductionProcessor.
        metrics.utilizationRate =
            if (node.isBeltLike) {
                (node.itemsOnBelt.size * 100f / LogisticsNode.BELT_CAPACITY).coerceIn(0f, 100f)
            } else if (idle || blocked) 0f else 100f
        metrics.oeeScore = IndustrialMath.oee(
            if (blocked) 0f else 1f,
            if (metrics.actualCycleTime > 0f) {
                IndustrialMath.performance(metrics.standardCycleTime, metrics.actualCycleTime)
            } else 0f,
            1f
        ) * 100f
        metrics.diagnosis = IndustrialMath.diagnosisFor(metrics.status)
    }

    private companion object {
        const val BELT_SPEED = 0.68f
        const val FAST_SPEED = 1.45f
        const val TUNNEL_RANGE = 4
        const val MAX_STEP_SEC = 0.05f
        const val MAX_FRAME_SEC = 2.0f
        const val JAM_THRESHOLD_SEC = 3.0f
        const val RATE_WINDOW_SEC = 60f
        const val MIN_RATE_SPAN_SEC = 10f
        const val NODE_WINDOW_SEC = 5f
        const val MAX_PULL_NODES = 128
        val NON_PRODUCERS = setOf(
            MachineType.POWER_GENERATOR,
            MachineType.SOLAR_ARRAY,
            MachineType.BUFFER_BATTERY,
            MachineType.POWER_POLE
        )
    }
}
