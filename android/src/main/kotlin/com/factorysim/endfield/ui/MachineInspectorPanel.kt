package com.factorysim.endfield.ui

import com.badlogic.gdx.math.Interpolation
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Align
import com.factorysim.endfield.world.GridCoord
import java.util.Locale

enum class InspectorStatus(val styleName: String) {
    BALANCED_GREEN("badge-green"),
    STARVED_YELLOW("badge-yellow"),
    BOTTLENECK_RED("badge-red"),
    NO_POWER_GRAY("badge-gray")
}

enum class InspectorSwitch(val caption: String) {
    NONE(""),
    RECIPE("SWITCH RECIPE"),
    RAW_MATERIAL("SWITCH RAW MATERIAL")
}

data class InspectorSnapshot(
    val machineName: String,
    val coord: GridCoord,
    val status: InspectorStatus,
    val standardCycleSeconds: Float?,
    val actualCycleSeconds: Float?,
    val motionTransferSeconds: Float?,
    val utilizationPercent: Float?,
    val oeePercent: Float?,
    val switchAction: InspectorSwitch = InspectorSwitch.NONE,
    val diagnosis: String? = null
)

class MachineInspectorPanel(
    private val uiSkin: Skin,
    private val onClose: () -> Unit = {}
) : Table() {

    var isOpen: Boolean = false
        private set

    private var provider: (() -> InspectorSnapshot?)? = null
    private var switchHandler: () -> Unit = {}
    private var shownSwitch: InspectorSwitch? = null
    private var refreshTimer = 0f

    private val titleLabel = Label("", uiSkin, "title")
    private val badgeLabel = Label("", uiSkin, "badge-gray")
    private val coordValue = Label("", uiSkin)
    private val standardValue = Label("", uiSkin)
    private val actualValue = Label("", uiSkin)
    private val motionValue = Label("", uiSkin)
    private val utilizationValue = Label("", uiSkin)
    private val oeeValue = Label("", uiSkin)
    private val diagnosisLabel = Label("", uiSkin)
    private val switchButton = TextButton("", uiSkin)
    private val closeButton = TextButton("CLOSE", uiSkin)
    private val body = Table()
    private val footer = Table()
    private val diagnosisCell: com.badlogic.gdx.scenes.scene2d.ui.Cell<Label>

    init {
        background = uiSkin.get("panel", Drawable::class.java)
        touchable = Touchable.enabled
        isVisible = false
        addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        })

        titleLabel.setEllipsis(true)
        badgeLabel.setAlignment(Align.center)
        diagnosisLabel.setWrap(true)
        diagnosisLabel.setAlignment(Align.topLeft)

        val header = Table()
        header.add(titleLabel).expandX().fillX().minWidth(0f).padRight(12f)
        header.add(badgeLabel)

        addMetric("Grid Coordinate", coordValue)
        addMetric("Standard Cycle Time", standardValue)
        addMetric("Actual Cycle Time", actualValue)
        addMetric("Motion Transfer Time", motionValue)
        addMetric("Utilization Rate", utilizationValue)
        addMetric("OEE Score", oeeValue)
        body.add(Label("Diagnosis", uiSkin, "title")).colspan(2).left().padTop(12f).row()
        diagnosisCell = body.add(diagnosisLabel).colspan(2).left()

        val scroll = ScrollPane(body, uiSkin)
        scroll.setScrollingDisabled(true, false)
        scroll.setOverscroll(false, false)

        add(header).growX().padBottom(10f).row()
        add(scroll).grow().minHeight(0f).row()
        add(footer).growX().padTop(10f)

        switchButton.addListener(onChange {
            switchHandler()
            refresh()
        })
        closeButton.addListener(onChange { hide() })
    }

    fun show(provider: () -> InspectorSnapshot?, onSwitch: () -> Unit = {}) {
        this.provider = provider
        switchHandler = onSwitch
        shownSwitch = null
        refreshTimer = 0f
        isOpen = true
        clearActions()
        if (!refresh()) return
        isVisible = true
        toFront()
        relayout()
        val targetX = x
        setPosition(targetX, -height)
        addAction(Actions.moveTo(targetX, BOTTOM_MARGIN, SLIDE_SECONDS, Interpolation.pow2Out))
    }

    fun hide() {
        if (!isOpen) return
        isOpen = false
        provider = null
        switchHandler = {}
        clearActions()
        addAction(
            Actions.sequence(
                Actions.moveTo(x, -height, SLIDE_SECONDS, Interpolation.pow2In),
                Actions.visible(false)
            )
        )
        onClose()
    }

    override fun act(delta: Float) {
        super.act(delta)
        if (!isOpen) return
        refreshTimer += delta
        if (refreshTimer >= REFRESH_SECONDS) {
            refreshTimer = 0f
            if (refresh() && !hasActions()) relayout()
        }
    }

    private fun refresh(): Boolean {
        val source = provider ?: return false
        val data = source()
        if (data == null) {
            hide()
            return false
        }
        titleLabel.setText(data.machineName)
        badgeLabel.setStyle(uiSkin.get(data.status.styleName, Label.LabelStyle::class.java))
        badgeLabel.setText(data.status.name)
        coordValue.setText("(${data.coord.x}, ${data.coord.z})")
        standardValue.setText(seconds(data.standardCycleSeconds))
        actualValue.setText(actualCycle(data))
        motionValue.setText(seconds(data.motionTransferSeconds))
        utilizationValue.setText(percent(data.utilizationPercent))
        oeeValue.setText(percent(data.oeePercent))
        diagnosisLabel.setText(data.diagnosis ?: diagnose(data))
        updateFooter(data.switchAction)
        return true
    }

    private fun updateFooter(action: InspectorSwitch) {
        if (action == shownSwitch) return
        shownSwitch = action
        footer.clearChildren()
        if (action != InspectorSwitch.NONE) {
            switchButton.setText(action.caption)
            footer.add(switchButton).height(BUTTON_HEIGHT).growX().padRight(10f)
        }
        footer.add(closeButton).height(BUTTON_HEIGHT).growX()
    }

    private fun relayout() {
        val host = stage ?: return
        val panelWidth = minOf(host.width * 0.94f, MAX_WIDTH)
        diagnosisCell.width(maxOf(panelWidth - 48f, 100f))
        diagnosisLabel.invalidateHierarchy()
        setWidth(panelWidth)
        validate()
        val maxHeight = maxOf(host.height - BOTTOM_MARGIN * 2f, 100f)
        setHeight(minOf(prefHeight, maxHeight))
        invalidate()
        setPosition((host.width - panelWidth) / 2f, BOTTOM_MARGIN)
    }

    private fun addMetric(caption: String, value: Label) {
        value.setAlignment(Align.right)
        value.setEllipsis(true)
        body.add(Label(caption, uiSkin, "muted")).left().padRight(16f).padBottom(4f)
        body.add(value).expandX().fillX().minWidth(0f).padBottom(4f).row()
    }

    private fun seconds(value: Float?): String =
        if (value == null) "N/A" else String.format(Locale.US, "%.2f s", value)

    private fun percent(value: Float?): String =
        if (value == null) "N/A" else String.format(Locale.US, "%.1f%%", value)

    private fun actualCycle(data: InspectorSnapshot): String {
        val standard = data.standardCycleSeconds
        val actual = data.actualCycleSeconds
        if (standard == null || actual == null || standard <= 0f) return seconds(actual)
        val deviation = (actual - standard) / standard * 100f
        return String.format(Locale.US, "%.2f s (%+.1f%%)", actual, deviation)
    }

    private fun diagnose(data: InspectorSnapshot): String {
        val measured = "Utilization ${percent(data.utilizationPercent)}, OEE ${percent(data.oeePercent)}."
        val reason = when (data.status) {
            InspectorStatus.BALANCED_GREEN ->
                "Balanced: input supply, processing and output flow are keeping pace."
            InspectorStatus.STARVED_YELLOW ->
                "Starved: waiting for input. Check upstream supply, conveyor direction and feeder capacity."
            InspectorStatus.BOTTLENECK_RED ->
                "Bottleneck: this station limits line flow or its output is blocked. " +
                    "Add parallel capacity or clear the downstream path."
            InspectorStatus.NO_POWER_GRAY ->
                "No power: consumption cannot be met. Add generation or reduce load."
        }
        return "$reason $measured"
    }

    private fun onChange(action: () -> Unit): ChangeListener = object : ChangeListener() {
        override fun changed(event: ChangeListener.ChangeEvent?, actor: Actor?) {
            action()
        }
    }

    private companion object {
        const val MAX_WIDTH = 760f
        const val BOTTOM_MARGIN = 110f
        const val BUTTON_HEIGHT = 76f
        const val SLIDE_SECONDS = 0.22f
        const val REFRESH_SECONDS = 0.25f
    }
}
