package com.factorysim.endfield.core

enum class Direction(val dx: Int, val dz: Int) {
    NORTH(0, -1),
    EAST(1, 0),
    SOUTH(0, 1),
    WEST(-1, 0);

    fun nextClockwise(): Direction = when (this) {
        NORTH -> EAST
        EAST -> SOUTH
        SOUTH -> WEST
        WEST -> NORTH
    }

    fun opposite(): Direction = when (this) {
        NORTH -> SOUTH
        EAST -> WEST
        SOUTH -> NORTH
        WEST -> EAST
    }
}

enum class MaterialId(val displayName: String, val tier: Int, val hexColor: String) {
    RAW_ORE("Raw Ore", 1, "#8D6E63"),
    RAW_SILICON("Raw Silicon", 1, "#90A4AE"),
    RAW_POLYMER("Raw Polymer", 1, "#7E57C2"),
    INGOT_STEEL("Steel Ingot", 2, "#B0BEC5"),
    WAFER_SILICON("Silicon Wafer", 2, "#4FC3F7"),
    RESIN_MOLD("Resin Mold", 2, "#BA68C8"),
    CIRCUIT_BOARD("Circuit Board", 3, "#66BB6A"),
    SERVO_UNIT("Servo Unit", 3, "#FFB74D"),
    ENDFIELD_CORE("Endfield Core", 3, "#FFD54F")
}

enum class MachineType(
    val displayName: String,
    val powerKw: Float,
    val baseCycleSec: Float,
    val isLogistics: Boolean
) {
    STORAGE_IN("Storage Input", 5f, 1.0f, true),
    CONVEYOR("Conveyor", 2f, 0.5f, true),
    SPLITTER("Splitter", 4f, 0.5f, true),
    MERGER("Merger", 4f, 0.5f, true),
    SMELTER("Smelter", 60f, 4.0f, false),
    MOLDING_MACHINE("Molding Machine", 75f, 5.0f, false),
    ASSEMBLER("Assembler", 90f, 6.0f, false),
    QC_STATION("QC Station", 110f, 8.0f, false),
    POWER_GENERATOR("Power Generator", -120f, 1.0f, false),
    POWER_POLE("Power Pole", 1f, 1.0f, true),
    STORAGE_OUT("Storage Output", 5f, 1.0f, true)
}

enum class BottleneckStatus {
    BALANCED_GREEN,
    STARVED_YELLOW,
    BOTTLENECK_RED,
    NO_POWER_GRAY
}

object CheatFlags {
    var unlimitedStorage: Boolean = false
    var zeroCycleTime: Boolean = false
    var infinitePower: Boolean = false
    var simSpeedMultiplier: Float = 1.0f
    var autoBalanceTrigger: Boolean = false
}

data class Recipe(
    val id: String,
    val machineType: MachineType,
    val inputs: Map<MaterialId, Int>,
    val output: MaterialId,
    val outputQty: Int,
    val standardCycleTimeSec: Float
)

data class MachineMetrics(
    var standardCycleTime: Float = 0f,
    var actualCycleTime: Float = 0f,
    var transferTimeSec: Float = 0f,
    var utilizationRate: Float = 0f,
    var oeeScore: Float = 0f,
    var throughputPerMin: Float = 0f,
    var status: BottleneckStatus = BottleneckStatus.NO_POWER_GRAY,
    var diagnosis: String = "Initializing"
)
