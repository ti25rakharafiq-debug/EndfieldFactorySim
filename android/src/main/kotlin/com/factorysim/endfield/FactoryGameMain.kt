package com.factorysim.endfield

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FactoryGameMain : ApplicationAdapter() {

    private lateinit var grid: FactoryGrid
    private lateinit var powerGridManager: PowerGridManager
    private lateinit var logisticsManager: LogisticsManager
    private lateinit var productionProcessor: ProductionProcessor
    private lateinit var simulationEngine: SimulationEngine
    private lateinit var cameraController: IsometricCameraController
    private lateinit var skin: Skin
    private lateinit var stage: Stage
    private var worldBuffer: FrameBuffer? = null
    private var worldCompositeBatch: SpriteBatch? = null

    // V4 modules (created after the asset loading screen finishes)
    private lateinit var v4Assets: V4AssetManager
    private lateinit var worldRenderer: V4PbrWorldRenderer
    private lateinit var hud: V4TacticalHud
    private lateinit var actionOverlay: FloatingActionOverlay
    private lateinit var inspectorPanel: MachineInspectorPanel
    private lateinit var modMenu: FloatingModMenu

    // V3 modules
    private lateinit var workforceSystem: WorkforceMaintenanceSystem
    private lateinit var qualitySystem: QualityWastePowerSystem
    private lateinit var environmentRenderer: V3EnvironmentAndHeatmapRenderer
    private lateinit var audioEngine: FactoryAudioEngine
    private lateinit var analyticsPanel: AnalyticsVsmPanel

    // Loading screen resources
    private lateinit var loadingViewport: ExtendViewport
    private lateinit var loadingShapes: ShapeRenderer
    private lateinit var loadingBatch: SpriteBatch
    private lateinit var loadingFont: BitmapFont
    private val loadingLayout = GlyphLayout()
    private var loadingTimeSec = 0f
    private var loadingHoldSec = 0f
    private var displayProgress = 0f
    private var assetsDone = false
    private var assetLoadFailed = false

    /** True once V4 assets are loaded and the renderer, HUD and panels exist. */
    private var ready = false
    private var lastWidth = 0
    private var lastHeight = 0

    private val rawMaterials = listOf(MaterialId.RAW_ORE, MaterialId.RAW_SILICON, MaterialId.RAW_POLYMER, MaterialId.RAW_COAL)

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
        lastWidth = Gdx.graphics.width
        lastHeight = Gdx.graphics.height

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

        stage = Stage(ExtendViewport(1280f, 720f))
        skin = HudSkinFactory.create()

        initLoadingScreen()

        // Start streaming the real binary assets; the loading screen runs until update() finishes.
        v4Assets = V4AssetManager()
        try {
            v4Assets.queueAll()
        } catch (t: Throwable) {
            Gdx.app.error(TAG, "Antrean aset V4 gagal, memakai model prosedural", t)
            assetLoadFailed = true
            assetsDone = true
        }

        // No gameplay input until the world is ready.
        Gdx.input.inputProcessor = null
    }

    /** Builds the renderer, audio, HUD and panels once V4 assets are available. */
    private fun finishInitialization() {
        worldRenderer = V4PbrWorldRenderer(cameraController, v4Assets)
        environmentRenderer = V3EnvironmentAndHeatmapRenderer(cameraController)
        audioEngine = FactoryAudioEngine(v4Assets)
        worldCompositeBatch = SpriteBatch()
        resizeWorldBuffer(lastWidth, lastHeight)

        hud = V4TacticalHud(
            uiSkin = skin,
            hostStage = stage,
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
        hud.onBuildSelectionChanged = { type ->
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
        qualitySystem.onMinuteSample = { sample -> analyticsPanel.recordMinuteSample(sample) }
        wireHud()

        hud.attachTo(stage)
        if (hud.stage == null) stage.addActor(hud)
        stage.addActor(actionOverlay)
        stage.addActor(inspectorPanel)
        stage.addActor(analyticsPanel)

        modMenu = FloatingModMenu(stage, skin)

        // Every production machine (seeded, loaded or templated) gets a default operator.
        ensureWorkers()

        Gdx.input.inputProcessor = InputMultiplexer(stage, cameraController)

        if (lastWidth > 0 && lastHeight > 0) {
            worldRenderer.resize(lastWidth, lastHeight)
            modMenu.resize(lastWidth, lastHeight)
        }
        ready = true
    }

    // ------------------------------------------------------------------ loading screen

    private fun initLoadingScreen() {
        loadingViewport = ExtendViewport(1280f, 720f)
        loadingViewport.update(max(lastWidth, 1), max(lastHeight, 1), true)
        loadingShapes = ShapeRenderer()
        loadingBatch = SpriteBatch()
        loadingFont = BitmapFont()
        loadingFont.region.texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
    }

    private fun renderLoading(delta: Float) {
        loadingTimeSec += delta

        if (!assetsDone) {
            assetsDone = try {
                v4Assets.update()
            } catch (t: Throwable) {
                Gdx.app.error(TAG, "Pemuatan aset V4 gagal, lanjut dengan aset yang tersedia", t)
                assetLoadFailed = true
                true
            }
        }

        val target = if (assetsDone) 1f else v4Assets.progress.coerceIn(0f, 1f)
        displayProgress = max(displayProgress, displayProgress + (target - displayProgress) * min(1f, delta * 6f))
        if (assetsDone && displayProgress > 0.995f) displayProgress = 1f

        Gdx.gl.glClearColor(0.045f, 0.06f, 0.075f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        loadingViewport.apply()
        val w = loadingViewport.worldWidth
        val h = loadingViewport.worldHeight
        val proj = loadingViewport.camera.combined

        val barW = min(w * 0.62f, 720f)
        val barH = 14f
        val barX = (w - barW) / 2f
        val barY = h * 0.42f
        val fillW = barW * displayProgress

        loadingShapes.projectionMatrix = proj

        // Faint blueprint grid.
        loadingShapes.begin(ShapeRenderer.ShapeType.Line)
        loadingShapes.setColor(0.16f, 0.22f, 0.27f, 0.35f)
        var gx = 0f
        while (gx <= w) {
            loadingShapes.line(gx, 0f, gx, h)
            gx += GRID_SPACING
        }
        var gy = 0f
        while (gy <= h) {
            loadingShapes.line(0f, gy, w, gy)
            gy += GRID_SPACING
        }
        // Bar frame and corner ticks.
        loadingShapes.setColor(0.35f, 0.47f, 0.55f, 0.9f)
        loadingShapes.rect(barX - 4f, barY - 4f, barW + 8f, barH + 8f)
        loadingShapes.setColor(0.98f, 0.70f, 0.18f, 0.95f)
        loadingShapes.line(barX - 14f, barY + barH + 14f, barX + 26f, barY + barH + 14f)
        loadingShapes.line(barX - 14f, barY + barH + 14f, barX - 14f, barY + barH - 8f)
        loadingShapes.line(barX + barW + 14f, barY - 14f, barX + barW - 26f, barY - 14f)
        loadingShapes.line(barX + barW + 14f, barY - 14f, barX + barW + 14f, barY + 8f)
        loadingShapes.end()

        loadingShapes.begin(ShapeRenderer.ShapeType.Filled)
        loadingShapes.setColor(0.08f, 0.11f, 0.14f, 1f)
        loadingShapes.rect(barX, barY, barW, barH)
        loadingShapes.setColor(0.98f, 0.70f, 0.18f, 1f)
        loadingShapes.rect(barX, barY, fillW, barH)
        if (displayProgress < 1f) {
            val pulse = 0.65f + 0.35f * MathUtils.sin(loadingTimeSec * 6f)
            val head = min(18f, fillW)
            loadingShapes.setColor(1f, 0.92f, 0.62f, pulse)
            loadingShapes.rect(barX + fillW - head, barY, head, barH)
        }
        // Segment separators give the bar a tactical, gauge-like look.
        loadingShapes.setColor(0.045f, 0.06f, 0.075f, 1f)
        for (i in 1 until BAR_SEGMENTS) {
            loadingShapes.rect(barX + barW * i / BAR_SEGMENTS - 1f, barY, 2f, barH)
        }
        loadingShapes.end()

        val percent = (displayProgress * 100f).toInt().coerceIn(0, 100)
        val status = when {
            assetLoadFailed -> "Sebagian aset gagal dimuat, memakai model prosedural"
            displayProgress < 0.35f -> "Memuat model 3D mesin dan properti"
            displayProgress < 0.80f -> "Memuat tekstur PBR lantai"
            displayProgress < 1f -> "Memuat audio pabrik"
            else -> "Aset siap, memulai simulasi"
        }
        val tip = LOADING_TIPS[((loadingTimeSec / 2.5f).toInt()) % LOADING_TIPS.size]

        loadingBatch.projectionMatrix = proj
        loadingBatch.begin()

        loadingFont.data.setScale(2.4f)
        loadingFont.setColor(0.93f, 0.96f, 0.98f, 1f)
        loadingLayout.setText(loadingFont, "FACTORY SIM ENDFIELD")
        loadingFont.draw(loadingBatch, loadingLayout, (w - loadingLayout.width) / 2f, barY + 150f)

        loadingFont.data.setScale(1.15f)
        loadingFont.setColor(0.98f, 0.70f, 0.18f, 1f)
        loadingLayout.setText(loadingFont, "V4 PBR TACTICAL EDITION")
        loadingFont.draw(loadingBatch, loadingLayout, (w - loadingLayout.width) / 2f, barY + 112f)

        loadingFont.data.setScale(1.1f)
        if (assetLoadFailed) loadingFont.setColor(1f, 0.55f, 0.25f, 1f)
        else loadingFont.setColor(0.70f, 0.80f, 0.86f, 1f)
        loadingFont.draw(loadingBatch, status, barX, barY + barH + 34f)

        loadingFont.setColor(0.93f, 0.96f, 0.98f, 1f)
        val percentText = "$percent%"
        loadingLayout.setText(loadingFont, percentText)
        loadingFont.draw(loadingBatch, loadingLayout, barX + barW - loadingLayout.width, barY + barH + 34f)

        loadingFont.data.setScale(0.95f)
        loadingFont.setColor(0.52f, 0.62f, 0.69f, 1f)
        loadingLayout.setText(loadingFont, tip)
        loadingFont.draw(loadingBatch, loadingLayout, (w - loadingLayout.width) / 2f, barY - 34f)

        loadingBatch.end()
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

    private fun wireHud() {
        hud.onModeChanged = { mode ->
            V3RuntimeState.gameMode = mode
            if (mode == GameMode.EASY) qualitySystem.resetGridTrip()
            hud.showToast("Mode: ${mode.label}")
        }
        hud.onSaveRequested = {
            val saved = LayoutSaveAndTemplates.saveLayout(grid)
            if (saved) autosaveAllowed = true
            hud.showToast(if (saved) "Layout tersimpan" else "Gagal menyimpan layout")
        }
        hud.onResetConfirmed = {
            clearTileFocus()
            LayoutSaveAndTemplates.resetToEmptyGround(grid)
            resetRuntimeKeepingSettings()
            hud.showToast("Lahan dikosongkan")
        }
        hud.onTemplateSelected = { templateId, clearFirst ->
            clearTileFocus()
            if (clearFirst) resetRuntimeKeepingSettings()
            val placed = LayoutSaveAndTemplates.applyTemplate(grid, templateId, clearFirst = clearFirst)
            if (placed > 0) {
                ensureWorkers()
                audioEngine.playBuildSfx()
                triggerSurge()
                hud.showToast("${templateId.title}: $placed bangunan dipasang")
            } else {
                hud.showToast("${templateId.title}: tidak ada kotak yang bisa dipakai")
            }
        }
        hud.onToggleHeatmap = { enabled -> V3RuntimeState.heatmapEnabled = enabled }
        hud.onOpenAnalytics = {
            clearTileFocus()
            analyticsPanel.show()
            analyticsPanel.toFront()
        }
        hud.onToggleWorkerType = { coord ->
            val machine = grid.getCell(coord)?.machine
            if (machine != null && isProcessor(machine.type)) {
                val next =
                    if (workforceSystem.getWorker(coord).type == WorkerType.HUMAN) WorkerType.ROBOT
                    else WorkerType.HUMAN
                workforceSystem.assignWorker(coord, next)
                hud.showToast("Pekerja: ${next.label}")
            } else if (machine != null) {
                hud.showToast("Hanya mesin produksi yang memiliki pekerja")
            }
        }
        hud.onRepairMachine = { coord ->
            val power = V3RuntimeState.powerV3
            if (power.isTripped && power.tripCooldownSec <= 0f) qualitySystem.resetGridTrip()
            workforceSystem.triggerManualRepair(coord)
            hud.showToast("Perbaikan manual dimulai")
        }
    }

    /** Gives every production machine without a worker a default human operator. */
    private fun ensureWorkers() {
        for (machine in grid.getAllMachines()) {
            if (isProcessor(machine.type) && !V3RuntimeState.workers.containsKey(machine.coord)) {
                workforceSystem.assignWorker(machine.coord, WorkerType.HUMAN)
            }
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
            // New production machines always get an operator so the 3D worker shows up at once.
            if (isProcessor(machine.type) && !V3RuntimeState.workers.containsKey(machine.coord)) {
                workforceSystem.assignWorker(machine.coord, WorkerType.HUMAN)
            }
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

    // ------------------------------------------------------------------ world interaction

    private fun handleWorldTap(coord: GridCoord) {
        if (!ready) return
        hud.dismissGuide()
        val cell = grid.getCell(coord) ?: return
        val occupied = cell.machine != null || cell.logistics != null
        val buildType = hud.selectedBuildType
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
        worldRenderer.ghost = GhostPreview(type, coord, hud.currentBuildDirection, grid.canPlace(coord))
        actionOverlay.showPreview(coord, anchorHeightFor(type))
        hud.updateSelectedTile(coord, false)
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
        hud.updateSelectedTile(coord, true)
    }

    private fun clearTileFocus() {
        if (!ready) return
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        pendingCoord = null
        editCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        worldRenderer.powerCoverageTiles = emptyList()
        actionOverlay.hide()
        hud.updateSelectedTile(null, false)
    }

    private fun onPillRotate() {
        val pending = pendingCoord
        val edit = editCoord
        if (pending != null) {
            val type = hud.selectedBuildType ?: return
            val next = hud.currentBuildDirection.nextClockwise()
            hud.currentBuildDirection = next
            worldRenderer.ghost = GhostPreview(type, pending, next, grid.canPlace(pending))
        } else if (edit != null) {
            grid.rotateBuilding(edit)
        }
    }

    private fun onPillBuild() {
        val coord = pendingCoord ?: return
        val type = hud.selectedBuildType ?: return
        if (grid.placeBuilding(coord, type, hud.currentBuildDirection)) {
            forgetTile(coord)
            // Default operator so the 3D worker appears next to the new machine immediately.
            if (isProcessor(type) && grid.getCell(coord)?.machine != null) {
                workforceSystem.assignWorker(coord, WorkerType.HUMAN)
            }
            audioEngine.playBuildSfx()
            if (type.powerKw > 0f) triggerSurge()
        }
        pendingCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        actionOverlay.hide()
        hud.updateSelectedTile(null, false)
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
        val type = hud.selectedBuildType
        return if (type == MachineType.CONVEYOR || type == MachineType.FAST_CONVEYOR) type else null
    }

    private fun handleDragUpdated(path: List<GridCoord>) {
        if (!ready) return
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
        if (!ready) return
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
        audioEngine.playBuildSfx()
    }

    private fun directedPath(path: List<GridCoord>): List<Pair<GridCoord, Direction>> {
        val result = ArrayList<Pair<GridCoord, Direction>>(path.size)
        var travel = hud.currentBuildDirection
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
        val type = cell?.machine?.type ?: cell?.logistics?.type
        val radius = when (type) {
            MachineType.SUBSTATION -> 9
            MachineType.POWER_GENERATOR, MachineType.SOLAR_ARRAY, MachineType.POWER_POLE -> 5
            else -> 0
        }
        if (radius > 0) {
            val tiles = ArrayList<GridCoord>()
            for (x in (coord.x - radius)..(coord.x + radius)) {
                for (z in (coord.z - radius)..(coord.z + radius)) {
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
        lastWidth = width
        lastHeight = height
        loadingViewport.update(width, height, true)
        stage.viewport.update(width, height, true)
        cameraController.resize(width, height)
        if (ready) {
            worldRenderer.resize(width, height)
            modMenu.resize(width, height)
            resizeWorldBuffer(width, height)
        }
    }

    private fun resizeWorldBuffer(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val bufferWidth = (width * WORLD_RENDER_SCALE).roundToInt().coerceAtLeast(1)
        val bufferHeight = (height * WORLD_RENDER_SCALE).roundToInt().coerceAtLeast(1)
        if (worldBuffer?.width == bufferWidth && worldBuffer?.height == bufferHeight) return
        worldBuffer?.dispose()
        worldBuffer = FrameBuffer(Pixmap.Format.RGBA8888, bufferWidth, bufferHeight, true).also {
            it.colorBufferTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        }
    }

    override fun render() {
        val delta = Gdx.graphics.deltaTime.coerceAtMost(0.1f)

        if (!ready) {
            renderLoading(delta)
            if (assetsDone && displayProgress >= 1f) {
                loadingHoldSec += delta
                // Hold the full bar for a moment, then build the V4 world.
                if (loadingHoldSec >= LOADING_HOLD_SEC) finishInitialization()
            }
            return
        }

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

        // Render the world at reduced resolution; the Stage and HUD remain native-resolution.
        val buffer = worldBuffer
        if (buffer != null) {
            buffer.begin()
            Gdx.gl.glViewport(0, 0, buffer.width, buffer.height)
            worldRenderer.render(
                delta, grid.getAllMachines(), grid.getAllLogistics(), renderTimeSec,
                buffer.width, buffer.height
            )
            environmentRenderer.updateAndRender(delta, cameraController.camera, grid)
            buffer.end()

            Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
            Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
            Gdx.gl.glDepthMask(true)
            worldCompositeBatch?.let { batch ->
                batch.projectionMatrix.setToOrtho2D(
                    0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()
                )
                batch.begin()
                batch.draw(
                    buffer.colorBufferTexture, 0f, 0f,
                    Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat(),
                    0f, 1f, 1f, 0f
                )
                batch.end()
            }
        }

        // 4. Audio
        audioEngine.update(delta, cameraController.camera.position, grid)

        // 5. Off-screen 3D preview must be drawn before the stage batch begins.
        hud.renderPreview(delta)

        stage.act(delta)
        stage.draw()
    }

    override fun pause() {
        if (ready && autosaveAllowed) LayoutSaveAndTemplates.saveLayout(grid)
    }

    override fun dispose() {
        Gdx.input.inputProcessor = null
        if (ready) {
            audioEngine.dispose()
            modMenu.dispose()
            environmentRenderer.dispose()
            worldRenderer.dispose()
        }
        worldBuffer?.dispose()
        worldCompositeBatch?.dispose()
        v4Assets.dispose()
        loadingShapes.dispose()
        loadingBatch.dispose()
        loadingFont.dispose()
        stage.dispose()
        skin.dispose()
    }

    private companion object {
        const val TAG = "FactoryGameMain"
        const val MAX_SLICES = 240
        const val STATE_REFRESH_SEC = 0.2f
        const val QC_INTERCEPT_PROGRESS = 0.75f
        const val SOLID_WASTE_PER_CYCLE = 0.5f
        const val LIQUID_WASTE_PER_CYCLE = 0.25f
        const val WORLD_RENDER_SCALE = 0.8f
        const val LOADING_HOLD_SEC = 0.2f
        const val GRID_SPACING = 64f
        const val BAR_SEGMENTS = 20
        val LOADING_TIPS = listOf(
            "Seimbangkan beban lini produksi untuk menaikkan OEE.",
            "Pekerja Robotik tidak lelah, tetapi bisa mengalami kerusakan.",
            "Stasiun QC memisahkan produk cacat sebelum mencapai gudang.",
            "Pasang pembangkit listrik sebelum menambah mesin baru.",
            "Aktifkan heatmap untuk menemukan titik kemacetan."
        )
    }
}
