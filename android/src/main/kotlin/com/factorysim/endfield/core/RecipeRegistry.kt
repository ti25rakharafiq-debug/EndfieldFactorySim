package com.factorysim.endfield.core

object RecipeRegistry {

    val all: List<Recipe> = listOf(
        Recipe(
            id = "smelt_steel_ingot",
            machineType = MachineType.SMELTER,
            inputs = mapOf(MaterialId.RAW_ORE to 1),
            output = MaterialId.INGOT_STEEL,
            outputQty = 1,
            standardCycleTimeSec = 4.0f
        ),
        Recipe(
            id = "smelt_silicon_wafer",
            machineType = MachineType.SMELTER,
            inputs = mapOf(MaterialId.RAW_SILICON to 1),
            output = MaterialId.WAFER_SILICON,
            outputQty = 1,
            standardCycleTimeSec = 4.0f
        ),
        Recipe(
            id = "mold_resin",
            machineType = MachineType.MOLDING_MACHINE,
            inputs = mapOf(MaterialId.RAW_POLYMER to 1),
            output = MaterialId.RESIN_MOLD,
            outputQty = 1,
            standardCycleTimeSec = 5.0f
        ),
        Recipe(
            id = "mold_servo_unit",
            machineType = MachineType.MOLDING_MACHINE,
            inputs = mapOf(MaterialId.INGOT_STEEL to 1, MaterialId.RESIN_MOLD to 1),
            output = MaterialId.SERVO_UNIT,
            outputQty = 1,
            standardCycleTimeSec = 5.0f
        ),
        Recipe(
            id = "assemble_circuit_board",
            machineType = MachineType.ASSEMBLER,
            inputs = mapOf(MaterialId.WAFER_SILICON to 1, MaterialId.INGOT_STEEL to 1),
            output = MaterialId.CIRCUIT_BOARD,
            outputQty = 1,
            standardCycleTimeSec = 6.0f
        ),
        Recipe(
            id = "qc_endfield_core",
            machineType = MachineType.QC_STATION,
            inputs = mapOf(MaterialId.CIRCUIT_BOARD to 1, MaterialId.SERVO_UNIT to 1),
            output = MaterialId.ENDFIELD_CORE,
            outputQty = 1,
            standardCycleTimeSec = 8.0f
        )
    )

    fun getRecipesFor(type: MachineType): List<Recipe> =
        all.filter { it.machineType == type }

    fun getDefaultRecipe(type: MachineType): Recipe? =
        all.firstOrNull { it.machineType == type }
}
