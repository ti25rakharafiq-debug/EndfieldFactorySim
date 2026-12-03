package com.factorysim.endfield.core

import kotlin.math.ceil
import kotlin.math.sqrt

object IndustrialMath {

    const val MIN_CYCLE_SEC = 0.01f

    fun effectiveCycleTime(standardSec: Float): Float =
        if (CheatFlags.zeroCycleTime) MIN_CYCLE_SEC else standardSec.coerceAtLeast(MIN_CYCLE_SEC)

    fun taktTimeSec(availableSec: Float, demandUnits: Float): Float =
        if (demandUnits <= 0f) 0f else availableSec / demandUnits

    fun throughputPerMin(cycleSec: Float, outputQty: Int = 1): Float =
        if (cycleSec <= 0f) 0f else 60f / cycleSec * outputQty

    fun utilization(busySec: Float, totalSec: Float): Float =
        if (totalSec <= 0f) 0f else (busySec / totalSec).coerceIn(0f, 1f)

    fun availability(runSec: Float, plannedSec: Float): Float = utilization(runSec, plannedSec)

    fun performance(standardCycleSec: Float, actualCycleSec: Float): Float =
        if (actualCycleSec <= 0f) 0f else (standardCycleSec / actualCycleSec).coerceIn(0f, 1f)

    fun quality(goodUnits: Int, totalUnits: Int): Float =
        if (totalUnits <= 0) 1f else (goodUnits.toFloat() / totalUnits).coerceIn(0f, 1f)

    fun oee(availability: Float, performance: Float, quality: Float): Float =
        availability.coerceIn(0f, 1f) * performance.coerceIn(0f, 1f) * quality.coerceIn(0f, 1f)

    fun machinesRequired(cycleSec: Float, taktSec: Float): Int =
        if (taktSec <= 0f || cycleSec <= 0f) 0 else ceil(cycleSec / taktSec - 0.0001f).toInt().coerceAtLeast(1)

    fun lineBalanceEfficiency(stationTimes: List<Float>): Float {
        val longest = stationTimes.maxOrNull() ?: return 0f
        if (longest <= 0f) return 0f
        return (stationTimes.sum() / (stationTimes.size * longest)).coerceIn(0f, 1f)
    }

    fun balanceDelay(stationTimes: List<Float>): Float =
        if (stationTimes.isEmpty()) 0f else 1f - lineBalanceEfficiency(stationTimes)

    fun smoothnessIndex(stationTimes: List<Float>): Float {
        val longest = stationTimes.maxOrNull() ?: return 0f
        var sum = 0f
        stationTimes.forEach { sum += (longest - it) * (longest - it) }
        return sqrt(sum)
    }

    fun bottleneckIndex(stationTimes: List<Float>): Int =
        stationTimes.indices.maxByOrNull { stationTimes[it] } ?: -1

    fun littlesLawWip(throughputPerSec: Float, flowTimeSec: Float): Float =
        (throughputPerSec * flowTimeSec).coerceAtLeast(0f)

    fun classify(powered: Boolean, starved: Boolean, blocked: Boolean): BottleneckStatus = when {
        !powered && !CheatFlags.infinitePower -> BottleneckStatus.NO_POWER_GRAY
        blocked -> BottleneckStatus.BOTTLENECK_RED
        starved -> BottleneckStatus.STARVED_YELLOW
        else -> BottleneckStatus.BALANCED_GREEN
    }

    fun diagnosisFor(status: BottleneckStatus): String = when (status) {
        BottleneckStatus.BALANCED_GREEN -> "Seimbang: aliran lancar."
        BottleneckStatus.STARVED_YELLOW -> "Kekurangan bahan: periksa jalur masuk."
        BottleneckStatus.BOTTLENECK_RED -> "Bottleneck: keluaran tertahan, periksa jalur atau mesin berikutnya."
        BottleneckStatus.NO_POWER_GRAY -> "Tanpa daya: sambungkan ke jaringan listrik."
    }

    fun updateMetrics(
        metrics: MachineMetrics,
        standardCycleSec: Float,
        actualCycleSec: Float,
        busySec: Float,
        totalSec: Float,
        outputQty: Int,
        powered: Boolean,
        starved: Boolean,
        blocked: Boolean
    ) {
        metrics.standardCycleTime = standardCycleSec
        metrics.actualCycleTime = actualCycleSec
        metrics.utilizationRate = utilization(busySec, totalSec)
        metrics.oeeScore = oee(metrics.utilizationRate, performance(standardCycleSec, actualCycleSec), 1f)
        metrics.status = classify(powered, starved, blocked)
        metrics.throughputPerMin =
            if (metrics.status == BottleneckStatus.NO_POWER_GRAY) 0f
            else throughputPerMin(actualCycleSec, outputQty) * metrics.utilizationRate
        metrics.diagnosis = diagnosisFor(metrics.status)
    }
}
