package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.FactoryGrid

class ProductionProcessor(private val grid: FactoryGrid) {

    fun update(machines: List<MachineEntity>, dt: Float) = tick(dt)

    fun tick(dt: Float) {
        if (dt <= 0f) return
        for (machine in grid.getAllMachines()) {
            process(machine, dt)
        }
    }

    private fun process(machine: MachineEntity, dt: Float) {
        val recipe = machine.activeRecipe
        var activeDt = 0f
        var produced = 0

        if (recipe != null) {
            val actualCycle = IndustrialMath.calcActualCycleTime(
                recipe.standardCycleTimeSec,
                machine.powerEfficiency
            )
            machine.metrics.standardCycleTime = recipe.standardCycleTimeSec
            machine.metrics.actualCycleTime = actualCycle

            if (!machine.isCrafting && hasInputs(machine, recipe) && hasOutputSpace(machine, recipe)) {
                consumeInputs(machine, recipe)
                machine.isCrafting = true
                machine.craftProgressSec = 0f
            }

            val powered = CheatFlags.infinitePower ||
                (machine.hasPowerConnection && machine.powerEfficiency > 0f)

            if (machine.isCrafting && powered) {
                machine.craftProgressSec += dt
                activeDt = dt
                if (machine.craftProgressSec >= actualCycle) {
                    val current = machine.outputBuffer[recipe.output] ?: 0
                    machine.outputBuffer[recipe.output] = current + recipe.outputQty
                    produced = recipe.outputQty
                    machine.isCrafting = false
                    machine.craftProgressSec = 0f
                }
            }
        }

        pushOutput(machine)
        updateMetrics(machine, dt, activeDt, produced)
    }

    private fun hasInputs(machine: MachineEntity, recipe: Recipe): Boolean =
        recipe.inputs.all { (material, qty) -> (machine.inputBuffer[material] ?: 0) >= qty }

    private fun hasOutputSpace(machine: MachineEntity, recipe: Recipe): Boolean =
        (machine.outputBuffer[recipe.output] ?: 0) + recipe.outputQty <= MachineEntity.BUFFER_CAPACITY

    private fun consumeInputs(machine: MachineEntity, recipe: Recipe) {
        for ((material, qty) in recipe.inputs) {
            val remaining = (machine.inputBuffer[material] ?: 0) - qty
            if (remaining > 0) {
                machine.inputBuffer[material] = remaining
            } else {
                machine.inputBuffer.remove(material)
            }
        }
    }

    private fun pushOutput(machine: MachineEntity) {
        val material = machine.outputBuffer.entries.firstOrNull { it.value > 0 }?.key ?: return

        val targetCoord = machine.coord.step(machine.facing)
        val cell = grid.getCell(targetCoord) ?: return
        val node = cell.logistics
        val accepted = if (node != null) {
            node.tryReceiveItem(material)
        } else {
            val neighbor = cell.machine
            neighbor != null && neighbor !== machine && neighbor.tryAcceptInput(material)
        }

        if (accepted) {
            val remaining = (machine.outputBuffer[material] ?: 0) - 1
            if (remaining > 0) {
                machine.outputBuffer[material] = remaining
            } else {
                machine.outputBuffer.remove(material)
            }
        }
    }

    private fun updateMetrics(machine: MachineEntity, dt: Float, activeDt: Float, produced: Int) {
        machine.recordSample(dt, activeDt, produced)

        val utilization = machine.windowUtilization()
        val recipe = machine.activeRecipe
        val inputFull = recipe != null && recipe.inputs.keys.any {
            (machine.inputBuffer[it] ?: 0) >= MachineEntity.BUFFER_CAPACITY
        }
        val blocked = recipe != null && !machine.isCrafting && !hasOutputSpace(machine, recipe)
        val powered = CheatFlags.infinitePower ||
            (machine.hasPowerConnection && machine.powerEfficiency > 0f)
        val performance = if (CheatFlags.infinitePower) 1f else machine.powerEfficiency.coerceIn(0f, 1f)

        machine.metrics.utilizationRate = utilization * 100f
        machine.metrics.oeeScore = IndustrialMath.calcOee(
            if (powered) 1f else 0f,
            performance,
            1f
        )
        machine.metrics.throughputPerMin = machine.windowThroughputPerMin()

        val (status, diagnosis) = IndustrialMath.evaluateLineBalance(
            utilization = utilization,
            inputBlocked = inputFull,
            outputBlocked = blocked,
            hasPower = powered
        )
        machine.metrics.status = status
        machine.metrics.diagnosis = diagnosis
    }
}
