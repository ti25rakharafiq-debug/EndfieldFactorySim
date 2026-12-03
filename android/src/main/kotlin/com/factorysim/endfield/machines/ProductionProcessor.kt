package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.TileCell

class ProductionProcessor(private val grid: FactoryGrid) {

    fun update(machines: List<MachineEntity>, dt: Float) {
        if (dt <= 0f) return
        for (machine in machines) {
            process(machine, dt)
        }
    }

    fun tick(dt: Float) {
        update(grid.getAllMachines(), dt)
    }

    private fun process(machine: MachineEntity, dt: Float) {
        val type = machine.type
        when {
            isPowerInfrastructure(type) -> processInfrastructure(machine)
            type == MachineType.INCINERATOR -> processIncinerator(machine, dt)
            type == MachineType.QC_STATION -> processInspection(machine, dt)
            else -> processRecipe(machine, dt)
        }
    }

    private fun isPowered(machine: MachineEntity): Boolean =
        CheatFlags.infinitePower || (machine.hasPowerConnection && machine.powerEfficiency > 0f)

    private fun efficiencyOf(machine: MachineEntity): Float =
        if (CheatFlags.infinitePower) 1f else machine.powerEfficiency.coerceIn(MIN_EFFICIENCY, 1f)

    private fun actualCycle(machine: MachineEntity, standardSec: Float): Float =
        IndustrialMath.effectiveCycleTime(standardSec) / efficiencyOf(machine)

    private fun processInfrastructure(machine: MachineEntity) {
        val m = machine.metrics
        m.standardCycleTime = machine.type.baseCycleSec
        m.actualCycleTime = machine.type.baseCycleSec
        m.utilizationRate = 100f
        m.oeeScore = 100f
        m.throughputPerMin = 0f
        m.status = BottleneckStatus.BALANCED_GREEN
        m.diagnosis = when (machine.type) {
            MachineType.POWER_GENERATOR -> "Generator aktif: menyuplai 150 kW ke jaringan."
            MachineType.SOLAR_ARRAY -> "Panel surya aktif: menyuplai 80 kW ke jaringan."
            MachineType.POWER_POLE -> "Tiang aktif: menyalurkan listrik radius 5 kotak."
            MachineType.SUBSTATION -> "Gardu aktif: menyalurkan listrik radius 9 kotak."
            MachineType.BUFFER_BATTERY -> "Baterai penyangga: mengisi saat surplus, menyuplai saat defisit."
            else -> IndustrialMath.diagnosisFor(BottleneckStatus.BALANCED_GREEN)
        }
    }

    private fun processRecipe(machine: MachineEntity, dt: Float) {
        val recipe = machine.activeRecipe
        val powered = isPowered(machine)
        var activeDt = 0f
        var produced = 0
        var standard = machine.type.baseCycleSec
        var actual = standard

        if (recipe != null) {
            standard = recipe.standardCycleTimeSec
            actual = actualCycle(machine, standard)

            if (!machine.isCrafting && powered && hasInputs(machine, recipe) && hasOutputSpace(machine, recipe)) {
                consumeInputs(machine, recipe)
                machine.isCrafting = true
                machine.craftProgressSec = 0f
            }

            if (machine.isCrafting && powered) {
                machine.craftProgressSec += dt
                activeDt = dt
                if (machine.craftProgressSec >= actual) {
                    val current = machine.outputBuffer[recipe.output] ?: 0
                    machine.outputBuffer[recipe.output] = current + recipe.outputQty
                    produced = recipe.outputQty
                    machine.isCrafting = false
                    machine.craftProgressSec = 0f
                }
            }
        }

        pushOutput(machine)

        val starved: Boolean
        val blocked: Boolean
        if (recipe == null) {
            starved = true
            blocked = false
        } else {
            val inputFull = recipe.inputs.keys.any {
                (machine.inputBuffer[it] ?: 0) >= MachineEntity.BUFFER_CAPACITY
            }
            val canStart = hasInputs(machine, recipe)
            val outputBlocked = !machine.isCrafting && !hasOutputSpace(machine, recipe)
            blocked = outputBlocked || (inputFull && (machine.isCrafting || canStart))
            starved = !machine.isCrafting && !canStart && !blocked
        }
        updateMetrics(machine, dt, activeDt, produced, standard, actual, starved, blocked)
    }

    private fun processIncinerator(machine: MachineEntity, dt: Float) {
        val standard = machine.type.baseCycleSec
        val actual = actualCycle(machine, standard)
        val powered = isPowered(machine)
        var activeDt = 0f
        var produced = 0

        if (powered && machine.inputTotal() > 0) {
            machine.isCrafting = true
            machine.craftProgressSec += dt
            activeDt = dt
            if (machine.craftProgressSec >= actual) {
                machine.takeOneInput()
                machine.itemsDestroyed++
                produced = 1
                machine.craftProgressSec = 0f
                machine.isCrafting = machine.inputTotal() > 0
            }
        } else {
            machine.isCrafting = false
            if (machine.inputTotal() == 0) machine.craftProgressSec = 0f
        }

        val blocked = machine.inputTotal() >= MachineEntity.BUFFER_CAPACITY
        updateMetrics(machine, dt, activeDt, produced, standard, actual, false, blocked)
    }

    private fun processInspection(machine: MachineEntity, dt: Float) {
        val standard = machine.type.baseCycleSec
        val actual = actualCycle(machine, standard)
        val powered = isPowered(machine)
        var activeDt = 0f
        var produced = 0

        if (!machine.isCrafting && powered && machine.inputTotal() > 0 &&
            machine.outputTotal() < MachineEntity.BUFFER_CAPACITY
        ) {
            val taken = machine.takeOneInput()
            if (taken != null) {
                machine.processingMaterial = taken
                machine.isCrafting = true
                machine.craftProgressSec = 0f
            }
        }

        if (machine.isCrafting && powered) {
            machine.craftProgressSec += dt
            activeDt = dt
            if (machine.craftProgressSec >= actual) {
                val material = machine.processingMaterial
                if (material != null) {
                    machine.outputBuffer[material] = (machine.outputBuffer[material] ?: 0) + 1
                    produced = 1
                }
                machine.processingMaterial = null
                machine.isCrafting = false
                machine.craftProgressSec = 0f
            }
        }

        pushOutput(machine)

        val outputBlocked = !machine.isCrafting && machine.outputTotal() >= MachineEntity.BUFFER_CAPACITY
        val inputFull = machine.inputTotal() >= MachineEntity.BUFFER_CAPACITY
        val blocked = outputBlocked || (inputFull && !machine.isCrafting)
        val starved = !machine.isCrafting && machine.inputTotal() == 0 && !blocked
        updateMetrics(machine, dt, activeDt, produced, standard, actual, starved, blocked)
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

    private fun isBelt(type: MachineType): Boolean = when (type) {
        MachineType.CONVEYOR,
        MachineType.FAST_CONVEYOR,
        MachineType.SPLITTER,
        MachineType.MERGER,
        MachineType.UNDERGROUND_BELT -> true
        else -> false
    }

    private fun pushOutput(machine: MachineEntity) {
        if (machine.outputBuffer.isEmpty()) return
        val cell = grid.getCell(machine.coord.step(machine.facing)) ?: return
        val materials = machine.outputBuffer.keys.toList()
        for (material in materials) {
            val qty = machine.outputBuffer[material] ?: 0
            if (qty <= 0) continue
            if (deliver(machine, cell, material)) {
                val remaining = qty - 1
                if (remaining > 0) {
                    machine.outputBuffer[material] = remaining
                } else {
                    machine.outputBuffer.remove(material)
                }
                return
            }
        }
    }

    private fun deliver(machine: MachineEntity, cell: TileCell, material: MaterialId): Boolean {
        val node = cell.logistics
        if (node != null) {
            if (isBelt(node.type) && node.facing == machine.facing.opposite()) return false
            return node.tryReceiveItem(material)
        }
        val neighbor = cell.machine
        return neighbor != null && neighbor !== machine && neighbor.tryAcceptInput(material)
    }

    private fun updateMetrics(
        machine: MachineEntity,
        dt: Float,
        activeDt: Float,
        produced: Int,
        standardSec: Float,
        actualSec: Float,
        starved: Boolean,
        blocked: Boolean
    ) {
        machine.recordSample(dt, activeDt, produced)

        val utilization = machine.windowUtilization()
        val powered = isPowered(machine)
        val performance = IndustrialMath.performance(standardSec, actualSec)
        val m = machine.metrics

        m.standardCycleTime = standardSec
        m.actualCycleTime = actualSec
        m.utilizationRate = utilization * 100f
        m.oeeScore = IndustrialMath.oee(utilization, performance, 1f) * 100f
        m.throughputPerMin = machine.windowThroughputPerMin()
        m.status = IndustrialMath.classify(powered, starved, blocked)
        m.diagnosis = IndustrialMath.diagnosisFor(m.status)
    }

    private companion object {
        const val MIN_EFFICIENCY = 0.05f
    }
}
