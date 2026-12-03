package com.factorysim.endfield

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.GL20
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
    private lateinit var inspectorPanel: MachineInspectorPanel
    private lateinit var modMenu: FloatingModMenu

    private val rawMaterials = listOf(MaterialId.RAW_ORE, MaterialId.RAW_SILICON, MaterialId.RAW_POLYMER)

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

        worldRenderer = FactoryWorldRenderer(cameraController)

        stage = Stage(ExtendViewport(1280f, 720f))
        skin = HudSkinFactory.create()

        buildToolbar = BuildToolbarUI(
            uiSkin = skin,
            statusProvider = {
                FactoryStatus(
                    generatedKw = simulationEngine.totalPowerGeneratedKw,
                    consumedKw = simulationEngine.totalPowerConsumedKw,
                    globalOeePercent = simulationEngine.globalOee,
                    itemsPerMinute = simulationEngine.totalThroughputPerMin
                )
            },
            onRotateCamera = { cameraController.rotate90DegreesClockwise() }
        )

        inspectorPanel = MachineInspectorPanel(skin) {
            worldRenderer.selectedTile = null
        }

        stage.addActor(buildToolbar)
        stage.addActor(inspectorPanel)

        modMenu = FloatingModMenu(stage)

        Gdx.input.inputProcessor = InputMultiplexer(stage, cameraController)
    }

    private fun handleWorldTap(coord: GridCoord) {
        worldRenderer.selectedTile = coord
        val buildType = buildToolbar.selectedBuildType

        when {
            buildType != null -> {
                grid.placeBuilding(coord, buildType, buildToolbar.currentBuildDirection)
                updatePowerOverlay(coord)
            }
            buildToolbar.isRotateTileMode -> {
                grid.rotateBuilding(coord)
            }
            buildToolbar.isDemolishMode -> {
                grid.removeBuilding(coord)
                worldRenderer.powerCoverageTiles = emptyList()
            }
            else -> {
                updatePowerOverlay(coord)
                openInspectorFor(coord)
            }
        }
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
                    val m = machine.metrics
                    val recipeName = machine.activeRecipe?.output?.displayName ?: "Utility"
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
                },
                onSwitch = { machine.cycleNextRecipe() }
            )
        } else if (node != null) {
            inspectorPanel.show(
                provider = {
                    val m = node.metrics
                    val label = if (node.type == MachineType.STORAGE_IN) {
                        "${node.type.displayName} [${node.selectedSourceMaterial.displayName}]"
                    } else {
                        "${node.type.displayName} (Items: ${node.itemsTransferredCount})"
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

        Gdx.gl.glClearColor(0.05f, 0.06f, 0.09f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        worldRenderer.render(delta, grid.getAllMachines(), grid.getAllLogistics())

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
