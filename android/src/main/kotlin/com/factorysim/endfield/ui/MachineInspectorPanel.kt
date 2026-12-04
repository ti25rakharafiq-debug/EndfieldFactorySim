package com.factorysim.endfield.ui

import com.badlogic.gdx.math.Interpolation
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Image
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

enum class InspectorStatus(val styleName: String, val label: String) {
    BALANCED_GREEN("badge-green", "Seimbang"),
    STARVED_YELLOW("badge-yellow", "Kekurangan Bahan"),
    BOTTLENECK_RED("badge-red", "Bottleneck"),
    NO_POWER_GRAY("badge-gray", "Tanpa Daya")
}

enum class InspectorSwitch(val caption: String) {
    NONE(""),
    RECIPE("Ganti Resep"),
    RAW_MATERIAL("Ganti Bahan")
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

/** Liquid Glass bottom sheet with the Industrial Engineering metrics of one machine or belt. */
class MachineInspectorPanel(
    private val uiSkin: Skin,
    private val onClose: () -> Unit = {}
) : Table() {

    var isOpen: Boolean = false
        private set

    private var provider: (() -> InspectorSnapshot?)? = null
    private var switchHandler: () -> Unit = {}
    private var shownSwitch: InspectorSwitch? = null
    private var shownStatus: InspectorStatus? = null
    private var refreshTimer = 0f

    private val titleLabel = Label("", uiSkin, "title")
    private val badgeLabel = Label("", uiSkin, "badge-gray")
    private val coordValue = Label("", uiSkin, "small")
    private val standardValue = Label("", uiSkin, "small")
    private val actualValue = Label("", uiSkin, "small")
    private val motionValue = Label("", uiSkin, "small")
    private val utilizationValue = Label("", uiSkin, "small")
    private val oeeValue = Label("", uiSkin, "small")
    private val diagnosisLabel = Label("", uiSkin, "small")
    private val switchButton = TextButton("", uiSkin, "pill-lavender")
    private val closeButton = TextButton("Tutup", uiSkin, "pill-coral")
    private val body = Table()
    private val footer = Table()
    private val diagnosisCell: Cell<Label>

    init {
        background = uiSkin.get("panel-strong", Drawable::class.java)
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
        header.add(badgeLabel).height(36f)

        addMetric("Koordinat Kotak", coordValue)
        addMetric("Standard Cycle", standardValue)
        addMetric("Actual Cycle", actualValue)
        addMetric("Motion Transfer Time", motionValue)
        addMetric("Utilization", utilizationValue)
        addMetric("OEE", oeeValue)
        body.add(Label("Diagnosis", uiSkin, "default")).colspan(2).left().padTop(10f).padBottom(2f).row()
        diagnosisCell = body.add(diagnosisLabel).colspan(2).left()

        val scroll = ScrollPane(body, uiSkin)
        scroll.setScrollingDisabled(true, false)
        scroll.setOverscroll(false, false)

        val divider = uiSkin.get("divider", Drawable::class.java)

        add(header).growX().padBottom(8f).row()
        add(Image(divider)).growX().height(2f).padBottom(8f).row()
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
        shownStatus = null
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
        if (shownStatus != data.status) {
            shownStatus = data.status
            badgeLabel.setStyle(uiSkin.get(data.status.styleName, Label.LabelStyle::class.java))
        }
        badgeLabel.setText(data.status.label)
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
            footer.add(switchButton).height(BUTTON_HEIGHT).growX().padRight(6f)
        }
        footer.add(closeButton).height(BUTTON_HEIGHT).growX()
    }

    private fun relayout() {
        val host = stage ?: return
        val panelWidth = minOf(host.width * 0.94f, MAX_WIDTH)
        diagnosisCell.width(maxOf(panelWidth - 76f, 100f))
        diagnosisLabel.invalidateHierarchy()
        setWidth(panelWidth)
        validate()
        val maxHeight = maxOf(host.height - 120f, 100f)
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
                "Seimbang: pasokan, proses, dan keluaran berjalan selaras."
            InspectorStatus.STARVED_YELLOW ->
                "Kekurangan bahan: periksa jalur masuk, arah konveyor, dan pasokan hulu."
            InspectorStatus.BOTTLENECK_RED ->
                "Bottleneck: stasiun ini menahan aliran atau keluarannya tersumbat. " +
                    "Tambah mesin paralel atau bersihkan jalur berikutnya."
            InspectorStatus.NO_POWER_GRAY ->
                "Tanpa daya: sambungkan ke jaringan listrik atau tambah pembangkit."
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
        const val BOTTOM_MARGIN = 8f
        const val BUTTON_HEIGHT = 64f
        const val SLIDE_SECONDS = 0.22f
        const val REFRESH_SECONDS = 0.25f
    }
}
