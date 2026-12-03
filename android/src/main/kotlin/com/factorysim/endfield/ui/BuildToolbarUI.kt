package com.factorysim.endfield.ui

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.factorysim.endfield.core.*
import java.util.Locale

data class FactoryStatus(
    val generatedKw: Float,
    val consumedKw: Float,
    val globalOeePercent: Float,
    val itemsPerMinute: Float
)

class BuildToolbarUI(
    uiSkin: Skin,
    private val statusProvider: () -> FactoryStatus,
    private val onRotateCamera: () -> Unit
) : Table() {

    var selectedBuildType: MachineType? = null
        set(value) {
            field = value
            if (value != null) {
                isDemolishMode = false
                isRotateTileMode = false
            }
            refreshButtons()
        }

    var currentBuildDirection: Direction = enumValues<Direction>().first()
        set(value) {
            field = value
            refreshButtons()
        }

    var isDemolishMode: Boolean = false
        set(value) {
            field = value
            if (value) {
                selectedBuildType = null
                isRotateTileMode = false
            }
            refreshButtons()
        }

    var isRotateTileMode: Boolean = false
        set(value) {
            field = value
            if (value) {
                selectedBuildType = null
                isDemolishMode = false
            }
            refreshButtons()
        }

    val isInspectMode: Boolean
        get() = selectedBuildType == null && !isDemolishMode && !isRotateTileMode

    private val powerLabel = Label("", uiSkin)
    private val oeeLabel = Label("", uiSkin)
    private val throughputLabel = Label("", uiSkin)
    private val normalPowerStyle = uiSkin.get("default", Label.LabelStyle::class.java)
    private val alertPowerStyle = uiSkin.get("alert", Label.LabelStyle::class.java)

    private val inspectButton = toggle("INSPECT", uiSkin, "toggle")
    private val rotateTileButton = toggle("ROTATE TILE", uiSkin, "toggle")
    private val demolishButton = toggle("DEMOLISH", uiSkin, "danger")
    private val buildButtons: Map<MachineType, TextButton> =
        enumValues<MachineType>().associateWith { toggle(displayName(it.name), uiSkin, "toggle") }

    private var refreshTimer = 0f

    init {
        setFillParent(true)
        touchable = Touchable.childrenOnly
        val panelDrawable = uiSkin.get("panel", Drawable::class.java)

        val topBar = Table()
        topBar.background = panelDrawable
        blockWorldInput(topBar)
        for (label in listOf(powerLabel, oeeLabel, throughputLabel)) {
            label.setEllipsis(true)
            topBar.add(label).expandX().fillX().minWidth(0f).padRight(16f)
        }
        val cameraButton = TextButton("ROTATE CAM 90°", uiSkin)
        cameraButton.addListener(onChange { onRotateCamera() })
        topBar.add(cameraButton).height(BUTTON_HEIGHT)

        val toolRow = Table()
        toolRow.defaults().height(BUTTON_HEIGHT).minWidth(170f).padRight(8f)
        toolRow.add(inspectButton)
        toolRow.add(rotateTileButton)
        toolRow.add(demolishButton)
        buildButtons.values.forEach { toolRow.add(it) }

        val scroll = ScrollPane(toolRow, uiSkin)
        scroll.setScrollingDisabled(false, true)
        scroll.setOverscroll(false, false)
        scroll.setFadeScrollBars(false)

        val dock = Table()
        dock.background = panelDrawable
        blockWorldInput(dock)
        dock.add(scroll).growX().minWidth(0f)

        add(topBar).growX().top().row()
        add().expand().row()
        add(dock).growX().bottom()

        inspectButton.addListener(onChange { selectInspect() })
        rotateTileButton.addListener(onChange { isRotateTileMode = true })
        demolishButton.addListener(onChange { isDemolishMode = true })
        buildButtons.forEach { (type, button) ->
            button.addListener(onChange {
                if (selectedBuildType == type) rotateBuildDirection() else selectedBuildType = type
            })
        }

        refreshButtons()
        refreshStatus()
    }

    fun selectInspect() {
        selectedBuildType = null
        isDemolishMode = false
        isRotateTileMode = false
    }

    fun rotateBuildDirection() {
        val directions = enumValues<Direction>()
        currentBuildDirection = directions[(currentBuildDirection.ordinal + 1) % directions.size]
    }

    override fun act(delta: Float) {
        super.act(delta)
        refreshTimer += delta
        if (refreshTimer >= REFRESH_SECONDS) {
            refreshTimer = 0f
            refreshStatus()
        }
    }

    private fun refreshStatus() {
        val status = statusProvider()
        powerLabel.setStyle(if (status.consumedKw > status.generatedKw) alertPowerStyle else normalPowerStyle)
        powerLabel.setText(
            String.format(Locale.US, "Power %.0f / %.0f kW", status.generatedKw, status.consumedKw)
        )
        oeeLabel.setText(String.format(Locale.US, "OEE %.1f%%", status.globalOeePercent))
        throughputLabel.setText(String.format(Locale.US, "%.1f items/min", status.itemsPerMinute))
    }

    private fun refreshButtons() {
        inspectButton.isChecked = isInspectMode
        rotateTileButton.isChecked = isRotateTileMode
        demolishButton.isChecked = isDemolishMode
        buildButtons.forEach { (type, button) ->
            val selected = selectedBuildType == type
            button.isChecked = selected
            val title = displayName(type.name)
            button.setText(if (selected) "$title [${currentBuildDirection.name}]" else title)
        }
    }

    private fun toggle(title: String, uiSkin: Skin, styleName: String): TextButton {
        val button = TextButton(title, uiSkin, styleName)
        button.setProgrammaticChangeEvents(false)
        return button
    }

    private fun displayName(raw: String): String = raw.replace('_', ' ')

    private fun onChange(action: () -> Unit): ChangeListener = object : ChangeListener() {
        override fun changed(event: ChangeListener.ChangeEvent?, actor: Actor?) {
            action()
        }
    }

    private fun blockWorldInput(target: Table) {
        target.touchable = Touchable.enabled
        target.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        })
    }

    private companion object {
        const val BUTTON_HEIGHT = 76f
        const val REFRESH_SECONDS = 0.25f
    }
}
