package com.factorysim.endfield.machines

import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.BottleneckStatus
import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.WorkerAssignment
import com.factorysim.endfield.core.WorkerType
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class WorkforceMaintenanceSystem(private val grid: FactoryGrid) {

    private companion object {
        const val MAX_STAMINA = 100f
        const val LOW_STAMINA = 30f
        const val BASE_DRAIN_PER_SEC = 0.30f
        const val DRAIN_PER_KW = 0.01f
        const val MAX_LOAD_DRAIN_PER_SEC = 1.20f
        const val RECOVERY_PER_SEC = 1.50f
        const val ROBOT_SERVICE_INTERVAL_SEC = 180f
        const val ROBOT_REPAIR_SEC = 12f
    }

    private val trackedMachines = HashMap<GridCoord, MachineEntity>()

    fun update(delta: Float) {
        val dt = max(0f, delta)
        val machines = grid.getAllMachines()
        val logistics = grid.getAllLogistics()

        val machineCoords = HashSet<GridCoord>()
        val liveCoords = HashSet<GridCoord>()

        for (machine in machines) {
            val coord = machine.coord
            machineCoords.add(coord)
            liveCoords.add(coord)

            val previous = trackedMachines.put(coord, machine)
            if (previous != null && previous !== machine) {
                V3RuntimeState.workers.remove(coord)
            }

            val worker = getOrCreateWorker(coord)
            updateWorker(worker, machine, dt)
            V3RuntimeState.andonByCoord[coord] = resolveMachine(machine)
        }

        for (node in logistics) {
            val coord = node.coord
            liveCoords.add(coord)
            if (coord !in machineCoords) {
                V3RuntimeState.andonByCoord[coord] = resolveLogistics(node)
            }
        }

        trackedMachines.keys.retainAll(machineCoords)
        V3RuntimeState.workers.keys.retainAll(machineCoords)
        V3RuntimeState.andonByCoord.keys.retainAll(liveCoords)
    }

    fun assignWorker(coord: GridCoord, type: WorkerType) {
        val machine = grid.getCell(coord)?.machine ?: return
        if (V3RuntimeState.workers[coord]?.type == type) return

        V3RuntimeState.workers[coord] = WorkerAssignment(type = type, assignedCoord = coord)
        trackedMachines[coord] = machine
        V3RuntimeState.andonByCoord[coord] = resolveAndonState(coord)
    }

    fun triggerManualRepair(coord: GridCoord) {
        val worker = V3RuntimeState.workers[coord] ?: return
        if (!worker.isBroken) return
        completeRepair(worker)
        V3RuntimeState.andonByCoord[coord] = resolveAndonState(coord)
    }

    fun getWorker(coord: GridCoord): WorkerAssignment {
        V3RuntimeState.workers[coord]?.let { return it }
        return if (grid.getCell(coord)?.machine != null) {
            getOrCreateWorker(coord)
        } else {
            WorkerAssignment(assignedCoord = coord)
        }
    }

    fun resolveAndonState(coord: GridCoord): AndonState {
        val cell = grid.getCell(coord) ?: return AndonState.NO_POWER_GRAY
        cell.machine?.let { return resolveMachine(it) }
        cell.logistics?.let { return resolveLogistics(it) }
        return AndonState.NO_POWER_GRAY
    }

    private fun getOrCreateWorker(coord: GridCoord): WorkerAssignment =
        V3RuntimeState.workers.getOrPut(coord) { WorkerAssignment(assignedCoord = coord) }

    private fun updateWorker(worker: WorkerAssignment, machine: MachineEntity, dt: Float) {
        if (V3RuntimeState.gameMode == GameMode.EASY) {
            worker.staminaPercent = MAX_STAMINA
            worker.uptimeSec = 0f
            worker.isBroken = false
            worker.repairRemainingSec = 0f
            return
        }

        val active = machine.isCrafting && hasPower(machine) && !isGridTripped()

        when (worker.type) {
            WorkerType.HUMAN -> updateHuman(worker, machine, active, dt)
            WorkerType.ROBOT -> updateRobot(worker, active, dt)
        }
    }

    private fun updateHuman(
        worker: WorkerAssignment,
        machine: MachineEntity,
        active: Boolean,
        dt: Float
    ) {
        worker.isBroken = false
        worker.repairRemainingSec = 0f

        val allowance = max(1f, worker.allowanceFactor)

        if (active) {
            val load = abs(machine.type.powerKw) * max(0f, machine.powerEfficiency)
            val drain = min(MAX_LOAD_DRAIN_PER_SEC, BASE_DRAIN_PER_SEC + load * DRAIN_PER_KW)
            worker.staminaPercent -= drain / allowance * dt
            worker.uptimeSec += dt
        } else {
            worker.staminaPercent += RECOVERY_PER_SEC * allowance * dt
        }
        worker.staminaPercent = worker.staminaPercent.coerceIn(0f, MAX_STAMINA)
    }

    private fun updateRobot(worker: WorkerAssignment, active: Boolean, dt: Float) {
        worker.staminaPercent = MAX_STAMINA

        if (worker.isBroken) {
            worker.repairRemainingSec = max(0f, worker.repairRemainingSec - dt)
            if (worker.repairRemainingSec <= 0f) completeRepair(worker)
            return
        }

        if (!active) return

        worker.uptimeSec += dt
        if (worker.uptimeSec >= ROBOT_SERVICE_INTERVAL_SEC) {
            worker.isBroken = true
            worker.repairRemainingSec = ROBOT_REPAIR_SEC
        }
    }

    private fun completeRepair(worker: WorkerAssignment) {
        worker.isBroken = false
        worker.repairRemainingSec = 0f
        worker.uptimeSec = 0f
    }

    private fun isGridTripped(): Boolean =
        V3RuntimeState.gameMode != GameMode.EASY &&
            !CheatFlags.infinitePower &&
            V3RuntimeState.powerV3.isTripped

    private fun hasPower(machine: MachineEntity): Boolean =
        CheatFlags.infinitePower || machine.type.powerKw <= 0f || machine.isPowered

    private fun resolveMachine(machine: MachineEntity): AndonState {
        val worker = V3RuntimeState.workers[machine.coord]
        val strict = V3RuntimeState.gameMode != GameMode.EASY

        if (strict && worker?.isBroken == true) return AndonState.BROKEN_RED
        if (machine.type.powerKw > 0f && isGridTripped()) return AndonState.BROKEN_RED
        if (!hasPower(machine)) return AndonState.NO_POWER_GRAY

        val tired = strict &&
            worker != null &&
            worker.type == WorkerType.HUMAN &&
            worker.staminaPercent < LOW_STAMINA

        return if (tired || isStalled(machine.metrics.status)) {
            AndonState.WARNING_YELLOW
        } else {
            AndonState.RUNNING_GREEN
        }
    }

    private fun resolveLogistics(node: LogisticsNode): AndonState {
        val needsPower = node.type.powerKw > 0f
        if (needsPower && isGridTripped()) return AndonState.BROKEN_RED

        val powered = CheatFlags.infinitePower ||
            !needsPower ||
            grid.getCell(node.coord)?.isPowered == true
        if (!powered) return AndonState.NO_POWER_GRAY

        return if (node.isJammed || isStalled(node.metrics.status)) {
            AndonState.WARNING_YELLOW
        } else {
            AndonState.RUNNING_GREEN
        }
    }

    private fun isStalled(status: BottleneckStatus): Boolean =
        status == BottleneckStatus.STARVED_YELLOW || status == BottleneckStatus.BOTTLENECK_RED
}
