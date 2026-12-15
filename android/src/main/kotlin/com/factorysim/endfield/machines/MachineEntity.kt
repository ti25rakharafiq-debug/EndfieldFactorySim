package com.factorysim.endfield.machines

import com.factorysim.endfield.core.*
import com.factorysim.endfield.logistics.LogisticsNode
import com.factorysim.endfield.world.FactoryGrid
import com.factorysim.endfield.world.GridCoord

class MachineEntity(val coord: GridCoord, val type: MachineType, var facing: Direction) {
    constructor(type: MachineType, x: Int, z: Int, facing: Direction) : this(GridCoord(x, z), type, facing)

    var activeRecipe: Recipe? = RecipeRegistry.getRecipesFor(type).firstOrNull()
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
    var itemsDestroyed: Int = 0
    var processingMaterial: MaterialId? = null
    val metrics: MachineMetrics = MachineMetrics(
        standardCycleTime = activeRecipe?.standardCycleTimeSec ?: type.baseCycleSec,
        actualCycleTime = activeRecipe?.standardCycleTimeSec ?: type.baseCycleSec
    )

    private class Sample(val dt: Float, val activeDt: Float, val produced: Int)

    private val samples = ArrayDeque<Sample>()
    private var producedInWindow: Int = 0

    // ---- state animasi (presentasi saja, tidak memengaruhi simulasi), independen per mesin

    /** Waktu gerak mekanis, mengikuti craftProgressSec selama mesin aktif. */
    var animClockSec: Float = 0f
        private set

    /** 0 = diam, 1 = gerak penuh. */
    var animBlend: Float = 0f
        private set

    val isAnimating: Boolean
        get() = isCrafting && isPowered

    fun updateAnimation(delta: Float) {
        if (isAnimating) {
            animClockSec = craftProgressSec
            animBlend = (animBlend + delta * BLEND_RATE).coerceAtMost(1f)
        } else {
            // mesin mati daya langsung berhenti; mesin idle melambat halus
            animBlend = if (!isPowered) 0f else (animBlend - delta * BLEND_RATE).coerceAtLeast(0f)
        }
    }

    fun inputTotal(): Int = inputBuffer.values.sum()

    fun outputTotal(): Int = outputBuffer.values.sum()

    /** Batas simpan per material sesuai resep aktif; 0 berarti material tidak diterima. */
    internal fun inputCapacityFor(material: MaterialId): Int {
        val required = activeRecipe?.inputs?.get(material) ?: return 0
        return maxOf(2, required * 3)
    }

    fun tryAcceptInput(material: MaterialId): Boolean {
        if (type == MachineType.INCINERATOR || type == MachineType.QC_STATION) {
            if (inputTotal() >= BUFFER_CAPACITY) return false
            inputBuffer[material] = (inputBuffer[material] ?: 0) + 1
            return true
        }
        // Tanpa resep aktif atau material di luar resep -> kapasitas 0 -> ditolak.
        val capacity = inputCapacityFor(material)
        if (capacity <= 0) return false
        val current = inputBuffer[material] ?: 0
        if (current >= capacity) return false
        inputBuffer[material] = current + 1
        return true
    }

    fun takeOneInput(): MaterialId? {
        val entry = inputBuffer.entries.firstOrNull { it.value > 0 } ?: return null
        val material = entry.key
        val remaining = entry.value - 1
        if (remaining > 0) {
            inputBuffer[material] = remaining
        } else {
            inputBuffer.remove(material)
        }
        return material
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
        processingMaterial = null
        resetWindow()
    }

    internal fun recordSample(dt: Float, activeDt: Float, produced: Int) {
        samples.addLast(Sample(dt, activeDt, produced))
        totalTimeWindow += dt
        activeTimeWindow += activeDt
        producedInWindow += produced
        while (samples.size > 1 && totalTimeWindow - samples.first().dt >= WINDOW_SEC) {
            val old = samples.removeFirst()
            totalTimeWindow = (totalTimeWindow - old.dt).coerceAtLeast(0f)
            activeTimeWindow = (activeTimeWindow - old.activeDt).coerceAtLeast(0f)
            producedInWindow = (producedInWindow - old.produced).coerceAtLeast(0)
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
        private const val BLEND_RATE = 6f
    }
}

internal fun FactoryGrid.cellAt(x: Int, z: Int) = getCellXZ(x, z)
