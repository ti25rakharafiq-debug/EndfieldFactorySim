package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord

internal fun isPowerInfrastructure(type: MachineType): Boolean = when (type) {
    MachineType.POWER_GENERATOR,
    MachineType.SOLAR_ARRAY,
    MachineType.POWER_POLE,
    MachineType.SUBSTATION,
    MachineType.BUFFER_BATTERY -> true
    else -> false
}

class PowerGridManager(private val grid: FactoryGrid) {

    var totalGeneratedKw: Float = 0f
    var totalConsumedKw: Float = 0f
    var gridSatisfactionRatio: Float = 1.0f
    var batteryChargePercent: Float = 0f
    var storedEnergyKwh: Float = 0f

    fun update(machines: List<MachineEntity>, dt: Float) {
        compute(machines, grid.getAllLogistics(), dt)
    }

    fun updatePowerGrid(dt: Float = 0.05f) {
        compute(grid.getAllMachines(), grid.getAllLogistics(), dt)
    }

    private fun compute(machines: List<MachineEntity>, logistics: List<LogisticsNode>, dt: Float) {
        val infinite = CheatFlags.infinitePower
        grid.setAllPowered(infinite)

        var generated = 0f
        var batteries = 0
        for (machine in machines) {
            when (machine.type) {
                MachineType.POWER_GENERATOR -> {
                    generated += GENERATOR_OUTPUT_KW
                    if (!infinite) powerArea(machine.coord, GENERATOR_RADIUS)
                }
                MachineType.SOLAR_ARRAY -> {
                    generated += SOLAR_OUTPUT_KW
                    if (!infinite) powerArea(machine.coord, SOLAR_RADIUS)
                }
                MachineType.POWER_POLE -> if (!infinite) powerArea(machine.coord, POLE_RADIUS)
                MachineType.SUBSTATION -> if (!infinite) powerArea(machine.coord, SUBSTATION_RADIUS)
                MachineType.BUFFER_BATTERY -> batteries++
                else -> Unit
            }
        }
        if (!infinite) {
            for (node in logistics) {
                when (node.type) {
                    MachineType.POWER_POLE -> powerArea(node.coord, POLE_RADIUS)
                    MachineType.SUBSTATION -> powerArea(node.coord, SUBSTATION_RADIUS)
                    else -> Unit
                }
            }
        }

        var consumed = 0f
        for (machine in machines) {
            val infrastructure = isPowerInfrastructure(machine.type)
            val covered = grid.getCell(machine.coord)?.isPowered == true
            machine.hasPowerConnection = infinite || infrastructure || covered
            if (!infrastructure && machine.hasPowerConnection && machine.type.powerKw > 0f) {
                consumed += machine.type.powerKw
            }
        }

        totalGeneratedKw = generated
        totalConsumedKw = consumed

        val capacity = batteries * BATTERY_CAPACITY_KWH
        storedEnergyKwh = storedEnergyKwh.coerceIn(0f, capacity)
        val dtHours = if (dt > 0f) dt * ENERGY_TIME_SCALE / 3600f else 0f

        var satisfaction = 1.0f
        if (!infinite) {
            if (generated >= consumed) {
                val surplusKw = generated - consumed
                if (capacity > 0f && dtHours > 0f) {
                    storedEnergyKwh = (storedEnergyKwh + surplusKw * dtHours).coerceAtMost(capacity)
                }
                satisfaction = 1.0f
            } else {
                val deficitKw = consumed - generated
                val neededKwh = deficitKw * dtHours
                if (dtHours > 0f && storedEnergyKwh >= neededKwh) {
                    storedEnergyKwh -= neededKwh
                    satisfaction = 1.0f
                } else if (dtHours > 0f && storedEnergyKwh > 0f) {
                    val batteryKw = storedEnergyKwh / dtHours
                    storedEnergyKwh = 0f
                    satisfaction = ((generated + batteryKw) / consumed).coerceIn(0f, 1f)
                } else {
                    satisfaction = (generated / consumed).coerceIn(0f, 1f)
                }
            }
        }
        gridSatisfactionRatio = satisfaction
        batteryChargePercent =
            if (capacity > 0f) (storedEnergyKwh / capacity * 100f).coerceIn(0f, 100f) else 0f

        for (machine in machines) {
            machine.powerEfficiency = when {
                isPowerInfrastructure(machine.type) -> 1.0f
                machine.hasPowerConnection -> satisfaction
                else -> 0f
            }
        }
    }

    private fun powerArea(center: GridCoord, radius: Int) {
        for (x in center.x - radius..center.x + radius) {
            for (z in center.z - radius..center.z + radius) {
                grid.getCellXZ(x, z)?.isPowered = true
            }
        }
    }

    private companion object {
        const val GENERATOR_OUTPUT_KW = 150f
        const val SOLAR_OUTPUT_KW = 80f
        const val GENERATOR_RADIUS = 5
        const val SOLAR_RADIUS = 5
        const val POLE_RADIUS = 5
        const val SUBSTATION_RADIUS = 9
        const val BATTERY_CAPACITY_KWH = 500f
        const val ENERGY_TIME_SCALE = 60f
    }
}
