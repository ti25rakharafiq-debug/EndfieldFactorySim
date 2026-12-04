package com.factorysim.endfield.core

import com.factorysim.endfield.world.GridCoord

/* =====================================================================
 * V3 DOMAIN MODELS — Frozen V3 Contract (Akun 01/10)
 * Shared state for every V3 module. All helpers lock on V3RuntimeState
 * so callers from the libGDX render thread and Android UI callbacks
 * (Gdx.app.postRunnable / Scene2D listeners) see consistent data.
 * ===================================================================== */

object V3Tuning {
    const val FATIGUE_THRESHOLD_PERCENT: Float = 30f
    const val FATIGUE_CYCLE_MULTIPLIER: Float = 1.2f
    const val DEFAULT_ALLOWANCE_FACTOR: Float = 1.12f
    const val MAX_STAMINA_PERCENT: Float = 100f

    const val INRUSH_PEAK_MULTIPLIER: Float = 1.5f
    const val INRUSH_DURATION_SEC: Float = 3f

    const val SIX_SIGMA_DPMO: Float = 3.4f
    const val SIX_SIGMA_DEFECT_PROBABILITY: Float = SIX_SIGMA_DPMO / 1_000_000f

    const val DEFAULT_WASTE_CAPACITY: Float = 50f
    const val DEFAULT_CAPACITOR_KJ: Float = 200f
    const val DEFAULT_MAX_CAPACITOR_KJ: Float = 500f

    const val REPUTATION_MIN: Float = 0f
    const val REPUTATION_MAX: Float = 100f

    const val HISTORY_SAMPLE_PERIOD_SEC: Float = 60f
    const val MAX_HISTORY_SAMPLES: Int = 180
}

enum class GameMode(val label: String) {
    EASY("Easy"),
    MEDIUM("Medium"),
    HARDCORE("Hardcore");

    val description: String
        get() = when (this) {
            EASY -> "Sandbox terbuka tanpa penalti"
            MEDIUM -> "Kelelahan operator, downtime robot, limbah, heatmap, VSM & BGM adaptif"
            HARDCORE -> "Semua fitur Medium + cacat Six Sigma & arus inrush 150% selama 3 detik"
        }

    val hasPenalties: Boolean get() = this != EASY
    val hasOperatorFatigue: Boolean get() = this != EASY
    val hasRoboticDowntime: Boolean get() = this != EASY
    val hasWaste: Boolean get() = this != EASY
    val supportsHeatmap: Boolean get() = this != EASY
    val hasVsmAnalytics: Boolean get() = this != EASY
    val hasAdaptiveBgm: Boolean get() = this != EASY
    val hasSixSigmaDefects: Boolean get() = this == HARDCORE
    val hasInrushPeakLoad: Boolean get() = this == HARDCORE

    fun next(): GameMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class AndonState { RUNNING_GREEN, WARNING_YELLOW, BROKEN_RED, NO_POWER_GRAY }

enum class WorkerType(val label: String) {
    HUMAN("Operator"),
    ROBOT("Robotik");

    fun toggled(): WorkerType = if (this == HUMAN) ROBOT else HUMAN
}

data class WorkerAssignment(
    var type: WorkerType = WorkerType.HUMAN,
    var staminaPercent: Float = 100f,
    var allowanceFactor: Float = 1.12f,
    var uptimeSec: Float = 0f,
    var isBroken: Boolean = false,
    var repairRemainingSec: Float = 0f,
    var assignedCoord: GridCoord? = null
) {
    val isFatigued: Boolean
        get() = staminaPercent < V3Tuning.FATIGUE_THRESHOLD_PERCENT

    val isOperational: Boolean
        get() = !isBroken

    fun clampStamina() {
        staminaPercent = staminaPercent.safe().coerceIn(0f, V3Tuning.MAX_STAMINA_PERCENT)
    }

    fun restoreToFresh() {
        staminaPercent = V3Tuning.MAX_STAMINA_PERCENT
        uptimeSec = 0f
        isBroken = false
        repairRemainingSec = 0f
    }
}

data class WasteMetrics(
    var solidWasteStored: Float = 0f,
    var liquidWasteStored: Float = 0f,
    var maxWasteCapacity: Float = 50f,
    var totalProcessed: Float = 0f
) {
    val totalStored: Float
        get() = solidWasteStored + liquidWasteStored

    val fillRatio: Float
        get() = if (maxWasteCapacity <= 0f) 1f else (totalStored / maxWasteCapacity).safe().coerceIn(0f, 1f)

    val isFull: Boolean
        get() = totalStored >= maxWasteCapacity

    val freeCapacity: Float
        get() = (maxWasteCapacity - totalStored).coerceAtLeast(0f)

    fun clear() {
        solidWasteStored = 0f
        liquidWasteStored = 0f
    }
}

data class PowerGridV3State(
    var baseGeneratedKw: Float = 0f,
    var baseConsumedKw: Float = 0f,
    var inrushMultiplier: Float = 1f,
    var inrushTimerSec: Float = 0f,
    var capacitorChargeKj: Float = 200f,
    var maxCapacitorKj: Float = 500f,
    var isTripped: Boolean = false,
    var tripCooldownSec: Float = 0f
) {
    val effectiveConsumedKw: Float
        get() = baseConsumedKw * inrushMultiplier

    val netKw: Float
        get() = baseGeneratedKw - effectiveConsumedKw

    val isInrushActive: Boolean
        get() = inrushTimerSec > 0f && inrushMultiplier > 1f

    val capacitorRatio: Float
        get() = if (maxCapacitorKj <= 0f) 0f else (capacitorChargeKj / maxCapacitorKj).safe().coerceIn(0f, 1f)

    fun resetToDefaults() {
        baseGeneratedKw = 0f
        baseConsumedKw = 0f
        inrushMultiplier = 1f
        inrushTimerSec = 0f
        capacitorChargeKj = V3Tuning.DEFAULT_CAPACITOR_KJ
        maxCapacitorKj = V3Tuning.DEFAULT_MAX_CAPACITOR_KJ
        isTripped = false
        tripCooldownSec = 0f
    }
}

data class HistoricalSample(
    val minuteMark: Int,
    val outputPerMin: Float,
    val powerKw: Float,
    val wastePerMin: Float,
    val defectRatePercent: Float,
    val goodFlow: Float,
    val rejectFlow: Float
) {
    val totalFlow: Float
        get() = goodFlow + rejectFlow

    val yieldPercent: Float
        get() = if (totalFlow <= 0f) 100f else (goodFlow / totalFlow * 100f).safe()
}

object V3RuntimeState {
    var gameMode: GameMode = GameMode.EASY
    var heatmapEnabled: Boolean = false
    var audioSfxEnabled: Boolean = true
    var audioBgmEnabled: Boolean = true
    var masterVolume: Float = 0.8f
    var factoryReputation: Float = 100f
    var totalGoodItems: Int = 0
    var totalDefectItems: Int = 0
    var activeBottleneckCount: Int = 0
    val workers: MutableMap<GridCoord, WorkerAssignment> = HashMap()
    val wasteByCoord: MutableMap<GridCoord, WasteMetrics> = HashMap()
    val andonByCoord: MutableMap<GridCoord, AndonState> = HashMap()
    val defectItemIds: MutableSet<Int> = HashSet()
    val powerV3: PowerGridV3State = PowerGridV3State()
    val history: MutableList<HistoricalSample> = ArrayList()
}

private object V3HistoryAccumulator {
    var elapsedSec: Float = 0f
    var weightSec: Float = 0f
    var nextMinuteMark: Int = 1
    var sumOutput: Float = 0f
    var sumPower: Float = 0f
    var sumWaste: Float = 0f
    var sumDefect: Float = 0f
    var sumGood: Float = 0f
    var sumReject: Float = 0f

    fun clearWindow() {
        elapsedSec = 0f
        weightSec = 0f
        sumOutput = 0f
        sumPower = 0f
        sumWaste = 0f
        sumDefect = 0f
        sumGood = 0f
        sumReject = 0f
    }

    fun reset() {
        clearWindow()
        nextMinuteMark = 1
    }
}

private fun Float.safe(): Float = if (isNaN() || isInfinite()) 0f else this

inline fun <T> V3RuntimeState.locked(block: V3RuntimeState.() -> T): T =
    synchronized(this) { block() }

fun V3RuntimeState.resetAll() {
    synchronized(this) {
        factoryReputation = V3Tuning.REPUTATION_MAX
        totalGoodItems = 0
        totalDefectItems = 0
        activeBottleneckCount = 0
        workers.clear()
        wasteByCoord.clear()
        andonByCoord.clear()
        defectItemIds.clear()
        powerV3.resetToDefaults()
        history.clear()
        V3HistoryAccumulator.reset()
    }
}

fun V3RuntimeState.resetPreferences() {
    synchronized(this) {
        gameMode = GameMode.EASY
        heatmapEnabled = false
        audioSfxEnabled = true
        audioBgmEnabled = true
        masterVolume = 0.8f
    }
}

fun V3RuntimeState.effectiveCycleMultiplier(coord: GridCoord): Float {
    synchronized(this) {
        val worker = workers[coord] ?: return 1f
        if (worker.isBroken) return Float.POSITIVE_INFINITY
        if (gameMode != GameMode.EASY && worker.staminaPercent < V3Tuning.FATIGUE_THRESHOLD_PERCENT) {
            return V3Tuning.FATIGUE_CYCLE_MULTIPLIER
        }
        return 1f
    }
}

fun V3RuntimeState.recordHistoryTick(
    delta: Float,
    outputPerMin: Float,
    powerKw: Float,
    wastePerMin: Float,
    defectRatePercent: Float = currentDefectRatePercent(),
    goodFlow: Float = outputPerMin * (1f - defectRatePercent / 100f),
    rejectFlow: Float = outputPerMin * (defectRatePercent / 100f)
): HistoricalSample? {
    if (delta.isNaN() || delta.isInfinite() || delta <= 0f) return null
    synchronized(this) {
        val acc = V3HistoryAccumulator
        val period = V3Tuning.HISTORY_SAMPLE_PERIOD_SEC
        val out = outputPerMin.safe()
        val pwr = powerKw.safe()
        val wst = wastePerMin.safe()
        val dfc = defectRatePercent.safe().coerceIn(0f, 100f)
        val good = goodFlow.safe().coerceAtLeast(0f)
        val reject = rejectFlow.safe().coerceAtLeast(0f)

        var remaining = delta
        var lastSample: HistoricalSample? = null
        while (remaining > 0f) {
            val step = minOf(remaining, period - acc.elapsedSec)
            acc.sumOutput += out * step
            acc.sumPower += pwr * step
            acc.sumWaste += wst * step
            acc.sumDefect += dfc * step
            acc.sumGood += good * step
            acc.sumReject += reject * step
            acc.weightSec += step
            acc.elapsedSec += step
            remaining -= step

            if (acc.elapsedSec >= period - 1e-4f) {
                val w = if (acc.weightSec > 0f) acc.weightSec else 1f
                val sample = HistoricalSample(
                    minuteMark = acc.nextMinuteMark,
                    outputPerMin = acc.sumOutput / w,
                    powerKw = acc.sumPower / w,
                    wastePerMin = acc.sumWaste / w,
                    defectRatePercent = acc.sumDefect / w,
                    goodFlow = acc.sumGood / w,
                    rejectFlow = acc.sumReject / w
                )
                history.add(sample)
                while (history.size > V3Tuning.MAX_HISTORY_SAMPLES) history.removeAt(0)
                acc.nextMinuteMark++
                acc.clearWindow()
                lastSample = sample
            }
        }
        return lastSample
    }
}

fun V3RuntimeState.applyGameMode(mode: GameMode) {
    synchronized(this) {
        gameMode = mode
        if (!mode.hasPenalties) {
            workers.values.forEach { it.restoreToFresh() }
            wasteByCoord.values.forEach { it.clear() }
            powerV3.inrushMultiplier = 1f
            powerV3.inrushTimerSec = 0f
            powerV3.isTripped = false
            powerV3.tripCooldownSec = 0f
            heatmapEnabled = false
        }
    }
}

fun V3RuntimeState.isHeatmapActive(): Boolean =
    synchronized(this) { heatmapEnabled && gameMode.supportsHeatmap }

fun V3RuntimeState.workerAt(coord: GridCoord): WorkerAssignment? =
    synchronized(this) { workers[coord] }

fun V3RuntimeState.getOrCreateWorker(coord: GridCoord, type: WorkerType = WorkerType.HUMAN): WorkerAssignment =
    synchronized(this) {
        workers.getOrPut(coord) { WorkerAssignment(type = type, assignedCoord = coord) }
    }

fun V3RuntimeState.getOrCreateWaste(coord: GridCoord): WasteMetrics =
    synchronized(this) { wasteByCoord.getOrPut(coord) { WasteMetrics() } }

fun V3RuntimeState.andonAt(coord: GridCoord, default: AndonState = AndonState.NO_POWER_GRAY): AndonState =
    synchronized(this) { andonByCoord[coord] ?: default }

fun V3RuntimeState.setAndon(coord: GridCoord, state: AndonState) {
    synchronized(this) { andonByCoord[coord] = state }
}

fun V3RuntimeState.andonCounts(): Map<AndonState, Int> =
    synchronized(this) {
        val counts = HashMap<AndonState, Int>()
        AndonState.values().forEach { counts[it] = 0 }
        andonByCoord.values.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        counts
    }

fun V3RuntimeState.clearCoord(coord: GridCoord) {
    synchronized(this) {
        workers.remove(coord)
        wasteByCoord.remove(coord)
        andonByCoord.remove(coord)
    }
}

fun V3RuntimeState.registerGoodItem(count: Int = 1) {
    synchronized(this) { totalGoodItems += count.coerceAtLeast(0) }
}

fun V3RuntimeState.registerDefectItem(itemId: Int) {
    synchronized(this) {
        if (defectItemIds.add(itemId)) totalDefectItems++
    }
}

fun V3RuntimeState.registerDefectItem(itemId: Long) = registerDefectItem(itemId.toInt())

fun V3RuntimeState.isDefect(itemId: Int): Boolean =
    synchronized(this) { defectItemIds.contains(itemId) }

fun V3RuntimeState.isDefect(itemId: Long): Boolean = isDefect(itemId.toInt())

fun V3RuntimeState.releaseDefectItem(itemId: Int) {
    synchronized(this) { defectItemIds.remove(itemId) }
}

fun V3RuntimeState.releaseDefectItem(itemId: Long) = releaseDefectItem(itemId.toInt())

fun V3RuntimeState.currentDefectRatePercent(): Float =
    synchronized(this) {
        val total = totalGoodItems + totalDefectItems
        if (total <= 0) 0f else totalDefectItems.toFloat() / total.toFloat() * 100f
    }

fun V3RuntimeState.adjustReputation(deltaPoints: Float) {
    synchronized(this) {
        factoryReputation = (factoryReputation + deltaPoints.safe())
            .coerceIn(V3Tuning.REPUTATION_MIN, V3Tuning.REPUTATION_MAX)
    }
}

fun V3RuntimeState.totalWasteStored(): Float =
    synchronized(this) { wasteByCoord.values.fold(0f) { acc, w -> acc + w.totalStored } }

fun V3RuntimeState.latestSample(): HistoricalSample? =
    synchronized(this) { history.lastOrNull() }

fun V3RuntimeState.historySnapshot(): List<HistoricalSample> =
    synchronized(this) { ArrayList(history) }

fun V3RuntimeState.effectiveVolumeSfx(): Float =
    synchronized(this) { if (audioSfxEnabled) masterVolume.coerceIn(0f, 1f) else 0f }

fun V3RuntimeState.effectiveVolumeBgm(): Float =
    synchronized(this) { if (audioBgmEnabled) masterVolume.coerceIn(0f, 1f) else 0f }
