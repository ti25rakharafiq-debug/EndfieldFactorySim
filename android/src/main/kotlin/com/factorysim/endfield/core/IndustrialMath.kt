package com.factorysim.endfield.core

object IndustrialMath {

    private const val TURN_FRICTION_PENALTY_SEC = 0.35f
    private const val ZERO_CYCLE_SEC = 0.05f

    fun calcActualCycleTime(standardSec: Float, powerEfficiency: Float): Float {
        if (CheatFlags.zeroCycleTime) return ZERO_CYCLE_SEC
        return standardSec / powerEfficiency.coerceAtLeast(0.1f)
    }

    fun calcMotionTransferTime(
        beltLengthTiles: Int,
        turnCount: Int,
        beltSpeedTilesPerSec: Float
    ): Float {
        val speed = beltSpeedTilesPerSec.coerceAtLeast(0.001f)
        val straightTime = beltLengthTiles.coerceAtLeast(0) * (1.0f / speed)
        val turnPenalty = turnCount.coerceAtLeast(0) * TURN_FRICTION_PENALTY_SEC
        return straightTime + turnPenalty
    }

    fun evaluateLineBalance(
        utilization: Float,
        inputBlocked: Boolean,
        outputBlocked: Boolean,
        hasPower: Boolean
    ): Pair<BottleneckStatus, String> {
        return when {
            !hasPower ->
                Pair(BottleneckStatus.NO_POWER_GRAY, "No Power Grid Connection / Brownout")
            outputBlocked ->
                Pair(BottleneckStatus.BOTTLENECK_RED, "Downstream Bottleneck: Output Blocked")
            inputBlocked && utilization >= 0.85f ->
                Pair(BottleneckStatus.BOTTLENECK_RED, "Capacity Bottleneck: Input Queue Full")
            utilization in 0.80f..1.0f ->
                Pair(BottleneckStatus.BALANCED_GREEN, "Line Balanced: Optimal Flow")
            else ->
                Pair(BottleneckStatus.STARVED_YELLOW, "Starved / Idle: Waiting Upstream Supply")
        }
    }

    fun calcOee(availability: Float, performance: Float, quality: Float): Float {
        return (availability * performance * quality * 100f).coerceIn(0f, 100f)
    }
}
