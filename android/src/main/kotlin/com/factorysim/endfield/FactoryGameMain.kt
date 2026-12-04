package com.factorysim.endfield

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.utils.viewport.ExtendViewport
import com.factorysim.endfield.audio.*
import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.*
import com.factorysim.endfield.logistics.*
import com.factorysim.endfield.machines.*
import com.factorysim.endfield.render.*
import com.factorysim.endfield.ui.*
import kotlin.math.min

class FactoryGameMain : ApplicationAdapter() {

    private lateinit var grid: FactoryGrid
    private lateinit var powerGridManager: PowerGridManager
    private lateinit var logisticsManager: LogisticsManager
    private lateinit var productionProcessor: ProductionProcessor
    private lateinit var simulationEngine: SimulationEngine
    private lateinit var cameraController: IsometricCameraController
    private lateinit var worldRenderer: FactoryWorldRenderer
    private lateinit var skin: Skin
    private lateinit var stage: Stage
    private lateinit var buildToolbar: BuildToolbarUI
    private lateinit var actionOverlay: FloatingActionOverlay
    private lateinit var inspectorPanel: MachineInspectorPanel
    private lateinit var modMenu: FloatingModMenu

    // V3 modules
    private lateinit var workforceSystem: WorkforceMaintenanceSystem
    private lateinit var qualitySystem: QualityWastePowerSystem
    private lateinit var v3Models: V3RealisticModels
    private lateinit var environmentRenderer: V3EnvironmentAndHeatmapRenderer
    private lateinit var audioEngine: FactoryAudioEngine
    private lateinit var analyticsPanel: AnalyticsVsmPanel
    private lateinit var v3Overlay: V3ControlOverlay
    private lateinit var andonBatch: ModelBatch
    private lateinit var andonEnvironment: Environment

    private val rawMaterials = listOf(MaterialId.RAW_ORE, MaterialId.RAW_SILICON, MaterialId.RAW_POLYMER)

    /** Empty tile that currently shows a build preview. */
    private var pendingCoord: GridCoord? = null

    /** Occupied tile that currently shows the edit pill. */
    private var editCoord: GridCoord? = null

    /** False after a failed load, so that pause() does not overwrite the unreadable save. */
    private var autosaveAllowed = true

    private var renderTimeSec = 0f
    private var stateTimerSec = 0f

    /** Belt item ids that already went through the Six Sigma roll. */
    private val inspectedItemIds = HashSet<Long>()

    // One-minute history window (simulation time).
    private var nextSampleAtSec = SAMPLE_PERIOD_SEC
    private var minuteMark = 0
    private var windowWaste = 0f
    private var windowPowerKwSec = 0f
    private var windowSec = 0f
    private var windowStartGood = 0
    private var windowStartDefect = 0

    private class MachineSnapshot(
        val machine: MachineEntity,
        val progress: Float,
        val crafting: Boolean,
        val inputTotal: Int,
        val multiplier: Float,
        val halted: Boolean,
        val recipe: Recipe?,
        val stashedInput: Map<MaterialId, Int>?
    )

    override fun create() {
        V3RuntimeState.resetAll()

        grid = FactoryGrid()
        loadOrSeedFactory()

        powerGridManager = PowerGridManager(grid)
        logisticsManager = LogisticsManager(grid)
        productionProcessor = ProductionProcessor(grid)
        simulationEngine = SimulationEngine(grid, powerGridManager, logisticsManager, productionProcessor)

        workforceSystem = WorkforceMaintenanceSystem(grid)
        qualitySystem = QualityWastePowerSystem(grid)

        cameraController = IsometricCameraController()
        cameraController.attachGrid(grid)
        cameraController.onTileTapped = { coord -> handleWorldTap(coord) }
        cameraController.onDragPathUpdated = { path -> handleDragUpdated(path) }
        cameraController.onDragPathCommitted = { path -> handleDragCommitted(path) }

        worldRenderer = FactoryWorldRenderer(cameraController)
        v3Models = V3RealisticModels(worldRenderer.modelFactory)
        environmentRenderer = V3EnvironmentAndHeatmapRenderer(cameraController)
        audioEngine = FactoryAudioEngine()

        andonBatch = ModelBatch()
        andonEnvironment = Environment().apply {
            set(ColorAttribute(ColorAttribute.AmbientLight, 0.65f, 0.65f, 0.68f, 1f))
            add(DirectionalLight().set(0.8f, 0.8f, 0.75f, -0.5f, -1f, -0.35f))
        }

        stage = Stage(ExtendViewport(1280f, 720f))
        skin = HudSkinFactory.create()

        buildToolbar = BuildToolbarUI(
            uiSkin = skin,
            modelFactory = worldRenderer.modelFactory,
            statusProvider = {
                FactoryStatus(
                    generatedKw = simulationEngine.totalPowerGeneratedKw,
                    consumedKw = simulationEngine.totalPowerConsumedKw,
                    batteryPercent = simulationEngine.batteryChargePercent,
                    globalOeePercent = simulationEngine.globalOee,
                    itemsPerMinute = simulationEngine.totalThroughputPerMin
                )
            }
        )
        buildToolbar.onBuildSelectionChanged = { type ->
            cameraController.isConveyorDragMode =
                type == MachineType.CONVEYOR || type == MachineType.FAST_CONVEYOR
            clearTileFocus()
            worldRenderer.dragGhostPath = emptyList()
        }

        actionOverlay = FloatingActionOverlay(skin, stage, cameraController)
        actionOverlay.onRotate = { onPillRotate() }
        actionOverlay.onBuild = { onPillBuild() }
        actionOverlay.onCancel = { clearTileFocus() }
        actionOverlay.onInfo = { onPillInfo() }
        actionOverlay.onDelete = { onPillDelete() }

        inspectorPanel = MachineInspectorPanel(skin) {
            clearTileFocus()
        }

        analyticsPanel = AnalyticsVsmPanel(skin)
        v3Overlay = V3ControlOverlay(skin, stage)
        wireV3Overlay()

        buildToolbar.attachTo(stage)
        stage.addActor(actionOverlay)
        stage.addActor(v3Overlay)
        stage.addActor(inspectorPanel)
        stage.addActor(analyticsPanel)

        modMenu = FloatingModMenu(stage, skin)

        Gdx.input.inputProcessor = InputMultiplexer(stage, cameraController)
    }

    // ------------------------------------------------------------------ V3 wiring

    private fun loadOrSeedFactory() {
        if (LayoutSaveAndTemplates.hasSavedLayout()) {
            if (LayoutSaveAndTemplates.loadLayout(grid)) return
            autosaveAllowed = false
            grid.clearAll()
        }
        grid.seedStarterFactory()
    }

    private fun wireV3Overlay() {
        v3Overlay.onModeChanged = { mode ->
            V3RuntimeState.gameMode = mode
            if (mode == GameMode.EASY) qualitySystem.resetGridTrip()
            v3Overlay.showToast("Mode: ${mode.label}")
        }
        v3Overlay.onSaveRequested = {
            val saved = LayoutSaveAndTemplates.saveLayout(grid)
            if (saved) autosaveAllowed = true
            v3Overlay.showToast(if (saved) "Layout tersimpan" else "Gagal menyimpan layout")
        }
        v3Overlay.onResetConfirmed = {
            clearTileFocus()
            LayoutSaveAndTemplates.resetToEmptyGround(grid)
            resetRuntimeKeepingSettings()
            v3Overlay.showToast("Lahan dikosongkan")
        }
        v3Overlay.onTemplateSelected = { templateId, clearFirst ->
            clearTileFocus()
            if (clearFirst) resetRuntimeKeepingSettings()
            val placed = LayoutSaveAndTemplates.applyTemplate(grid, templateId, clearFirst = clearFirst)
            if (placed > 0) {
                triggerSurge()
                v3Overlay.showToast("${templateId.title}: $placed bangunan dipasang")
            } else {
                v3Overlay.showToast("${templateId.title}: tidak ada kotak yang bisa dipakai")
            }
        }
        v3Overlay.onToggleHeatmap = { enabled -> V3RuntimeState.heatmapEnabled = enabled }
        v3Overlay.onOpenAnalytics = {
            clearTileFocus()
            analyticsPanel.show()
            analyticsPanel.toFront()
        }
        v3Overlay.onToggleWorkerType = { coord ->
            if (grid.getCell(coord)?.machine != null) {
                val next =
                    if (workforceSystem.getWorker(coord).type == WorkerType.HUMAN) WorkerType.ROBOT
                    else WorkerType.HUMAN
                workforceSystem.assignWorker(coord, next)
                v3Overlay.showToast("Pekerja: ${next.label}")
            }
        }
        v3Overlay.onRepairMachine = { coord ->
            val power = V3RuntimeState.powerV3
            if (power.isTripped && power.tripCooldownSec <= 0f) qualitySystem.resetGridTrip()
            workforceSystem.triggerManualRepair(coord)
            v3Overlay.showToast("Perbaikan manual dimulai")
        }
    }

    private fun resetRuntimeKeepingSettings() {
        val mode = V3RuntimeState.gameMode
        val heatmap = V3RuntimeState.heatmapEnabled
        val sfx = V3RuntimeState.audioSfxEnabled
        val bgm = V3RuntimeState.audioBgmEnabled
        val volume = V3RuntimeState.masterVolume
        V3RuntimeState.resetAll()
        V3RuntimeState.gameMode = mode
        V3RuntimeState.heatmapEnabled = heatmap
        V3RuntimeState.audioSfxEnabled = sfx
        V3RuntimeState.audioBgmEnabled = bgm
        V3RuntimeState.masterVolume = volume

        inspectedItemIds.clear()
        minuteMark = 0
        nextSampleAtSec = simulationEngine.elapsedSimSeconds + SAMPLE_PERIOD_SEC
        resetSampleWindow()
    }

    private fun forgetTile(coord: GridCoord) {
        V3RuntimeState.workers.remove(coord)
        V3RuntimeState.wasteByCoord.remove(coord)
        V3RuntimeState.andonByCoord.remove(coord)
    }

    private fun triggerSurge() {
        if (V3RuntimeState.gameMode != GameMode.EASY) qualitySystem.triggerInrushSurge()
    }

    // ------------------------------------------------------------------ V3 simulation hooks

    /** Feeds the engine at most one fixed step per call, so V3 effects can wrap every step. */
    private fun runSimulation(delta: Float, speed: Float) {
        if (speed <= 0f) {
            simulationEngine.update(delta)
            return
        }
        val maxSlice = SimulationEngine.FIXED_STEP / speed
        var remaining = delta
        var guard = 0
        while (remaining > 1.0e-6f && guard < MAX_SLICES) {
            val slice = min(remaining, maxSlice)
            routeDefectsAtQc()
            val snapshots = grid.getAllMachines().map { prepareMachine(it) }
            simulationEngine.update(slice)
            snapshots.forEach { finishMachine(it) }
            rollNewBeltItems()
            remaining -= slice
            guard++
        }
    }

    private fun isHalted(machine: MachineEntity): Boolean {
        if (!isProcessor(machine.type)) return false
        if (V3RuntimeState.effectiveCycleMultiplier(machine.coord).isInfinite()) return true
        return isGridDown() && machine.type.powerKw > 0f
    }

    private fun isGridDown(): Boolean {
        val power = V3RuntimeState.powerV3
        return !CheatFlags.infinitePower && power.isTripped && power.tripCooldownSec > 0f
    }

    private fun isProcessor(type: MachineType): Boolean =
        type == MachineType.QC_STATION || type == MachineType.INCINERATOR ||
            RecipeRegistry.getRecipesFor(type).isNotEmpty()

    private fun prepareMachine(machine: MachineEntity): MachineSnapshot {
        val halted = isHalted(machine)
        val multiplier =
            if (isProcessor(machine.type)) V3RuntimeState.effectiveCycleMultiplier(machine.coord) else 1f
        val usesBufferOnly =
            machine.type == MachineType.QC_STATION || machine.type == MachineType.INCINERATOR
        val snapshot = MachineSnapshot(
            machine = machine,
            progress = machine.craftProgressSec,
            crafting = machine.isCrafting,
            inputTotal = machine.inputTotal(),
            multiplier = multiplier,
            halted = halted,
            recipe = machine.activeRecipe,
            stashedInput = if (halted && usesBufferOnly) HashMap(machine.inputBuffer) else null
        )
        if (halted) {
            if (usesBufferOnly) {
                machine.inputBuffer.clear()
                machine.isCrafting = false
            } else {
                machine.activeRecipe = null
            }
        }
        return snapshot
    }

    private fun finishMachine(s: MachineSnapshot) {
        val machine = s.machine
        if (s.halted) {
            val stash = s.stashedInput
            if (stash != null) {
                for ((material, qty) in stash) {
                    machine.inputBuffer[material] = (machine.inputBuffer[material] ?: 0) + qty
                }
                machine.isCrafting = s.crafting
                machine.craftProgressSec = s.progress
            } else {
                machine.activeRecipe = s.recipe
            }
            val m = machine.metrics
            m.status = BottleneckStatus.BOTTLENECK_RED
            m.diagnosis =
                if (isGridDown()) "Jaringan listrik trip: tunggu pendinginan."
                else "Mesin rusak: lakukan perbaikan manual."
            return
        }

        // Worker slowdown: shrink the progress gained during this step.
        if (s.multiplier > 1f && machine.isCrafting) {
            if (!s.crafting) {
                machine.craftProgressSec /= s.multiplier
            } else if (machine.craftProgressSec >= s.progress) {
                machine.craftProgressSec = s.progress + (machine.craftProgressSec - s.progress) / s.multiplier
            }
        }

        val completed =
            (s.crafting && (!machine.isCrafting || machine.craftProgressSec < s.progress)) ||
                (!s.crafting && !machine.isCrafting && machine.inputTotal() < s.inputTotal)
        if (completed && RecipeRegistry.getRecipesFor(machine.type).isNotEmpty()) {
            qualitySystem.registerMachineWaste(machine.coord, SOLID_WASTE_PER_CYCLE, LIQUID_WASTE_PER_CYCLE)
            windowWaste += SOLID_WASTE_PER_CYCLE + LIQUID_WASTE_PER_CYCLE
        }
    }

    private fun rollNewBeltItems() {
        val qcOutputs = grid.getAllMachines()
            .filter { it.type == MachineType.QC_STATION }
            .map { it.coord.step(it.facing) }
            .toHashSet()
        for (node in grid.getAllLogistics()) {
            for (item in node.itemsOnBelt) {
                if (item.material.tier <= 1 || !inspectedItemIds.add(item.id)) continue
                // Items leaving a QC station have already passed inspection.
                if (node.coord in qcOutputs) continue
                rollItem(node.coord, item.id.toInt())
            }
        }
    }

    private fun rollItem(coord: GridCoord, itemId: Int) {
        val countedBefore = V3RuntimeState.totalGoodItems + V3RuntimeState.totalDefectItems
        val defective = qualitySystem.rollSixSigmaDefect(coord, itemId)
        if (defective) V3RuntimeState.defectItemIds.add(itemId)
        // Count here only if the quality system did not already count this roll.
        if (V3RuntimeState.totalGoodItems + V3RuntimeState.totalDefectItems == countedBefore) {
            if (defective) V3RuntimeState.totalDefectItems++ else V3RuntimeState.totalGoodItems++
        }
    }

    /** A working QC station pulls defective items off its feeder belt and sends them to reject. */
    private fun routeDefectsAtQc() {
        for (node in grid.getAllLogistics()) {
            val qc = node.targetMachine ?: continue
            if (qc.type != MachineType.QC_STATION || isHalted(qc)) continue
            if (!CheatFlags.infinitePower && !qc.hasPowerConnection) continue
            val head = node.itemsOnBelt.firstOrNull() ?: continue
            if (head.progress < QC_INTERCEPT_PROGRESS) continue
            if (!V3RuntimeState.defectItemIds.remove(head.id.toInt())) continue

            node.itemsOnBelt.removeAt(0)
            node.itemsTransferredCount++
            // An adjacent incinerator takes the reject; without one (or when full) it is scrapped.
            Direction.values()
                .mapNotNull { grid.getCell(qc.coord.step(it))?.machine }
                .firstOrNull { it.type == MachineType.INCINERATOR }
                ?.tryAcceptInput(head.material)
        }
    }

    private fun refreshRuntimeState(delta: Float) {
        stateTimerSec += delta
        if (stateTimerSec < STATE_REFRESH_SEC) return
        stateTimerSec = 0f

        var bottlenecks = 0
        for (machine in grid.getAllMachines()) {
            V3RuntimeState.andonByCoord[machine.coord] = workforceSystem.resolveAndonState(machine.coord)
            if (machine.metrics.status == BottleneckStatus.BOTTLENECK_RED) bottlenecks++
        }
        V3RuntimeState.andonByCoord.keys.retainAll { grid.getCell(it)?.machine != null }
        V3RuntimeState.activeBottleneckCount = bottlenecks

        val liveIds = HashSet<Long>()
        for (node in grid.getAllLogistics()) {
            for (item in node.itemsOnBelt) liveIds.add(item.id)
        }
        inspectedItemIds.retainAll(liveIds)
        val liveShortIds = liveIds.mapTo(HashSet<Int>()) { it.toInt() }
        V3RuntimeState.defectItemIds.retainAll(liveShortIds)
    }

    private fun recordHistory(simDelta: Float) {
        windowSec += simDelta
        windowPowerKwSec += simulationEngine.totalPowerConsumedKw * simDelta
        if (simulationEngine.elapsedSimSeconds < nextSampleAtSec || windowSec <= 0f) return

        val good = (V3RuntimeState.totalGoodItems - windowStartGood).coerceAtLeast(0)
        val reject = (V3RuntimeState.totalDefectItems - windowStartDefect).coerceAtLeast(0)
        val total = good + reject
        val perMinute = SAMPLE_PERIOD_SEC / windowSec
        minuteMark++
        val sample = HistoricalSample(
            minuteMark = minuteMark,
            outputPerMin = simulationEngine.totalThroughputPerMin,
            powerKw = windowPowerKwSec / windowSec,
            wastePerMin = windowWaste * perMinute,
            defectRatePercent = if (total > 0) reject * 100f / total else 0f,
            goodFlow = good * perMinute,
            rejectFlow = reject * perMinute
        )
        analyticsPanel.recordMinuteSample(sample)
        if (V3RuntimeState.history.lastOrNull() != sample) V3RuntimeState.history.add(sample)
        while (V3RuntimeState.history.size > MAX_HISTORY) V3RuntimeState.history.removeAt(0)

        nextSampleAtSec = simulationEngine.elapsedSimSeconds + SAMPLE_PERIOD_SEC
        resetSampleWindow()
    }

    private fun resetSampleWindow() {
        windowWaste = 0f
        windowPowerKwSec = 0f
        windowSec = 0f
        windowStartGood = V3RuntimeState.totalGoodItems
        windowStartDefect = V3RuntimeState.totalDefectItems
    }

    // ------------------------------------------------------------------ world interaction

    private fun handleWorldTap(coord: GridCoord) {
        buildToolbar.dismissGuide()
        val cell = grid.getCell(coord) ?: return
        val occupied = cell.machine != null || cell.logistics != null
        val buildType = buildToolbar.selectedBuildType
        when {
            occupied -> showEditMode(coord)
            buildType != null -> showPreviewMode(coord, buildType)
            else -> clearTileFocus()
        }
    }

    private fun showPreviewMode(coord: GridCoord, type: MachineType) {
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        editCoord = null
        pendingCoord = coord
        worldRenderer.dragGhostPath = emptyList()
        worldRenderer.powerCoverageTiles = emptyList()
        worldRenderer.selectedTile = coord
        worldRenderer.ghost = GhostPreview(type, coord, buildToolbar.currentBuildDirection, grid.canPlace(coord))
        actionOverlay.showPreview(coord, anchorHeightFor(type))
        v3Overlay.updateSelectedTile(coord, false)
    }

    private fun showEditMode(coord: GridCoord) {
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        pendingCoord = null
        editCoord = coord
        worldRenderer.ghost = null
        worldRenderer.dragGhostPath = emptyList()
        worldRenderer.selectedTile = coord
        updatePowerOverlay(coord)
        actionOverlay.showEdit(coord, anchorHeightAt(coord))
        v3Overlay.updateSelectedTile(coord, true)
    }

    private fun clearTileFocus() {
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        pendingCoord = null
        editCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        worldRenderer.powerCoverageTiles = emptyList()
        actionOverlay.hide()
        v3Overlay.updateSelectedTile(null, false)
    }

    private fun onPillRotate() {
        val pending = pendingCoord
        val edit = editCoord
        if (pending != null) {
            val type = buildToolbar.selectedBuildType ?: return
            val next = buildToolbar.currentBuildDirection.nextClockwise()
            buildToolbar.currentBuildDirection = next
            worldRenderer.ghost = GhostPreview(type, pending, next, grid.canPlace(pending))
        } else if (edit != null) {
            grid.rotateBuilding(edit)
        }
    }

    private fun onPillBuild() {
        val coord = pendingCoord ?: return
        val type = buildToolbar.selectedBuildType ?: return
        if (grid.placeBuilding(coord, type, buildToolbar.currentBuildDirection)) {
            forgetTile(coord)
            if (type.powerKw > 0f) triggerSurge()
        }
        pendingCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        actionOverlay.hide()
        v3Overlay.updateSelectedTile(null, false)
        updatePowerOverlay(coord)
    }

    private fun onPillInfo() {
        val coord = editCoord ?: return
        actionOverlay.hide()
        openInspectorFor(coord)
    }

    private fun onPillDelete() {
        val coord = editCoord ?: return
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        if (grid.removeBuilding(coord)) forgetTile(coord)
        clearTileFocus()
    }

    // ------------------------------------------------------------------ conveyor finger drag

    private fun beltTypeOrNull(): MachineType? {
        val type = buildToolbar.selectedBuildType
        return if (type == MachineType.CONVEYOR || type == MachineType.FAST_CONVEYOR) type else null
    }

    private fun handleDragUpdated(path: List<GridCoord>) {
        val type = beltTypeOrNull()
        if (type == null || path.isEmpty()) {
            worldRenderer.dragGhostPath = emptyList()
            if (pendingCoord == null) worldRenderer.ghost = null
            return
        }
        val directed = directedPath(path)
        worldRenderer.dragGhostPath = directed
        if (path.size >= 2) {
            if (pendingCoord != null || editCoord != null) clearTileFocus()
            // The renderer picks the express belt model for the drag preview from the ghost type.
            worldRenderer.ghost =
                if (type == MachineType.FAST_CONVEYOR) GhostPreview(type, directed[0].first, directed[0].second, true)
                else null
        } else if (pendingCoord == null) {
            worldRenderer.ghost = null
        }
    }

    private fun handleDragCommitted(path: List<GridCoord>) {
        worldRenderer.dragGhostPath = emptyList()
        val type = beltTypeOrNull()
        if (type == null || path.isEmpty()) {
            if (pendingCoord == null) worldRenderer.ghost = null
            return
        }
        if (path.size == 1) {
            handleWorldTap(path[0])
            return
        }
        clearTileFocus()
        grid.placeConveyorPath(path, type)
    }

    private fun directedPath(path: List<GridCoord>): List<Pair<GridCoord, Direction>> {
        val result = ArrayList<Pair<GridCoord, Direction>>(path.size)
        var travel = buildToolbar.currentBuildDirection
        for (i in path.indices) {
            if (i + 1 < path.size) travel = directionBetween(path[i], path[i + 1], travel)
            result.add(Pair(path[i], travel))
        }
        return result
    }

    private fun directionBetween(from: GridCoord, to: GridCoord, fallback: Direction): Direction {
        val dx = to.x - from.x
        val dz = to.z - from.z
        return when {
            dx > 0 -> Direction.EAST
            dx < 0 -> Direction.WEST
            dz > 0 -> Direction.SOUTH
            dz < 0 -> Direction.NORTH
            else -> fallback
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun anchorHeightFor(type: MachineType): Float =
        worldRenderer.modelFactory.getMachineHeight(type) + 0.2f

    private fun anchorHeightAt(coord: GridCoord): Float {
        val cell = grid.getCell(coord)
        val type = cell?.machine?.type ?: cell?.logistics?.type ?: return 1f
        return anchorHeightFor(type)
    }

    private fun updatePowerOverlay(coord: GridCoord) {
        val cell = grid.getCell(coord)
        val isPowerSource = cell?.machine?.type == MachineType.POWER_GENERATOR ||
            cell?.logistics?.type == MachineType.POWER_POLE
        if (isPowerSource) {
            val tiles = ArrayList<GridCoord>()
            for (x in (coord.x - 5)..(coord.x + 5)) {
                for (z in (coord.z - 5)..(coord.z + 5)) {
                    val c = GridCoord(x, z)
                    if (grid.isValid(c)) tiles.add(c)
                }
            }
            worldRenderer.powerCoverageTiles = tiles
        } else {
            worldRenderer.powerCoverageTiles = emptyList()
        }
    }

    private fun openInspectorFor(coord: GridCoord) {
        val cell = grid.getCell(coord) ?: return
        val machine = cell.machine
        val node = cell.logistics

        if (machine != null) {
            inspectorPanel.show(
                provider = {
                    if (grid.getCell(coord)?.machine !== machine) {
                        null
                    } else {
                        val m = machine.metrics
                        val recipeName = machine.activeRecipe?.output?.displayName ?: "Utilitas"
                        InspectorSnapshot(
                            machineName = "${machine.type.displayName} ($recipeName)",
                            coord = coord,
                            status = toInspectorStatus(m.status),
                            standardCycleSeconds = m.standardCycleTime,
                            actualCycleSeconds = m.actualCycleTime,
                            motionTransferSeconds = null,
                            utilizationPercent = m.utilizationRate,
                            oeePercent = m.oeeScore,
                            switchAction = if (RecipeRegistry.getRecipesFor(machine.type).size > 1) {
                                InspectorSwitch.RECIPE
                            } else {
                                InspectorSwitch.NONE
                            },
                            diagnosis = m.diagnosis
                        )
                    }
                },
                onSwitch = { machine.cycleNextRecipe() }
            )
        } else if (node != null) {
            inspectorPanel.show(
                provider = {
                    if (grid.getCell(coord)?.logistics !== node) {
                        null
                    } else {
                        val m = node.metrics
                        val label = if (node.type == MachineType.STORAGE_IN) {
                            "${node.type.displayName} [${node.selectedSourceMaterial.displayName}]"
                        } else {
                            "${node.type.displayName} (Barang: ${node.itemsTransferredCount})"
                        }
                        InspectorSnapshot(
                            machineName = label,
                            coord = coord,
                            status = toInspectorStatus(m.status),
                            standardCycleSeconds = m.standardCycleTime,
                            actualCycleSeconds = m.actualCycleTime,
                            motionTransferSeconds = m.transferTimeSec,
                            utilizationPercent = m.utilizationRate,
                            oeePercent = m.oeeScore,
                            switchAction = if (node.type == MachineType.STORAGE_IN) {
                                InspectorSwitch.RAW_MATERIAL
                            } else {
                                InspectorSwitch.NONE
                            },
                            diagnosis = m.diagnosis
                        )
                    }
                },
                onSwitch = {
                    if (node.type == MachineType.STORAGE_IN) {
                        val nextIdx = (rawMaterials.indexOf(node.selectedSourceMaterial) + 1) % rawMaterials.size
                        node.selectedSourceMaterial = rawMaterials[nextIdx]
                    }
                }
            )
        } else {
            inspectorPanel.hide()
        }
    }

    private fun toInspectorStatus(status: BottleneckStatus): InspectorStatus = when (status) {
        BottleneckStatus.BALANCED_GREEN -> InspectorStatus.BALANCED_GREEN
        BottleneckStatus.STARVED_YELLOW -> InspectorStatus.STARVED_YELLOW
        BottleneckStatus.BOTTLENECK_RED -> InspectorStatus.BOTTLENECK_RED
        BottleneckStatus.NO_POWER_GRAY -> InspectorStatus.NO_POWER_GRAY
    }

    // ------------------------------------------------------------------ lifecycle

    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        stage.viewport.update(width, height, true)
        cameraController.resize(width, height)
        worldRenderer.resize(width, height)
        modMenu.resize(width, height)
    }

    override fun render() {
        val delta = Gdx.graphics.deltaTime.coerceAtMost(0.1f)
        val speed = CheatFlags.simSpeedMultiplier.coerceAtLeast(0f)
        val simDelta = delta * speed
        renderTimeSec += delta

        // 1. V3 systems
        workforceSystem.update(simDelta)
        qualitySystem.update(
            simDelta,
            simulationEngine.totalPowerGeneratedKw,
            simulationEngine.totalPowerConsumedKw
        )

        // 2. Simulation with worker, waste and Six Sigma effects
        runSimulation(delta, speed)
        refreshRuntimeState(delta)

        // 3. One-minute history
        recordHistory(simDelta)

        // 4. 3D world. The world renderer clears the screen using the active theme colour.
        worldRenderer.render(delta, grid.getAllMachines(), grid.getAllLogistics())

        andonBatch.begin(cameraController.camera)
        v3Models.renderAndonTowers(andonBatch, andonEnvironment, grid, renderTimeSec)
        andonBatch.end()

        environmentRenderer.updateAndRender(delta, cameraController.camera, grid)

        // 5. Audio
        audioEngine.update(delta, cameraController.camera.position, grid)

        // 6. Off-screen 3D preview must be drawn before the stage batch begins.
        buildToolbar.renderPreview(delta)

        stage.act(delta)
        stage.draw()
    }

    override fun pause() {
        if (::grid.isInitialized && autosaveAllowed) LayoutSaveAndTemplates.saveLayout(grid)
    }

    override fun dispose() {
        Gdx.input.inputProcessor = null
        audioEngine.dispose()
        modMenu.dispose()
        environmentRenderer.dispose()
        andonBatch.dispose()
        v3Models.dispose()
        worldRenderer.dispose()
        stage.dispose()
        skin.dispose()
    }

    private companion object {
        const val SAMPLE_PERIOD_SEC = 60f
        const val MAX_HISTORY = 240
        const val MAX_SLICES = 240
        const val STATE_REFRESH_SEC = 0.2f
        const val QC_INTERCEPT_PROGRESS = 0.75f
        const val SOLID_WASTE_PER_CYCLE = 0.5f
        const val LIQUID_WASTE_PER_CYCLE = 0.25f
    }
}
