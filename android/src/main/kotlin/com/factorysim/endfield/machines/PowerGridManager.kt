package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.FactoryGrid

class PowerGridManager(private val grid: FactoryGrid) {

    var totalGeneratedKw: Float = 0f
    var totalConsumedKw: Float = 0f
    var gridSatisfactionRatio: Float = 1.0f

    fun update(machines: List<MachineEntity>, dt: Float) = updatePowerGrid()

    fun updatePowerGrid() {
        val infinite = CheatFlags.infinitePower
        for (x in 0 until grid.width) {
            for (z in 0 until grid.height) {
                grid.cellAt(x, z)?.isPowered = infinite
            }
        }

        val machines = grid.getAllMachines()
        val logistics = grid.getAllLogistics()

        if (!infinite) {
            machines
                .filter { it.type == MachineType.POWER_GENERATOR }
                .forEach { powerArea(it.coord.x, it.coord.z) }
            logistics
                .filter { it.type == MachineType.POWER_POLE }
                .forEach { powerArea(it.coord.x, it.coord.z) }
        }

        for (machine in machines) {
            machine.hasPowerConnection =
                infinite || grid.cellAt(machine.coord.x, machine.coord.z)?.isPowered == true
        }

        totalGeneratedKw =
            machines.count { it.type == MachineType.POWER_GENERATOR } * GENERATOR_OUTPUT_KW

        var consumed = 0f
        for (machine in machines) {
            if (machine.hasPowerConnection && machine.type.powerKw > 0f) {
                consumed += machine.type.powerKw
            }
        }
        totalConsumedKw = consumed

        gridSatisfactionRatio = when {
            infinite -> 1.0f
            totalConsumedKw <= 0f -> 1.0f
            else -> (totalGeneratedKw / totalConsumedKw).coerceIn(0f, 1f)
        }

        for (machine in machines) {
            machine.powerEfficiency = if (machine.hasPowerConnection) gridSatisfactionRatio else 0f
        }
    }

    private fun powerArea(centerX: Int, centerZ: Int) {
        for (x in centerX - POWER_RADIUS..centerX + POWER_RADIUS) {
            for (z in centerZ - POWER_RADIUS..centerZ + POWER_RADIUS) {
                grid.cellAt(x, z)?.isPowered = true
            }
        }
    }

    private companion object {
        const val GENERATOR_OUTPUT_KW = 120f
        const val POWER_RADIUS = 5
    }
}
