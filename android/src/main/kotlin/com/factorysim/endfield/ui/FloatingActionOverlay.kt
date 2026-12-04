package com.factorysim.endfield.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.math.Interpolation
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.factorysim.endfield.render.IsometricCameraController
import com.factorysim.endfield.world.GridCoord
import kotlin.math.max

/**
 * Clash-of-Clans style contextual pill row that hovers right above a world tile.
 * PREVIEW: [Putar] [Bangun] [Batal]. EDIT: [Putar] [Info IE] [Hapus].
 */
class FloatingActionOverlay(
    uiSkin: Skin,
    private val hostStage: Stage,
    private val cameraController: IsometricCameraController
) : Group() {

    enum class Mode { HIDDEN, PREVIEW, EDIT }

    var mode: Mode = Mode.HIDDEN
        private set

    var onRotate: () -> Unit = {}
    var onBuild: () -> Unit = {}
    var onCancel: () -> Unit = {}
    var onInfo: () -> Unit = {}
    var onDelete: () -> Unit = {}

    private val row = Table()
    private val rotateButton = TextButton("Putar", uiSkin, "pill-sky")
    private val buildButton = TextButton("Bangun", uiSkin, "pill-sage")
    private val cancelButton = TextButton("Batal", uiSkin, "pill-coral")
    private val infoButton = TextButton("Info IE", uiSkin, "pill-lavender")
    private val deleteButton = TextButton("Hapus", uiSkin, "pill-coral")

    private var anchor: GridCoord? = null
    private var anchorHeight = 1f
    private val projected = Vector3()
    private val stagePoint = Vector2()

    init {
        touchable = Touchable.childrenOnly
        row.isTransform = true
        row.isVisible = false

        rotateButton.addListener(clicked { onRotate() })
        buildButton.addListener(clicked { onBuild() })
        cancelButton.addListener(clicked { onCancel() })
        infoButton.addListener(clicked { onInfo() })
        deleteButton.addListener(clicked { onDelete() })

        addActor(row)
    }

    fun showPreview(coord: GridCoord, height: Float) {
        mode = Mode.PREVIEW
        populate(rotateButton, buildButton, cancelButton)
        present(coord, height)
    }

    fun showEdit(coord: GridCoord, height: Float) {
        mode = Mode.EDIT
        populate(rotateButton, infoButton, deleteButton)
        present(coord, height)
    }

    fun hide() {
        mode = Mode.HIDDEN
        anchor = null
        row.clearActions()
        row.isVisible = false
    }

    override fun act(delta: Float) {
        super.act(delta)
        reposition()
    }

    private fun populate(a: TextButton, b: TextButton, c: TextButton) {
        row.clearChildren()
        row.add(a).size(BUTTON_W, BUTTON_H).padRight(GAP)
        row.add(b).size(BUTTON_W, BUTTON_H).padRight(GAP)
        row.add(c).size(BUTTON_W, BUTTON_H)
        row.pack()
    }

    private fun present(coord: GridCoord, height: Float) {
        anchor = coord
        anchorHeight = height
        row.clearActions()
        row.isVisible = true
        row.color.a = 0f
        row.setScale(0.7f)
        row.addAction(
            Actions.parallel(
                Actions.fadeIn(0.12f),
                Actions.scaleTo(1f, 1f, 0.18f, Interpolation.swingOut)
            )
        )
        reposition()
    }

    private fun reposition() {
        val coord = anchor ?: return
        cameraController.worldToScreen(coord.x + 0.5f, anchorHeight, coord.z + 0.5f, projected)
        val behind = projected.z > 1f || projected.z < 0f
        row.isVisible = !behind
        if (behind) return

        // worldToScreen is bottom-left based; screenToStageCoordinates expects a top-left origin.
        stagePoint.set(projected.x, Gdx.graphics.height - projected.y)
        hostStage.screenToStageCoordinates(stagePoint)

        val w = row.width
        val h = row.height
        val maxX = max(MARGIN, hostStage.width - w - MARGIN)
        val maxY = max(MARGIN, hostStage.height - h - MARGIN)
        val x = (stagePoint.x - w * 0.5f).coerceIn(MARGIN, maxX)
        val y = (stagePoint.y + LIFT).coerceIn(MARGIN, maxY)
        row.setPosition(x, y)
        row.setOrigin((stagePoint.x - x).coerceIn(0f, w), 0f)
    }

    private fun clicked(action: () -> Unit): ClickListener = object : ClickListener() {
        override fun clicked(event: InputEvent?, x: Float, y: Float) {
            action()
        }
    }

    private companion object {
        const val BUTTON_W = 124f
        const val BUTTON_H = 64f
        const val GAP = 2f
        const val MARGIN = 8f
        const val LIFT = 14f
    }
}
