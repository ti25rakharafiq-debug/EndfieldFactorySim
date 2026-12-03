package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Disposable
import com.factorysim.endfield.core.*
import kotlin.math.abs

class FloatingModMenu(private val stage: Stage) : Disposable {

    private val neonGreen = Color(0.10f, 0.92f, 0.38f, 1f)
    private val offGray = Color(0.20f, 0.21f, 0.24f, 1f)
    private val panelDark = Color(0.03f, 0.04f, 0.08f, 0.95f)
    private val neonCyan = Color(0.00f, 0.88f, 1.00f, 1f)
    private val toggleIdle = Color(0.05f, 0.07f, 0.12f, 0.92f)
    private val execIdle = Color(0.08f, 0.16f, 0.24f, 1f)
    private val execActive = Color(1.00f, 0.58f, 0.10f, 1f)
    private val textOnBright = Color(0.02f, 0.05f, 0.03f, 1f)
    private val textOnDark = Color(0.78f, 0.80f, 0.84f, 1f)

    private val whitePixel: Texture = run {
        val pm = Pixmap(2, 2, Pixmap.Format.RGBA8888)
        pm.setColor(Color.WHITE)
        pm.fill()
        val tex = Texture(pm)
        pm.dispose()
        tex
    }
    private val whiteDrawable = TextureRegionDrawable(TextureRegion(whitePixel))

    private val font: BitmapFont = BitmapFont().apply {
        data.setScale(1.5f)
        region.texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
    }
    private val labelStyle: Label.LabelStyle = Label.LabelStyle().also { it.font = font }

    private class ToggleSpec(name: String) {
        val on: String = "$name [ON]"
        val off: String = "$name [OFF]"
    }

    private val storageSpec = ToggleSpec("Unlimited Storage")
    private val cycleSpec = ToggleSpec("Zero Cycle Time")
    private val powerSpec = ToggleSpec("Infinite Power")

    private val speedSteps = floatArrayOf(1f, 2f, 5f, 10f)
    private val speedTexts = arrayOf("Sim Speed [1x]", "Sim Speed [2x]", "Sim Speed [5x]", "Sim Speed [10x]")

    private var expanded = false
    private var userMoved = false

    private val topInset = 112f
    private val sideMargin = 16f

    private fun tinted(c: Color): Drawable = whiteDrawable.tint(c)

    private inner class NeonButton(
        initialText: String,
        private val activeBg: Drawable,
        private val inactiveBg: Drawable,
        private val activeText: Color,
        private val inactiveText: Color
    ) : Table() {
        private val label = Label(initialText, labelStyle)
        private var currentText = initialText
        var onClick: () -> Unit = {}

        init {
            touchable = Touchable.enabled
            label.setAlignment(Align.center)
            add(label).expand().center()
            background = inactiveBg
            label.color.set(inactiveText)
            addListener(object : ClickListener() {
                override fun clicked(event: InputEvent?, x: Float, y: Float) {
                    onClick()
                }
            })
        }

        fun setLabelText(text: String) {
            if (text != currentText) {
                currentText = text
                label.setText(text)
            }
        }

        fun setActive(active: Boolean) {
            background = if (active) activeBg else inactiveBg
            label.color.set(if (active) activeText else inactiveText)
        }
    }

    private fun newToggleButton(): NeonButton =
        NeonButton("", tinted(neonGreen), tinted(offGray), textOnBright, textOnDark)

    private val modToggle = NeonButton("[MOD]", tinted(neonCyan), tinted(toggleIdle), textOnBright, neonCyan)

    private val storageButton = newToggleButton()
    private val cycleButton = newToggleButton()
    private val powerButton = newToggleButton()
    private val speedButton = newToggleButton()
    private val jamButton = NeonButton("Clear Belt Jams [EXEC]", tinted(execActive), tinted(execIdle), textOnBright, neonCyan)

    private val panelRoot = object : Table() {
        override fun act(delta: Float) {
            super.act(delta)
            if (isVisible) refreshStates()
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
            modToggle.moveBy(x - grabX, y - grabY)
            userMoved = true
            clampToStage()
            syncPanel()
        }

        override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
            if (pointer == 0 && !dragged) setExpanded(!expanded)
        }
    }

    val isExpanded: Boolean
        get() = expanded

    init {
        storageButton.onClick = { CheatFlags.unlimitedStorage = !CheatFlags.unlimitedStorage; refreshStates() }
        cycleButton.onClick = { CheatFlags.zeroCycleTime = !CheatFlags.zeroCycleTime; refreshStates() }
        powerButton.onClick = { CheatFlags.infinitePower = !CheatFlags.infinitePower; refreshStates() }
        speedButton.onClick = { cycleSpeed(); refreshStates() }
        jamButton.onClick = { CheatFlags.autoBalanceTrigger = true; refreshStates() }

        val title = Label("// MOD MENU //", labelStyle)
        title.color.set(neonCyan)
        title.setAlignment(Align.center)

        val inner = Table()
        inner.background = tinted(panelDark)
        inner.pad(14f)
        inner.add(title).width(380f).padBottom(10f).row()
        inner.add(storageButton).width(380f).height(60f).padBottom(8f).row()
        inner.add(cycleButton).width(380f).height(60f).padBottom(8f).row()
        inner.add(powerButton).width(380f).height(60f).padBottom(8f).row()
        inner.add(speedButton).width(380f).height(60f).padBottom(8f).row()
        inner.add(jamButton).width(380f).height(60f).row()

        panelRoot.touchable = Touchable.enabled
        panelRoot.background = tinted(neonCyan)
        panelRoot.pad(2f)
        panelRoot.add(inner)
        panelRoot.pack()
        panelRoot.isVisible = false
        panelRoot.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        })

        modToggle.setSize(120f, 60f)
        modToggle.addListener(DragListener())

        stage.addActor(panelRoot)
        stage.addActor(modToggle)

        anchorTopLeft()
        refreshStates()
        syncPanel()
    }

    private fun cycleSpeed() {
        val current = CheatFlags.simSpeedMultiplier
        var index = -1
        for (i in speedSteps.indices) {
            if (abs(speedSteps[i] - current) < 0.01f) {
                index = i
                break
            }
        }
        CheatFlags.simSpeedMultiplier = speedSteps[(index + 1) % speedSteps.size]
    }

    private fun applyToggle(button: NeonButton, spec: ToggleSpec, on: Boolean) {
        button.setLabelText(if (on) spec.on else spec.off)
        button.setActive(on)
    }

    private fun refreshStates() {
        applyToggle(storageButton, storageSpec, CheatFlags.unlimitedStorage)
        applyToggle(cycleButton, cycleSpec, CheatFlags.zeroCycleTime)
        applyToggle(powerButton, powerSpec, CheatFlags.infinitePower)

        val speed = CheatFlags.simSpeedMultiplier
        var speedIndex = -1
        for (i in speedSteps.indices) {
            if (abs(speedSteps[i] - speed) < 0.01f) {
                speedIndex = i
                break
            }
        }
        speedButton.setLabelText(if (speedIndex >= 0) speedTexts[speedIndex] else "Sim Speed [custom]")
        speedButton.setActive(speed > 1.001f)

        jamButton.setActive(CheatFlags.autoBalanceTrigger)
        modToggle.setActive(expanded)
    }

    fun setExpanded(value: Boolean) {
        expanded = value
        panelRoot.isVisible = value
        refreshStates()
        if (value) syncPanel()
    }

    private fun anchorTopLeft() {
        modToggle.setPosition(sideMargin, stage.height - topInset - modToggle.height)
    }

    private fun clampToStage() {
        val maxX = maxOf(0f, stage.width - modToggle.width)
        val maxY = maxOf(0f, stage.height - modToggle.height)
        modToggle.setPosition(modToggle.x.coerceIn(0f, maxX), modToggle.y.coerceIn(0f, maxY))
    }

    private fun syncPanel() {
        val maxX = maxOf(4f, stage.width - panelRoot.width - 4f)
        val px = modToggle.x.coerceIn(4f, maxX)
        var py = modToggle.y - panelRoot.height - 8f
        if (py < 4f) {
            val above = modToggle.y + modToggle.height + 8f
            val maxY = maxOf(4f, stage.height - panelRoot.height - 4f)
            py = above.coerceAtMost(maxY)
        }
        panelRoot.setPosition(px, py)
    }

    fun resize(width: Int, height: Int) {
        if (userMoved) clampToStage() else anchorTopLeft()
        syncPanel()
    }

    override fun dispose() {
        panelRoot.remove()
        modToggle.remove()
        whitePixel.dispose()
        font.dispose()
    }
}
