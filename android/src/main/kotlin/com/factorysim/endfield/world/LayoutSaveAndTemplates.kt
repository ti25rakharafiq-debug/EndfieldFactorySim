package com.factorysim.endfield.world

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.JsonReader
import com.badlogic.gdx.utils.JsonValue
import com.badlogic.gdx.utils.JsonWriter
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.Direction
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.HistoricalSample
import com.factorysim.endfield.core.MachineType
import com.factorysim.endfield.core.MaterialId
import com.factorysim.endfield.core.RecipeRegistry
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.WasteMetrics
import com.factorysim.endfield.core.WorkerAssignment
import com.factorysim.endfield.core.WorkerType
import com.factorysim.endfield.core.resetAll
import java.io.StringWriter

enum class FactoryTemplateId(val title: String, val category: String, val description: String) {
    UTILITY_PACK("Paket Utilitas Lengkap", "Infrastruktur", "Generator, Gardu Induk, Baterai & Tiang Listrik"),
    METAL_LINE("Jalur Pengolahan Logam", "Produksi", "Gudang Bijih + Batubara -> Crusher -> Smelter -> Molding"),
    POLYMER_LINE("Jalur Polimer & Kimia", "Produksi", "Gudang Polimer + Silikon -> Mixer -> Assembler"),
    WASTE_PLANT("Unit Pengolahan Limbah", "Utilitas", "Jalur pembuangan menuju Incinerator & QC Reject"),
    FULL_END_TO_END("Pabrik Terpadu End-to-End", "Infrastruktur Utuh", "Storage In -> Produksi -> Assembler -> Packaging -> QC -> Storage Out")
}

object LayoutSaveAndTemplates {

    private const val TAG = "LayoutSave"
    private const val VERSION = 3

    private data class SavedPiece(
        val coord: GridCoord,
        val type: MachineType,
        val facing: Direction,
        val isMachine: Boolean,
        val recipeIndex: Int = -1,
        val source: MaterialId? = null,
        val multiOutput: Boolean = false
    )

    fun saveLayout(grid: FactoryGrid, slotName: String = "autosave"): Boolean = try {
        val out = StringWriter()
        val w = JsonWriter(out)
        w.setOutputType(JsonWriter.OutputType.json)
        w.`object`()
        w.set("version", VERSION)
        w.set("width", grid.width)
        w.set("height", grid.height)
        w.set("gameMode", V3RuntimeState.gameMode.name)

        w.array("machines")
        for (m in grid.getAllMachines()) {
            val recipeIndex = RecipeRegistry.getRecipesFor(m.type).indexOfFirst { it.id == m.activeRecipe?.id }
            w.`object`()
            writeCoord(w, m.coord)
            w.set("type", m.type.name)
            w.set("facing", m.facing.name)
            w.set("activeRecipeIndex", recipeIndex)
            w.pop()
        }
        w.pop()

        w.array("logistics")
        for (n in grid.getAllLogistics()) {
            w.`object`()
            writeCoord(w, n.coord)
            w.set("type", n.type.name)
            w.set("facing", n.facing.name)
            w.set("selectedSourceMaterial", n.selectedSourceMaterial.name)
            w.set("multiOutputMode", n.multiOutputMode)
            w.pop()
        }
        w.pop()

        writeRuntime(w)
        w.pop()
        w.close()

        val target = slotFile(slotName)
        val temp = Gdx.files.local(target.path() + ".tmp")
        temp.writeString(out.toString(), false, "UTF-8")
        temp.moveTo(target)
        true
    } catch (e: Exception) {
        Gdx.app.error(TAG, "Gagal menyimpan layout '$slotName'", e)
        false
    }

    private fun writeRuntime(w: JsonWriter) {
        val s = V3RuntimeState
        w.`object`("runtime")
        w.set("heatmapEnabled", s.heatmapEnabled)
        w.set("audioSfxEnabled", s.audioSfxEnabled)
        w.set("audioBgmEnabled", s.audioBgmEnabled)
        w.set("masterVolume", s.masterVolume.safe())
        w.set("factoryReputation", s.factoryReputation.safe())
        w.set("totalGoodItems", s.totalGoodItems)
        w.set("totalDefectItems", s.totalDefectItems)
        w.set("activeBottleneckCount", s.activeBottleneckCount)

        w.array("workers")
        for ((coord, a) in s.workers) {
            w.`object`()
            writeCoord(w, coord)
            w.set("type", a.type.name)
            w.set("stamina", a.staminaPercent.safe())
            w.set("allowance", a.allowanceFactor.safe())
            w.set("uptime", a.uptimeSec.safe())
            w.set("broken", a.isBroken)
            w.set("repair", a.repairRemainingSec.safe())
            a.assignedCoord?.let {
                w.set("assignedX", it.x)
                w.set("assignedZ", it.z)
            }
            w.pop()
        }
        w.pop()

        w.array("waste")
        for ((coord, m) in s.wasteByCoord) {
            w.`object`()
            writeCoord(w, coord)
            w.set("solid", m.solidWasteStored.safe())
            w.set("liquid", m.liquidWasteStored.safe())
            w.set("capacity", m.maxWasteCapacity.safe())
            w.set("processed", m.totalProcessed.safe())
            w.pop()
        }
        w.pop()

        w.array("andon")
        for ((coord, state) in s.andonByCoord) {
            w.`object`()
            writeCoord(w, coord)
            w.set("state", state.name)
            w.pop()
        }
        w.pop()

        w.array("defectItemIds")
        for (id in s.defectItemIds) w.value(id)
        w.pop()

        val p = s.powerV3
        w.`object`("power")
        w.set("generated", p.baseGeneratedKw.safe())
        w.set("consumed", p.baseConsumedKw.safe())
        w.set("inrushMultiplier", p.inrushMultiplier.safe())
        w.set("inrushTimer", p.inrushTimerSec.safe())
        w.set("capacitor", p.capacitorChargeKj.safe())
        w.set("maxCapacitor", p.maxCapacitorKj.safe())
        w.set("tripped", p.isTripped)
        w.set("tripCooldown", p.tripCooldownSec.safe())
        w.pop()

        w.array("history")
        for (h in s.history) {
            w.`object`()
            w.set("minute", h.minuteMark)
            w.set("output", h.outputPerMin.safe())
            w.set("power", h.powerKw.safe())
            w.set("waste", h.wastePerMin.safe())
            w.set("defectRate", h.defectRatePercent.safe())
            w.set("good", h.goodFlow.safe())
            w.set("reject", h.rejectFlow.safe())
            w.pop()
        }
        w.pop()
        w.pop()
    }

    fun loadLayout(grid: FactoryGrid, slotName: String = "autosave"): Boolean = try {
        val file = slotFile(slotName)
        if (!file.exists()) {
            false
        } else {
            val root = JsonReader().parse(file.readString("UTF-8"))
            val machines = root.get("machines") ?: error("Bagian 'machines' tidak ada")
            val logistics = root.get("logistics") ?: error("Bagian 'logistics' tidak ada")
            val pieces = machines.map { readPiece(grid, it, true) } +
                logistics.map { readPiece(grid, it, false) }

            resetToEmptyGround(grid)
            var restored = 0
            for (piece in pieces) {
                if (restorePiece(grid, piece)) restored++
                else Gdx.app.error(TAG, "Gagal menempatkan ${piece.type.name} di ${piece.coord}")
            }
            V3RuntimeState.gameMode =
                enumByName<GameMode>(root.getString("gameMode", "")) ?: GameMode.EASY
            root.get("runtime")?.let { readRuntime(it) }
            grid.syncPowerFlags()
            restored == pieces.size
        }
    } catch (e: Exception) {
        Gdx.app.error(TAG, "Gagal memuat layout '$slotName'", e)
        false
    }

    private fun readPiece(grid: FactoryGrid, v: JsonValue, isMachine: Boolean): SavedPiece {
        val coord = readCoord(v)
        require(grid.isValid(coord)) { "Koordinat di luar grid: $coord" }
        return SavedPiece(
            coord = coord,
            type = enumByName<MachineType>(v.getString("type", "")) ?: error("Tipe tidak dikenal di $coord"),
            facing = enumByName<Direction>(v.getString("facing", "")) ?: error("Arah tidak dikenal di $coord"),
            isMachine = isMachine,
            recipeIndex = v.getInt("activeRecipeIndex", -1),
            source = enumByName<MaterialId>(v.getString("selectedSourceMaterial", "")),
            multiOutput = v.getBoolean("multiOutputMode", false)
        )
    }

    private fun restorePiece(grid: FactoryGrid, piece: SavedPiece): Boolean {
        if (!grid.placeBuilding(piece.coord, piece.type, piece.facing)) return false
        val cell = grid.getCell(piece.coord) ?: return false
        if (piece.isMachine) {
            val machine = cell.machine ?: return false
            machine.facing = piece.facing
            RecipeRegistry.getRecipesFor(piece.type).getOrNull(piece.recipeIndex)?.let {
                machine.activeRecipe = it
            }
        } else {
            val node = cell.logistics ?: return false
            node.facing = piece.facing
            piece.source?.let { node.selectedSourceMaterial = it }
            node.multiOutputMode = piece.multiOutput
        }
        return true
    }

    private fun readRuntime(r: JsonValue) {
        val s = V3RuntimeState
        s.heatmapEnabled = r.getBoolean("heatmapEnabled", false)
        s.audioSfxEnabled = r.getBoolean("audioSfxEnabled", true)
        s.audioBgmEnabled = r.getBoolean("audioBgmEnabled", true)
        s.masterVolume = r.getFloat("masterVolume", 0.8f)
        s.factoryReputation = r.getFloat("factoryReputation", 100f)
        s.totalGoodItems = r.getInt("totalGoodItems", 0)
        s.totalDefectItems = r.getInt("totalDefectItems", 0)
        s.activeBottleneckCount = r.getInt("activeBottleneckCount", 0)

        s.workers.clear()
        r.get("workers")?.forEach { v ->
            val assigned = if (v.has("assignedX")) {
                GridCoord(v.getInt("assignedX", 0), v.getInt("assignedZ", 0))
            } else null
            s.workers[readCoord(v)] = WorkerAssignment(
                type = enumByName<WorkerType>(v.getString("type", "")) ?: WorkerType.HUMAN,
                staminaPercent = v.getFloat("stamina", 100f),
                allowanceFactor = v.getFloat("allowance", 1.12f),
                uptimeSec = v.getFloat("uptime", 0f),
                isBroken = v.getBoolean("broken", false),
                repairRemainingSec = v.getFloat("repair", 0f),
                assignedCoord = assigned
            )
        }

        s.wasteByCoord.clear()
        r.get("waste")?.forEach { v ->
            s.wasteByCoord[readCoord(v)] = WasteMetrics(
                solidWasteStored = v.getFloat("solid", 0f),
                liquidWasteStored = v.getFloat("liquid", 0f),
                maxWasteCapacity = v.getFloat("capacity", 50f),
                totalProcessed = v.getFloat("processed", 0f)
            )
        }

        s.andonByCoord.clear()
        r.get("andon")?.forEach { v ->
            enumByName<AndonState>(v.getString("state", ""))?.let { s.andonByCoord[readCoord(v)] = it }
        }

        s.defectItemIds.clear()
        r.get("defectItemIds")?.forEach { s.defectItemIds.add(it.asInt()) }

        r.get("power")?.let { v ->
            val p = s.powerV3
            p.baseGeneratedKw = v.getFloat("generated", 0f)
            p.baseConsumedKw = v.getFloat("consumed", 0f)
            p.inrushMultiplier = v.getFloat("inrushMultiplier", 1f)
            p.inrushTimerSec = v.getFloat("inrushTimer", 0f)
            p.capacitorChargeKj = v.getFloat("capacitor", 200f)
            p.maxCapacitorKj = v.getFloat("maxCapacitor", 500f)
            p.isTripped = v.getBoolean("tripped", false)
            p.tripCooldownSec = v.getFloat("tripCooldown", 0f)
        }

        s.history.clear()
        r.get("history")?.forEach { v ->
            s.history.add(
                HistoricalSample(
                    minuteMark = v.getInt("minute", 0),
                    outputPerMin = v.getFloat("output", 0f),
                    powerKw = v.getFloat("power", 0f),
                    wastePerMin = v.getFloat("waste", 0f),
                    defectRatePercent = v.getFloat("defectRate", 0f),
                    goodFlow = v.getFloat("good", 0f),
                    rejectFlow = v.getFloat("reject", 0f)
                )
            )
        }
    }

    fun hasSavedLayout(slotName: String = "autosave"): Boolean =
        try {
            slotFile(slotName).exists()
        } catch (e: Exception) {
            false
        }

    fun resetToEmptyGround(grid: FactoryGrid) {
        clearGrid(grid)
        V3RuntimeState.resetAll()
    }

    private fun clearGrid(grid: FactoryGrid) {
        grid.clearAll()
        val leftovers = grid.getAllMachines().map { it.coord } + grid.getAllLogistics().map { it.coord }
        leftovers.forEach { grid.removeBuilding(it) }
        grid.syncPowerFlags()
    }

    private fun clearTileState() {
        V3RuntimeState.workers.clear()
        V3RuntimeState.wasteByCoord.clear()
        V3RuntimeState.andonByCoord.clear()
        V3RuntimeState.defectItemIds.clear()
        V3RuntimeState.activeBottleneckCount = 0
    }

    private enum class Part(val names: List<String>, val words: List<Set<String>>) {
        STORAGE_IN(
            listOf("STORAGE_IN", "STORAGE_INPUT", "INPUT_STORAGE", "STORAGE_SOURCE", "WAREHOUSE_IN"),
            listOf(setOf("storage", "gudang", "warehouse"), setOf("in", "input", "source", "masuk"))
        ),
        STORAGE_OUT(
            listOf("STORAGE_OUT", "STORAGE_OUTPUT", "OUTPUT_STORAGE", "STORAGE_SINK", "WAREHOUSE_OUT"),
            listOf(setOf("storage", "gudang", "warehouse"), setOf("out", "output", "sink", "keluar"))
        ),
        CONVEYOR(listOf("CONVEYOR", "CONVEYOR_BELT", "BELT"), listOf(setOf("conveyor", "belt"))),
        SPLITTER(listOf("SPLITTER", "CONVEYOR_SPLITTER"), listOf(setOf("splitter"))),
        CRUSHER(listOf("CRUSHER"), listOf(setOf("crusher"))),
        SMELTER(listOf("SMELTER", "FURNACE"), listOf(setOf("smelter", "furnace"))),
        MOLDER(listOf("MOLDING_MACHINE", "MOLDER", "MOLDING"), listOf(setOf("molding", "molder", "moulding"))),
        MIXER(listOf("CHEMICAL_MIXER", "CHEM_MIXER", "MIXER"), listOf(setOf("mixer"))),
        ASSEMBLER(listOf("ASSEMBLER"), listOf(setOf("assembler"))),
        PACKAGER(listOf("PACKAGING_MACHINE", "PACKAGER", "PACKAGING"), listOf(setOf("packaging", "packager"))),
        QC(listOf("QC_STATION", "QUALITY_CONTROL", "QC", "INSPECTION_STATION"), listOf(setOf("qc", "quality", "inspection"))),
        INCINERATOR(listOf("INCINERATOR"), listOf(setOf("incinerator"))),
        GENERATOR(listOf("POWER_GENERATOR", "GENERATOR"), listOf(setOf("generator"))),
        SUBSTATION(listOf("SUBSTATION", "POWER_SUBSTATION"), listOf(setOf("substation", "gardu"))),
        BATTERY(listOf("BUFFER_BATTERY", "BATTERY"), listOf(setOf("battery", "baterai"))),
        POLE(listOf("POWER_POLE", "POWER_PYLON", "PYLON", "POLE"), listOf(setOf("pole", "pylon", "tiang")))
    }

    private enum class Face(val dx: Int, val dz: Int) { E(1, 0), W(-1, 0), S(0, 1), N(0, -1) }

    private data class Spec(
        val x: Int,
        val z: Int,
        val part: Part,
        val face: Face = Face.E,
        val source: MaterialId? = null,
        val key: String? = null,
        val feeds: List<String> = emptyList()
    )

    fun applyTemplate(
        grid: FactoryGrid,
        templateId: FactoryTemplateId,
        origin: GridCoord = GridCoord(4, 6),
        clearFirst: Boolean = false
    ): Int {
        val specs = specsFor(templateId)

        val types = HashMap<Part, MachineType>()
        for (part in specs.map { it.part }.distinct()) {
            val type = resolve(part)
            if (type == null) {
                Gdx.app.error(TAG, "MachineType untuk ${part.name} tidak ditemukan")
                return 0
            }
            types[part] = type
        }

        val anchor = findAnchor(grid, specs, origin, clearFirst)
        if (anchor == null) {
            Gdx.app.error(TAG, "Tidak ada area yang cukup untuk ${templateId.title}")
            return 0
        }
        if (clearFirst) {
            clearGrid(grid)
            clearTileState()
        }

        var placed = 0
        val produced = HashMap<String, MaterialId>()
        for (spec in specs) {
            val coord = GridCoord(anchor.x + spec.x, anchor.z + spec.z)
            val type = types.getValue(spec.part)
            val facing = Direction.values().first { it.dx == spec.face.dx && it.dz == spec.face.dz }
            if (!grid.placeBuilding(coord, type, facing)) {
                Gdx.app.error(TAG, "Gagal menempatkan ${type.name} di $coord")
                continue
            }
            placed++
            val cell = grid.getCell(coord) ?: continue
            cell.logistics?.let { node ->
                spec.source?.let { node.selectedSourceMaterial = it }
                if (spec.part == Part.SPLITTER) node.multiOutputMode = true
            }
            val key = spec.key ?: continue
            if (spec.source != null) {
                produced[key] = spec.source
                continue
            }
            val available = spec.feeds.mapNotNull { produced[it] }.toSet()
            val recipes = RecipeRegistry.getRecipesFor(type)
            val best = recipes
                .filter { r -> r.inputs.keys.all { it in available } }
                .maxByOrNull { it.inputs.size }
            if (best != null) {
                cell.machine?.activeRecipe = best
                produced[key] = best.output
            } else if (recipes.isEmpty()) {
                available.firstOrNull()?.let { produced[key] = it }
            } else {
                Gdx.app.error(TAG, "Tidak ada resep ${type.name} yang cocok dengan $available")
            }
        }
        grid.syncPowerFlags()
        return placed
    }

    private fun resolve(part: Part): MachineType? {
        for (name in part.names) {
            MachineType.values().firstOrNull { it.name == name }?.let { return it }
        }
        return MachineType.values().firstOrNull { type ->
            val tokens = "${type.name} ${type.displayName}".lowercase().split(Regex("[^a-z]+")).toSet()
            part.words.all { group -> group.any { it in tokens } }
        }
    }

    private fun findAnchor(grid: FactoryGrid, specs: List<Spec>, origin: GridCoord, clearFirst: Boolean): GridCoord? {
        val maxX = grid.width - 1 - specs.maxOf { it.x }
        val maxZ = grid.height - 1 - specs.maxOf { it.z }
        if (maxX < 0 || maxZ < 0) return null
        val preferred = GridCoord(origin.x.coerceIn(0, maxX), origin.z.coerceIn(0, maxZ))
        if (clearFirst) return preferred

        return (0..maxX)
            .flatMap { x -> (0..maxZ).map { z -> GridCoord(x, z) } }
            .sortedBy { it.manhattanDistance(preferred) }
            .firstOrNull { anchor ->
                specs.all { grid.canPlace(GridCoord(anchor.x + it.x, anchor.z + it.z)) }
            }
    }

    private fun specsFor(id: FactoryTemplateId): List<Spec> = when (id) {
        FactoryTemplateId.UTILITY_PACK -> listOf(
            Spec(0, 0, Part.GENERATOR),
            Spec(1, 0, Part.SUBSTATION),
            Spec(2, 0, Part.BATTERY),
            Spec(3, 0, Part.POLE),
            Spec(6, 0, Part.POLE),
            Spec(9, 0, Part.POLE)
        )

        FactoryTemplateId.METAL_LINE -> power(0, 0) + listOf(
            Spec(9, 0, Part.POLE),
            Spec(0, 2, Part.STORAGE_IN, source = MaterialId.RAW_ORE, key = "ore"),
            Spec(1, 2, Part.CONVEYOR),
            Spec(2, 2, Part.CRUSHER, key = "crush", feeds = listOf("ore")),
            Spec(3, 2, Part.CONVEYOR),
            Spec(4, 2, Part.CONVEYOR),
            Spec(5, 4, Part.STORAGE_IN, Face.N, MaterialId.RAW_COAL, "coal"),
            Spec(5, 3, Part.CONVEYOR, Face.N),
            Spec(5, 2, Part.SMELTER, key = "smelt", feeds = listOf("crush", "coal")),
            Spec(6, 2, Part.CONVEYOR),
            Spec(7, 2, Part.MOLDER, key = "mold", feeds = listOf("smelt")),
            Spec(8, 2, Part.CONVEYOR),
            Spec(9, 2, Part.STORAGE_OUT)
        )

        FactoryTemplateId.POLYMER_LINE -> power(0, 0) + listOf(
            Spec(0, 2, Part.STORAGE_IN, source = MaterialId.RAW_POLYMER, key = "polymer"),
            Spec(1, 2, Part.CONVEYOR),
            Spec(2, 4, Part.STORAGE_IN, Face.N, MaterialId.RAW_SILICON, "silicon"),
            Spec(2, 3, Part.CONVEYOR, Face.N),
            Spec(2, 2, Part.MIXER, key = "mix", feeds = listOf("polymer", "silicon")),
            Spec(3, 2, Part.CONVEYOR),
            Spec(4, 2, Part.ASSEMBLER, key = "assemble", feeds = listOf("mix")),
            Spec(5, 2, Part.CONVEYOR),
            Spec(6, 2, Part.STORAGE_OUT)
        )

        FactoryTemplateId.WASTE_PLANT -> power(0, 0) + listOf(
            Spec(1, 2, Part.POLE),
            Spec(4, 2, Part.POLE),
            Spec(1, 4, Part.POLE),
            Spec(0, 3, Part.CONVEYOR),
            Spec(1, 3, Part.CONVEYOR),
            Spec(2, 3, Part.CONVEYOR),
            Spec(3, 3, Part.SPLITTER),
            Spec(4, 3, Part.CONVEYOR),
            Spec(5, 3, Part.INCINERATOR),
            Spec(3, 4, Part.CONVEYOR, Face.S),
            Spec(3, 5, Part.QC),
            Spec(4, 5, Part.CONVEYOR),
            Spec(5, 5, Part.STORAGE_OUT)
        )

        FactoryTemplateId.FULL_END_TO_END -> listOf(
            Spec(0, 4, Part.GENERATOR),
            Spec(1, 4, Part.GENERATOR),
            Spec(1, 3, Part.GENERATOR),
            Spec(2, 4, Part.SUBSTATION),
            Spec(2, 3, Part.BATTERY),
            Spec(3, 4, Part.POLE),
            Spec(5, 4, Part.POLE),
            Spec(2, 1, Part.POLE),
            Spec(6, 1, Part.POLE),
            Spec(2, 7, Part.POLE),
            Spec(6, 7, Part.POLE),
            Spec(9, 3, Part.POLE),
            Spec(12, 3, Part.POLE),
            Spec(0, 2, Part.STORAGE_IN, source = MaterialId.RAW_ORE, key = "ore"),
            Spec(1, 2, Part.CONVEYOR),
            Spec(2, 2, Part.CRUSHER, key = "crush", feeds = listOf("ore")),
            Spec(3, 2, Part.CONVEYOR),
            Spec(4, 0, Part.STORAGE_IN, Face.S, MaterialId.RAW_COAL, "coal"),
            Spec(4, 1, Part.CONVEYOR, Face.S),
            Spec(4, 2, Part.SMELTER, key = "smelt", feeds = listOf("crush", "coal")),
            Spec(5, 2, Part.CONVEYOR),
            Spec(6, 2, Part.CONVEYOR),
            Spec(7, 2, Part.CONVEYOR, Face.S),
            Spec(7, 3, Part.CONVEYOR, Face.S),
            Spec(0, 6, Part.STORAGE_IN, source = MaterialId.RAW_POLYMER, key = "polymer"),
            Spec(1, 6, Part.CONVEYOR),
            Spec(2, 6, Part.CONVEYOR),
            Spec(3, 6, Part.CONVEYOR),
            Spec(4, 8, Part.STORAGE_IN, Face.N, MaterialId.RAW_SILICON, "silicon"),
            Spec(4, 7, Part.CONVEYOR, Face.N),
            Spec(4, 6, Part.MIXER, key = "mix", feeds = listOf("polymer", "silicon")),
            Spec(5, 6, Part.CONVEYOR),
            Spec(6, 6, Part.CONVEYOR),
            Spec(7, 6, Part.CONVEYOR, Face.N),
            Spec(7, 5, Part.CONVEYOR, Face.N),
            Spec(7, 4, Part.ASSEMBLER, key = "assemble", feeds = listOf("smelt", "mix")),
            Spec(8, 4, Part.CONVEYOR),
            Spec(9, 4, Part.PACKAGER, key = "pack", feeds = listOf("assemble")),
            Spec(10, 4, Part.CONVEYOR),
            Spec(11, 4, Part.QC, key = "qc", feeds = listOf("pack")),
            Spec(12, 4, Part.CONVEYOR),
            Spec(13, 4, Part.STORAGE_OUT)
        )
    }

    private fun power(x: Int, z: Int): List<Spec> = listOf(
        Spec(x, z, Part.GENERATOR),
        Spec(x + 1, z, Part.GENERATOR),
        Spec(x + 2, z, Part.SUBSTATION),
        Spec(x + 3, z, Part.POLE),
        Spec(x + 6, z, Part.POLE)
    )

    private fun slotFile(slotName: String): FileHandle {
        val safeName = slotName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "autosave" }
        return Gdx.files.local("saves/$safeName.json")
    }

    private fun writeCoord(w: JsonWriter, coord: GridCoord) {
        w.set("x", coord.x)
        w.set("z", coord.z)
    }

    private fun readCoord(v: JsonValue): GridCoord = GridCoord(v.getInt("x"), v.getInt("z"))

    private inline fun <reified T : Enum<T>> enumByName(name: String?): T? =
        enumValues<T>().firstOrNull { it.name == name }

    private fun Float.safe(): Float = if (isNaN() || isInfinite()) 0f else this
}
