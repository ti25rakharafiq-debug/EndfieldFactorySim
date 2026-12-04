package com.factorysim.endfield

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.utils.viewport.ExtendViewport
import com.factorysim.endfield.core.*
import com.factorysim.endfield.world.*
import com.factorysim.endfield.logistics.*
import com.factorysim.endfield.machines.*
import com.factorysim.endfield.render.*
import com.factorysim.endfield.ui.*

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

    private val rawMaterials = listOf(MaterialId.RAW_ORE, MaterialId.RAW_SILICON, MaterialId.RAW_POLYMER)

    /** Empty tile that currently shows a build preview. */
    private var pendingCoord: GridCoord? = null

    /** Occupied tile that currently shows the edit pill. */
    private var editCoord: GridCoord? = null

    override fun create() {
        grid = FactoryGrid()
        grid.seedStarterFactory()

        powerGridManager = PowerGridManager(grid)
        logisticsManager = LogisticsManager(grid)
        productionProcessor = ProductionProcessor(grid)
        simulationEngine = SimulationEngine(grid, powerGridManager, logisticsManager, productionProcessor)

        cameraController = IsometricCameraController()
        cameraController.attachGrid(grid)
        cameraController.onTileTapped = { coord -> handleWorldTap(coord) }
        cameraController.onDragPathUpdated = { path -> handleDragUpdated(path) }
        cameraController.onDragPathCommitted = { path -> handleDragCommitted(path) }

        worldRenderer = FactoryWorldRenderer(cameraController)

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

        buildToolbar.attachTo(stage)
        stage.addActor(actionOverlay)
        stage.addActor(inspectorPanel)

        modMenu = FloatingModMenu(stage, skin)

        Gdx.input.inputProcessor = InputMultiplexer(stage, cameraController)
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
    }

    private fun clearTileFocus() {
        if (inspectorPanel.isOpen) inspectorPanel.hide()
        pendingCoord = null
        editCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        worldRenderer.powerCoverageTiles = emptyList()
        actionOverlay.hide()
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
        grid.placeBuilding(coord, type, buildToolbar.currentBuildDirection)
        pendingCoord = null
        worldRenderer.ghost = null
        worldRenderer.selectedTile = null
        actionOverlay.hide()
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
        grid.removeBuilding(coord)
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

        simulationEngine.update(delta)

        // The world renderer clears the screen using the active theme colour.
        worldRenderer.render(delta, grid.getAllMachines(), grid.getAllLogistics())

        // Off-screen 3D preview must be drawn before the stage batch begins.
        buildToolbar.renderPreview(delta)

        stage.act(delta)
        stage.draw()
    }

    override fun dispose() {
        Gdx.input.inputProcessor = null
        modMenu.dispose()
        worldRenderer.dispose()
        stage.dispose()
        skin.dispose()
    }
}
