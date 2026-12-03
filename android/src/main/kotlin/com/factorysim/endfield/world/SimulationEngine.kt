package com.factorysim.endfield.world

import com.factorysim.endfield.core.CheatFlags
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.logistics.LogisticsManager
import com.factorysim.endfield.machines.PowerGridManager
import com.factorysim.endfield.machines.ProductionProcessor

class SimulationEngine(
    val grid: FactoryGrid,
    val powerManager: PowerGridManager,
    val logisticsManager: LogisticsManager,
    val productionProcessor: ProductionProcessor
) {
    companion object {
        const val FIXED_STEP: Float = 0.05f
        private const val MAX_FRAME_DELTA: Float = 0.25f
        private const val MAX_STEPS_PER_UPDATE: Int = 240
    }

    var totalThroughputPerMin: Float = 0f
    var globalOee: Float = 0f
    var totalPowerGeneratedKw: Float = 0f
    var totalPowerConsumedKw: Float = 0f
    var elapsedSimSeconds: Float = 0f

    private var accumulator: Float = 0f

    fun update(rawDelta: Float) {
        if (CheatFlags.autoBalanceTrigger) {
            logisticsManager.clearJammedBelts()
            CheatFlags.autoBalanceTrigger = false
        }

        val multiplier = if (CheatFlags.simSpeedMultiplier > 0f) CheatFlags.simSpeedMultiplier else 0f
        val clampedDelta = rawDelta.coerceIn(0f, MAX_FRAME_DELTA)
        accumulator += clampedDelta * multiplier

        var steps = 0
        while (accumulator >= FIXED_STEP && steps < MAX_STEPS_PER_UPDATE) {
            stepOnce()
            accumulator -= FIXED_STEP
            steps++
        }
        if (steps >= MAX_STEPS_PER_UPDATE && accumulator >= FIXED_STEP) {
            accumulator = 0f
        }
        if (steps > 0) {
            refreshKpis()
        }
    }

    private fun stepOnce() {
        val machines = grid.getAllMachines()
        val nodes = grid.getAllLogistics()
        powerManager.update(machines, FIXED_STEP)
        grid.syncPowerFlags()
        productionProcessor.update(machines, FIXED_STEP)
        logisticsManager.update(nodes, FIXED_STEP)
        elapsedSimSeconds += FIXED_STEP
    }

    private fun refreshKpis() {
        totalPowerGeneratedKw = powerManager.totalGeneratedKw
        totalPowerConsumedKw = powerManager.totalConsumedKw

        var oeeSum = 0f
        var oeeCount = 0
        for (machine in grid.getAllMachines()) {
            when (machine.type) {
                MachineType.STORAGE_IN,
                MachineType.STORAGE_OUT,
                MachineType.POWER_GENERATOR,
                MachineType.POWER_POLE -> Unit
                else -> {
                    oeeSum += machine.metrics.oeeScore
                    oeeCount++
                }
            }
        }
        totalThroughputPerMin = logisticsManager.getOutputRatePerMinute()
        globalOee = if (oeeCount > 0) oeeSum / oeeCount else 0f
    }
}
