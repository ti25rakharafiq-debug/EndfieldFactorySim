package com.factorysim.endfield.ui

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.*
import kotlin.math.abs

/** Draggable Liquid Glass [MOD] pill that opens the cheat panel. */
class FloatingModMenu(
    private val hostStage: Stage,
    private val uiSkin: Skin
) : Disposable {

    private val speedSteps = floatArrayOf(1f, 2f, 5f, 10f)
    private val speedLabels = arrayOf("1x", "2x", "5x", "10x")

    private var expanded = false
    private var userMoved = false

    private val modPill = Table()
    private val modLabel = Label("MOD", uiSkin, "ink")
    private val panelRoot = Table()

    private val storageButton = toggleButton()
    private val cycleButton = toggleButton()
    private val powerButton = toggleButton()
    private val speedButton = toggleButton()
    private val jamButton = TextButton("Clear Belt Jams", uiSkin, "pill-peach")

    private val lavenderPill: Drawable = uiSkin.get("pill-lavender", Drawable::class.java)
    private val sagePill: Drawable = uiSkin.get("pill-sage", Drawable::class.java)

    val isExpanded: Boolean
        get() = expanded

    init {
        modPill.background = lavenderPill
        modPill.touchable = Touchable.enabled
        modPill.add(modLabel).expand().center()
        modPill.setSize(PILL_W, PILL_H)
        modPill.addListener(DragListener())

        storageButton.addListener(onChange {
            CheatFlags.unlimitedStorage = !CheatFlags.unlimitedStorage
            refreshStates()
        })
        cycleButton.addListener(onChange {
            CheatFlags.zeroCycleTime = !CheatFlags.zeroCycleTime
            refreshStates()
        })
        powerButton.addListener(onChange {
            CheatFlags.infinitePower = !CheatFlags.infinitePower
            refreshStates()
        })
        speedButton.addListener(onChange {
            cycleSpeed()
            refreshStates()
        })
        jamButton.setProgrammaticChangeEvents(false)
        jamButton.addListener(onChange {
            CheatFlags.autoBalanceTrigger = true
            jamButton.isChecked = false
        })

        val title = Label("MENU MOD", uiSkin, "title")
        title.setAlignment(Align.center)

        panelRoot.background = uiSkin.get("panel-strong", Drawable::class.java)
        panelRoot.touchable = Touchable.enabled
        panelRoot.add(title).width(BTN_W).padBottom(8f).row()
        panelRoot.add(storageButton).size(BTN_W, BTN_H).padBottom(2f).row()
        panelRoot.add(cycleButton).size(BTN_W, BTN_H).padBottom(2f).row()
        panelRoot.add(powerButton).size(BTN_W, BTN_H).padBottom(2f).row()
        panelRoot.add(speedButton).size(BTN_W, BTN_H).padBottom(2f).row()
        panelRoot.add(jamButton).size(BTN_W, BTN_H)
        panelRoot.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        })
        panelRoot.pack()
        panelRoot.isVisible = false

        hostStage.addActor(panelRoot)
        hostStage.addActor(modPill)

        anchorTopRight()
        refreshStates()
        syncPanel()
    }

    private fun toggleButton(): TextButton {
        val button = TextButton("", uiSkin, "toggle")
        button.setProgrammaticChangeEvents(false)
        return button
    }

    private fun onChange(action: () -> Unit): ChangeListener = object : ChangeListener() {
        override fun changed(event: ChangeListener.ChangeEvent?, actor: Actor?) {
            action()
        }
    }

    private inner class DragListener : InputListener() {
        private var grabX = 0f
        private var grabY = 0f
        private var downStageX = 0f
        private var downStageY = 0f
        private var dragged = false

        override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
            if (pointer != 0) return false
            grabX = x
            grabY = y
            downStageX = event.stageX
            downStageY = event.stageY
            dragged = false
            return true
        }

        override fun touchDragged(event: InputEvent, x: Float, y: Float, pointer: Int) {
            if (pointer != 0) return
            if (!dragged) {
                if (abs(event.stageX - downStageX) < 14f && abs(event.stageY - downStageY) < 14f) return
                dragged = true
            }
            modPill.moveBy(x - grabX, y - grabY)
            userMoved = true
            clampToStage()
            syncPanel()
        }

        override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
            if (pointer == 0 && !dragged) setExpanded(!expanded)
        }
    }

    private fun cycleSpeed() {
        val current = CheatFlags.simSpeedMultiplier
        val index = speedSteps.indexOfFirst { abs(it - current) < 0.01f }
        CheatFlags.simSpeedMultiplier = speedSteps[(index + 1) % speedSteps.size]
    }

    private fun applyToggle(button: TextButton, name: String, on: Boolean) {
        button.setText(if (on) "$name [ON]" else "$name [OFF]")
        button.isChecked = on
    }

    private fun refreshStates() {
        applyToggle(storageButton, "Unlimited Storage", CheatFlags.unlimitedStorage)
        applyToggle(cycleButton, "Zero Cycle Time", CheatFlags.zeroCycleTime)
        applyToggle(powerButton, "Infinite Power", CheatFlags.infinitePower)

        val speed = CheatFlags.simSpeedMultiplier
        val index = speedSteps.indexOfFirst { abs(it - speed) < 0.01f }
        speedButton.setText(if (index >= 0) "Sim Speed [${speedLabels[index]}]" else "Sim Speed [custom]")
        speedButton.isChecked = speed > 1.001f

        modPill.background = if (expanded) sagePill else lavenderPill
    }

    fun setExpanded(value: Boolean) {
        expanded = value
        panelRoot.isVisible = value
        refreshStates()
        if (value) {
            panelRoot.toFront()
            modPill.toFront()
            syncPanel()
        }
    }

    private fun anchorTopRight() {
        val maxX = maxOf(0f, hostStage.width - SIDE_MARGIN - modPill.width)
        val y = maxOf(0f, hostStage.height - TOP_INSET - modPill.height)
        modPill.setPosition(maxX, y)
    }

    private fun clampToStage() {
        val maxX = maxOf(0f, hostStage.width - modPill.width)
        val maxY = maxOf(0f, hostStage.height - modPill.height)
        modPill.setPosition(modPill.x.coerceIn(0f, maxX), modPill.y.coerceIn(0f, maxY))
    }

    private fun syncPanel() {
        val maxX = maxOf(4f, hostStage.width - panelRoot.width - 4f)
        val px = modPill.x.coerceIn(4f, maxX)
        var py = modPill.y - panelRoot.height - 4f
        if (py < 4f) {
            val above = modPill.y + modPill.height + 4f
            val maxY = maxOf(4f, hostStage.height - panelRoot.height - 4f)
            py = above.coerceAtMost(maxY)
        }
        panelRoot.setPosition(px, py)
    }

    fun resize(width: Int, height: Int) {
        if (userMoved) clampToStage() else anchorTopRight()
        syncPanel()
    }

    override fun dispose() {
        panelRoot.remove()
        modPill.remove()
    }

    private companion object {
        const val PILL_W = 112f
        const val PILL_H = 64f
        const val BTN_W = 340f
        const val BTN_H = 64f
        const val SIDE_MARGIN = 230f
        const val TOP_INSET = 84f
    }
}
