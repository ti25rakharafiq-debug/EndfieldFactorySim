package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord

class MachineEntity(val coord: GridCoord, val type: MachineType, var facing: Direction) {
    constructor(type: MachineType, x: Int, z: Int, facing: Direction) : this(GridCoord(x, z), type, facing)

    var activeRecipe: Recipe? = RecipeRegistry.getDefaultRecipe(type)
    val inputBuffer: MutableMap<MaterialId, Int> = mutableMapOf()
    val outputBuffer: MutableMap<MaterialId, Int> = mutableMapOf()
    var craftProgressSec: Float = 0f
    var isCrafting: Boolean = false
    var hasPowerConnection: Boolean = false
    var isPowered: Boolean
        get() = hasPowerConnection
        set(value) { hasPowerConnection = value }
    var outputNode: LogisticsNode? = null
    var powerEfficiency: Float = 1.0f
    var activeTimeWindow: Float = 0f
    var totalTimeWindow: Float = 0f
    val metrics: MachineMetrics = MachineMetrics(
        standardCycleTime = activeRecipe?.standardCycleTimeSec ?: type.baseCycleSec,
        actualCycleTime = activeRecipe?.standardCycleTimeSec ?: type.baseCycleSec
    )

    private class Sample(val dt: Float, val activeDt: Float, val produced: Int)

    private val samples = ArrayDeque<Sample>()
    private var producedInWindow: Int = 0

    fun tryAcceptInput(material: MaterialId): Boolean {
        val recipe = activeRecipe ?: return false
        if (!recipe.inputs.containsKey(material)) return false
        val current = inputBuffer[material] ?: 0
        if (current >= BUFFER_CAPACITY) return false
        inputBuffer[material] = current + 1
        return true
    }

    fun cycleNextRecipe() {
        val recipes = RecipeRegistry.getRecipesFor(type)
        if (recipes.isEmpty()) return
        val next = recipes[(recipes.indexOf(activeRecipe) + 1) % recipes.size]
        if (next == activeRecipe) return
        activeRecipe = next
        inputBuffer.keys.retainAll { next.inputs.containsKey(it) }
        outputBuffer.keys.retainAll { it == next.output }
        isCrafting = false
        craftProgressSec = 0f
        resetWindow()
    }

    internal fun recordSample(dt: Float, activeDt: Float, produced: Int) {
        samples.addLast(Sample(dt, activeDt, produced))
        totalTimeWindow += dt
        activeTimeWindow += activeDt
        producedInWindow += produced
        while (samples.size > 1 && totalTimeWindow - samples.first().dt >= WINDOW_SEC) {
            val old = samples.removeFirst()
            totalTimeWindow -= old.dt
            activeTimeWindow -= old.activeDt
            producedInWindow -= old.produced
        }
    }

    internal fun windowUtilization(): Float =
        if (totalTimeWindow > 0f) (activeTimeWindow / totalTimeWindow).coerceIn(0f, 1f) else 0f

    internal fun windowThroughputPerMin(): Float =
        if (totalTimeWindow > 0f) producedInWindow * 60f / totalTimeWindow else 0f

    private fun resetWindow() {
        samples.clear()
        activeTimeWindow = 0f
        totalTimeWindow = 0f
        producedInWindow = 0
    }

    companion object {
        const val BUFFER_CAPACITY = 10
        const val WINDOW_SEC = 15f
    }
}

internal fun FactoryGrid.cellAt(x: Int, z: Int) =
    if (x in 0 until width && z in 0 until height) getCell(GridCoord(x, z)) else null
