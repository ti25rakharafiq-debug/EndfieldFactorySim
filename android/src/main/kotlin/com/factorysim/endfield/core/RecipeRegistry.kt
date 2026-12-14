package com.factorysim.endfield.core

object RecipeRegistry {

    val allRecipes: List<Recipe> = listOf(
        Recipe("crush_ore", MachineType.CRUSHER,
            mapOf(MaterialId.RAW_ORE to 1), MaterialId.CRUSHED_ORE, 1, 4.4f),
        Recipe("smelt_steel", MachineType.SMELTER,
            mapOf(MaterialId.CRUSHED_ORE to 2, MaterialId.RAW_COAL to 1), MaterialId.INGOT_STEEL, 1, 8.8f),
        Recipe("smelt_wafer", MachineType.SMELTER,
            mapOf(MaterialId.RAW_SILICON to 2), MaterialId.WAFER_SILICON, 1, 8.8f),
        Recipe("mold_resin", MachineType.MOLDING_MACHINE,
            mapOf(MaterialId.RAW_POLYMER to 2), MaterialId.RESIN_MOLD, 1, 6.6f),
        Recipe("mix_solvent", MachineType.CHEMICAL_MIXER,
            mapOf(MaterialId.RAW_COAL to 1, MaterialId.RAW_POLYMER to 1), MaterialId.CHEMICAL_SOLVENT, 1, 7.7f),
        Recipe("assemble_circuit", MachineType.ASSEMBLER,
            mapOf(MaterialId.WAFER_SILICON to 1, MaterialId.RESIN_MOLD to 1), MaterialId.CIRCUIT_BOARD, 1, 11.0f),
        Recipe("assemble_servo", MachineType.ASSEMBLER,
            mapOf(MaterialId.INGOT_STEEL to 2, MaterialId.CIRCUIT_BOARD to 1), MaterialId.SERVO_UNIT, 1, 13.2f),
        Recipe("assemble_battery", MachineType.ASSEMBLER,
            mapOf(MaterialId.INGOT_STEEL to 1, MaterialId.CHEMICAL_SOLVENT to 2), MaterialId.BATTERY_CELL, 1, 12.1f),
        Recipe("assemble_core", MachineType.ASSEMBLER,
            mapOf(MaterialId.SERVO_UNIT to 1, MaterialId.BATTERY_CELL to 1, MaterialId.CIRCUIT_BOARD to 1),
            MaterialId.ENDFIELD_CORE, 1, 17.6f),
        Recipe("pack_crate", MachineType.PACKAGING_MACHINE,
            mapOf(MaterialId.ENDFIELD_CORE to 1, MaterialId.RESIN_MOLD to 1), MaterialId.PACKAGED_CRATE, 1, 6.6f)
    )

    private val byIdMap: Map<String, Recipe> = allRecipes.associateBy { it.id }
    private val byOutputMap: Map<MaterialId, Recipe> = allRecipes.associateBy { it.output }

    fun getById(id: String): Recipe? = byIdMap[id]

    fun getRecipesFor(machineType: MachineType): List<Recipe> =
        allRecipes.filter { it.machineType == machineType }

    fun getRecipeProducing(material: MaterialId): Recipe? = byOutputMap[material]

    fun findCraftable(machineType: MachineType, stock: Map<MaterialId, Int>): Recipe? =
        getRecipesFor(machineType)
            .filter { recipe -> recipe.inputs.all { (material, qty) -> (stock[material] ?: 0) >= qty } }
            .maxByOrNull { it.output.tier }

    fun rawRequirements(material: MaterialId, quantity: Float = 1f): Map<MaterialId, Float> {
        val totals = mutableMapOf<MaterialId, Float>()
        accumulate(material, quantity, totals)
        return totals
    }

    private fun accumulate(material: MaterialId, quantity: Float, totals: MutableMap<MaterialId, Float>) {
        val recipe = byOutputMap[material]
        if (recipe == null) {
            totals[material] = (totals[material] ?: 0f) + quantity
            return
        }
        val batches = quantity / recipe.outputQty
        recipe.inputs.forEach { (input, qty) -> accumulate(input, qty * batches, totals) }
    }
}
