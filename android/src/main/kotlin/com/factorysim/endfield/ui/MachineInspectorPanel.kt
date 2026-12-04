package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.math.Interpolation
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.Align
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.WorkerAssignment
import com.factorysim.endfield.core.WorkerType
import com.factorysim.endfield.world.GridCoord
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
    val diagnosis: String? = null,
    val wasteStored: Float? = null,
    val defectPercent: Float? = null,
    val hasWorker: Boolean? = null
)

/**
 * Unified tactical inspector: IE metrics, worker switcher + stamina/uptime, manual repair,
 * recipe switch, rotate and delete in one dark-slate drawer (right drawer in landscape, bottom sheet in portrait).
 */
class MachineInspectorPanel(
    private val uiSkin: Skin,
    private val onClose: () -> Unit = {}
) : Table() {

    var isOpen: Boolean = false
        private set

    var topMargin: Float = 0f
    var sideMargin: Float = 8f
    var bottomMargin: Float = 8f

    var onToggleWorker: (GridCoord) -> Unit = {}
    var onRepair: (GridCoord) -> Unit = {}
    var onRotate: (GridCoord) -> Unit = {}
    var onDelete: (GridCoord) -> Unit = {}

    private val font: BitmapFont = TacticalArt.fontSmall(uiSkin)
    private val titleFont: BitmapFont = TacticalArt.fontBody(uiSkin)
    private val lh: Float get() = font.lineHeight
    private val btnH: Float get() = max(40f, lh * 1.9f)
    private val meterH: Float get() = max(24f, lh * 1.3f)
    private val iconSize: Float get() = max(18f, lh * 1.0f)
    private val white = TacticalArt.whiteRegion(uiSkin)

    private var provider: (() -> InspectorSnapshot?)? = null
    private var switchHandler: () -> Unit = {}
    private var currentCoord: GridCoord? = null
    private var shownSwitch: InspectorSwitch? = null
    private var shownStatus: InspectorStatus? = null
    private var shownHasWorker: Boolean? = null
    private var shownContentWidth = 0f
    private var contentWidth = 300f
    private var landscape = true
    private var targetX = 0f
    private var targetY = 0f
    private var refreshTimer = 0f
    private var deleteArmed = false
    private var deleteTimer = 0f

    private val badgeStyles = HashMap<InspectorStatus, Label.LabelStyle>()

    private val titleLabel = Label("", Label.LabelStyle(titleFont, Color(TacticalArt.TEXT)))
    private val coordLabel = Label("", Label.LabelStyle(font, Color(TacticalArt.MUTED)))
    private val badgeLabel = Label("", Label.LabelStyle(font, Color(TacticalArt.GRAY)))
    private val standardValue = valueLabel()
    private val actualValue = valueLabel()
    private val motionValue = valueLabel()
    private val wasteValue = valueLabel()
    private val defectValue = valueLabel()
    private val utilMeter = TacticalMeter(uiSkin, font)
    private val oeeMeter = TacticalMeter(uiSkin, font)
    private val workerMeter = TacticalMeter(uiSkin, font)
    private val workerState = Label("", Label.LabelStyle(font, Color(TacticalArt.EMERALD)))
    private val diagnosisLabel = Label("", Label.LabelStyle(font, Color(TacticalArt.TEXT)))

    private val closeButton = TacticalButton(uiSkin, "close", null, TacTone.NEUTRAL, iconSize) { hide() }
    private val humanButton = TacticalButton(uiSkin, "user", "Operator Manusia", TacTone.NEUTRAL, iconSize) { switchWorker(true) }
    private val robotButton = TacticalButton(uiSkin, "robot", "Lengan Robotik", TacTone.NEUTRAL, iconSize) { switchWorker(false) }
    private val repairButton = TacticalButton(uiSkin, "wrench", "Perbaiki Manual", TacTone.NEUTRAL, iconSize) { repairNow() }
    private val recipeButton = TacticalButton(uiSkin, "gear", "Ganti Resep", TacTone.CYAN, iconSize) {
        switchHandler()
        refresh()
    }
    private val rotateButton = TacticalButton(uiSkin, "rotate", "Putar", TacTone.AMBER, iconSize) {
        currentCoord?.let { onRotate(it) }
        refresh()
    }
    private val deleteButton = TacticalButton(uiSkin, "trash", "Hapus", TacTone.RED, iconSize) { deletePressed() }

    private val body = Table()
    private val footer = Table()
    private val scroll = ScrollPane(body, ScrollPane.ScrollPaneStyle())

    init {
        touchable = Touchable.enabled
        isVisible = false
        addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
            override fun scrolled(event: InputEvent?, x: Float, y: Float, amountX: Float, amountY: Float): Boolean = true
        })
        titleLabel.setEllipsis(true)
        coordLabel.setEllipsis(true)
        badgeLabel.setAlignment(Align.center)
        badgeLabel.style = badgeStyle(InspectorStatus.NO_POWER_GRAY)
        diagnosisLabel.setWrap(true)
        diagnosisLabel.setAlignment(Align.topLeft)
        workerState.setWrap(true)
        scroll.setScrollingDisabled(true, false)
        scroll.setOverscroll(false, false)

        val gap = lh * 0.4f
        val titleBlock = Table()
        titleBlock.add(titleLabel).left().growX().minWidth(0f).row()
        titleBlock.add(coordLabel).left().growX().minWidth(0f)
        val header = Table()
        header.add(titleBlock).expandX().fillX().minWidth(0f).padRight(gap)
        header.add(badgeLabel).padRight(gap)
        header.add(closeButton).size(btnH * 0.9f)

        val divider = Image(white)
        divider.color = Color(TacticalArt.EDGE)

        add(header).growX().padBottom(gap).row()
        add(divider).growX().height(1f).padBottom(gap).row()
        add(scroll).grow().minHeight(0f).row()
        add(footer).growX().padTop(gap)
    }

    // ================================================================ public API

    fun show(provider: () -> InspectorSnapshot?, onSwitch: () -> Unit = {}) {
        this.provider = provider
        switchHandler = onSwitch
        shownSwitch = null
        shownStatus = null
        shownHasWorker = null
        deleteArmed = false
        deleteButton.setText("Hapus")
        refreshTimer = 0f
        isOpen = true
        clearActions()
        if (!refresh()) return
        isVisible = true
        toFront()
        relayout()
        val host = stage ?: return
        if (landscape) setPosition(host.width + 4f, targetY) else setPosition(targetX, -height)
        addAction(Actions.moveTo(targetX, targetY, SLIDE_SECONDS, Interpolation.pow2Out))
    }

    fun hide() {
        if (!isOpen) return
        isOpen = false
        provider = null
        switchHandler = {}
        clearActions()
        val host = stage
        val offX = if (landscape) (host?.width ?: (x + width)) + 4f else x
        val offY = if (landscape) y else -height
        addAction(
            Actions.sequence(
                Actions.moveTo(offX, offY, SLIDE_SECONDS, Interpolation.pow2In),
                Actions.visible(false)
            )
        )
        onClose()
    }

    fun reflow() {
        if (isOpen && !hasActions()) relayout()
    }

    override fun act(delta: Float) {
        super.act(delta)
        if (!isOpen) return
        if (deleteArmed) {
            deleteTimer -= delta
            if (deleteTimer <= 0f) {
                deleteArmed = false
                deleteButton.setText("Hapus")
            }
        }
        refreshTimer += delta
        if (refreshTimer >= REFRESH_SECONDS) {
            refreshTimer = 0f
            if (refresh() && !hasActions()) relayout()
        }
    }

    // ================================================================ building blocks

    private fun valueLabel(): Label {
        val l = Label("", Label.LabelStyle(font, Color(TacticalArt.TEXT)))
        l.setAlignment(Align.right)
        return l
    }

    private fun statusColor(s: InspectorStatus): Color = when (s) {
        InspectorStatus.BALANCED_GREEN -> TacticalArt.EMERALD
        InspectorStatus.STARVED_YELLOW -> TacticalArt.AMBER
        InspectorStatus.BOTTLENECK_RED -> TacticalArt.RED
        InspectorStatus.NO_POWER_GRAY -> TacticalArt.GRAY
    }

    private fun badgeStyle(s: InspectorStatus): Label.LabelStyle = badgeStyles.getOrPut(s) {
        val c = statusColor(s)
        val bg = TacticalArt.slate(uiSkin, Color(c.r * 0.22f, c.g * 0.22f, c.b * 0.22f, 0.95f), c, null, TacEdge.NONE, 5)
        bg.leftWidth = lh * 0.6f
        bg.rightWidth = lh * 0.6f
        bg.topHeight = lh * 0.2f
        bg.bottomHeight = lh * 0.2f
        val style = Label.LabelStyle(font, Color(c))
        style.background = bg
        style
    }

    private fun sectionHeader(text: String, color: Color): Table {
        val t = Table()
        t.add(Label(text, Label.LabelStyle(font, Color(color)))).left().padRight(lh * 0.5f)
        val line = Image(white)
        line.color = Color(TacticalArt.EDGE)
        t.add(line).growX().height(1f)
        return t
    }

    private fun metricRow(caption: String, value: Label): Table {
        val row = Table()
        row.add(Label(caption, Label.LabelStyle(font, Color(TacticalArt.MUTED)))).left().expandX().fillX().minWidth(0f)
        row.add(value).right().padLeft(lh * 0.5f)
        return row
    }

    private fun buildBody(hasWorker: Boolean) {
        shownHasWorker = hasWorker
        shownContentWidth = contentWidth
        body.clearChildren()
        val w = contentWidth
        val gap = lh * 0.35f
        body.add(sectionHeader("METRIK IE", TacticalArt.AMBER)).width(w).padBottom(gap).row()
        body.add(metricRow("Standard Cycle", standardValue)).width(w).padBottom(gap * 0.6f).row()
        body.add(metricRow("Actual Cycle", actualValue)).width(w).padBottom(gap * 0.6f).row()
        body.add(metricRow("Motion Transfer", motionValue)).width(w).padBottom(gap).row()
        body.add(utilMeter).width(w).height(meterH).padBottom(gap * 0.6f).row()
        body.add(oeeMeter).width(w).height(meterH).padBottom(gap).row()
        body.add(metricRow("Waste Stored", wasteValue)).width(w).padBottom(gap * 0.6f).row()
        body.add(metricRow("Defect Six Sigma", defectValue)).width(w).padBottom(gap).row()
        if (hasWorker) {
            body.add(sectionHeader("PEKERJA", TacticalArt.CYAN)).width(w).padBottom(gap).row()
            val seg = Table()
            seg.add(humanButton).growX().uniformX().height(btnH).padRight(gap * 0.6f)
            seg.add(robotButton).growX().uniformX().height(btnH)
            body.add(seg).width(w).padBottom(gap).row()
            body.add(workerMeter).width(w).height(meterH).padBottom(gap * 0.6f).row()
            body.add(workerState).width(w).left().padBottom(gap).row()
            body.add(repairButton).width(w).height(btnH).padBottom(gap).row()
        }
        body.add(sectionHeader("DIAGNOSIS", TacticalArt.EMERALD)).width(w).padBottom(gap).row()
        body.add(diagnosisLabel).width(w).left()
    }

    private fun updateFooter(action: InspectorSwitch) {
        if (action == shownSwitch) return
        shownSwitch = action
        footer.clearChildren()
        val gap = lh * 0.4f
        if (action != InspectorSwitch.NONE) {
            recipeButton.setText(action.caption)
            footer.add(recipeButton).growX().uniformX().height(btnH).padRight(gap)
        }
        footer.add(rotateButton).growX().uniformX().height(btnH).padRight(gap)
        footer.add(deleteButton).growX().uniformX().height(btnH)
    }

    // ================================================================ actions

    private fun switchWorker(wantHuman: Boolean) {
        val coord = currentCoord ?: return
        val currentHuman = (V3RuntimeState.workers[coord] ?: WorkerAssignment()).type == WorkerType.HUMAN
        if (currentHuman != wantHuman) onToggleWorker(coord)
        refresh()
    }

    private fun repairNow() {
        val coord = currentCoord ?: return
        onRepair(coord)
        refresh()
    }

    private fun deletePressed() {
        val coord = currentCoord ?: return
        if (!deleteArmed) {
            deleteArmed = true
            deleteTimer = 3f
            deleteButton.setText("Yakin Hapus?")
            return
        }
        deleteArmed = false
        deleteButton.setText("Hapus")
        onDelete(coord)
        hide()
    }

    // ================================================================ refresh

    private fun refresh(): Boolean {
        val source = provider ?: return false
        val data = source()
        if (data == null) {
            hide()
            return false
        }
        val coord = data.coord
        if (currentCoord != coord) {
            deleteArmed = false
            deleteButton.setText("Hapus")
        }
        currentCoord = coord
        val hasWorker = data.hasWorker ?: (V3RuntimeState.workers[coord] != null)
        if (shownHasWorker != hasWorker || abs(shownContentWidth - contentWidth) > 0.5f) buildBody(hasWorker)

        titleLabel.setText(data.machineName)
        coordLabel.setText("Petak (${coord.x}, ${coord.z})")
        if (shownStatus != data.status) {
            shownStatus = data.status
            badgeLabel.style = badgeStyle(data.status)
        }
        badgeLabel.setText(data.status.label)

        standardValue.setText(seconds(data.standardCycleSeconds))
        actualValue.setText(actualCycle(data))
        motionValue.setText(seconds(data.motionTransferSeconds))
        wasteValue.setText(if (data.wasteStored == null) "N/A" else String.format(Locale.US, "%.1f unit", data.wasteStored))
        defectValue.setText(defectText(data.defectPercent))

        val util = data.utilizationPercent
        utilMeter.text = "Utilization ${percent(util)}"
        utilMeter.fraction = if (util != null) util / 100f else -1f
        utilMeter.fillColor.set(TacticalArt.CYAN)

        val oee = data.oeePercent
        oeeMeter.text = "OEE ${percent(oee)}"
        oeeMeter.fraction = if (oee != null) oee / 100f else -1f
        oeeMeter.fillColor.set(
            if (oee == null) TacticalArt.GRAY
            else if (oee >= 85f) TacticalArt.EMERALD
            else if (oee >= 60f) TacticalArt.AMBER
            else TacticalArt.RED
        )

        diagnosisLabel.setText(data.diagnosis ?: diagnose(data))
        if (hasWorker) refreshWorker(coord)
        updateFooter(data.switchAction)
        return true
    }

    private val stateStyles = HashMap<Color, Label.LabelStyle>()
    private fun stateStyle(c: Color): Label.LabelStyle = stateStyles.getOrPut(c) {
        Label.LabelStyle(font, Color(c))
    }

    private fun refreshWorker(coord: GridCoord) {
        val worker = V3RuntimeState.workers[coord] ?: WorkerAssignment()
        val andon = V3RuntimeState.andonByCoord[coord]
        val broken = worker.isBroken || andon == AndonState.BROKEN_RED
        val human = worker.type == WorkerType.HUMAN
        val pct = worker.staminaPercent.coerceIn(0f, 100f)
        val tired = V3RuntimeState.gameMode != GameMode.EASY && worker.staminaPercent < 30f

        humanButton.setTone(if (human) TacTone.CYAN else TacTone.NEUTRAL)
        robotButton.setTone(if (human) TacTone.NEUTRAL else TacTone.AMBER)

        workerMeter.text = (if (human) "Stamina " else "Uptime ") + "${pct.roundToInt()}%"
        workerMeter.fraction = pct / 100f
        workerMeter.fillColor.set(
            if (pct >= 50f) TacticalArt.EMERALD
            else if (pct >= 30f) TacticalArt.AMBER
            else TacticalArt.RED
        )

        val stateText: String
        val stateColor: Color
        if (broken && worker.repairRemainingSec > 0f) {
            stateText = "Rusak, perbaikan ${ceil(worker.repairRemainingSec).toInt()} dtk"
            stateColor = TacticalArt.RED
        } else if (broken) {
            stateText = "Mesin rusak"
            stateColor = TacticalArt.RED
        } else if (andon == AndonState.NO_POWER_GRAY) {
            stateText = "Tanpa listrik"
            stateColor = TacticalArt.AMBER
        } else if (tired) {
            stateText = if (human) "Lelah, siklus +20%" else "Performa turun, siklus +20%"
            stateColor = TacticalArt.AMBER
        } else if (andon == AndonState.WARNING_YELLOW) {
            stateText = "Peringatan"
            stateColor = TacticalArt.AMBER
        } else {
            stateText = "Normal"
            stateColor = TacticalArt.EMERALD
        }
        workerState.style = stateStyle(stateColor)
        workerState.setText(stateText)

        repairButton.setText(
            if (broken && worker.repairRemainingSec > 0f) "Perbaikan ${ceil(worker.repairRemainingSec).toInt()} dtk"
            else "Perbaiki Manual"
        )
        repairButton.setTone(if (broken) TacTone.RED else TacTone.NEUTRAL)
        repairButton.clickable = broken
        repairButton.setDimmed(!broken)
    }

    // ================================================================ layout

    private fun relayout() {
        val host = stage ?: return
        landscape = host.width >= host.height
        val panelW = if (landscape) {
            min(host.width * 0.46f, max(lh * 19f, min(host.width * 0.30f, 560f)))
        } else {
            min(host.width * 0.94f, 760f)
        }
        val edgePad = lh * 0.6f
        val accentPad = 6f
        val padLeft = edgePad + if (landscape) accentPad else 0f
        val padTop = edgePad + if (landscape) 0f else accentPad
        background = TacticalArt.slate(
            uiSkin,
            TacticalArt.PANEL_SOLID,
            TacticalArt.EDGE,
            TacticalArt.AMBER,
            if (landscape) TacEdge.LEFT else TacEdge.TOP,
            10
        )
        pad(padTop, padLeft, edgePad, edgePad)
        contentWidth = max(panelW - padLeft - edgePad - 4f, 120f)
        val builtWorker = shownHasWorker
        if (builtWorker != null && abs(shownContentWidth - contentWidth) > 0.5f) buildBody(builtWorker)
        setWidth(panelW)
        invalidateHierarchy()
        validate()
        val maxH = if (landscape) host.height - topMargin - bottomMargin - lh * 0.4f else host.height * 0.62f
        setHeight(min(prefHeight, max(maxH, 120f)))
        invalidate()
        validate()
        if (landscape) {
            targetX = host.width - panelW - sideMargin
            targetY = host.height - topMargin - height
            if (targetY < bottomMargin) targetY = bottomMargin
        } else {
            targetX = (host.width - panelW) / 2f
            targetY = bottomMargin
        }
        setPosition(targetX, targetY)
    }

    // ================================================================ formatting + diagnosis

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

    /** Short-term sigma level (with the conventional 1.5 sigma shift) from a defect rate in percent. */
    private fun sigmaLevel(defectPercent: Float): Float? {
        val p = defectPercent / 100.0
        if (p <= 0.0 || p >= 1.0) return null
        val q = if (p > 0.5) 1.0 - p else p
        val t = sqrt(-2.0 * ln(q))
        val z = t - (2.515517 + 0.802853 * t + 0.010328 * t * t) /
            (1.0 + 1.432788 * t + 0.189269 * t * t + 0.001308 * t * t * t)
        val signed = if (p > 0.5) -z else z
        return (signed + 1.5).toFloat()
    }

    private fun defectText(defect: Float?): String {
        if (defect == null) return "N/A"
        val sigma = sigmaLevel(defect)
        val base = String.format(Locale.US, "%.2f%%", defect)
        return if (sigma == null) "$base (>6 sigma)" else String.format(Locale.US, "%s (%.1f sigma)", base, sigma)
    }

    private fun diagnose(data: InspectorSnapshot): String {
        val measured = "Utilization ${percent(data.utilizationPercent)}, OEE ${percent(data.oeePercent)}."
        val reason = when (data.status) {
            InspectorStatus.BALANCED_GREEN -> "Seimbang: pasokan, proses, dan keluaran berjalan selaras."
            InspectorStatus.STARVED_YELLOW -> "Kekurangan bahan: periksa jalur masuk, arah konveyor, dan pasokan hulu."
            InspectorStatus.BOTTLENECK_RED -> "Bottleneck: stasiun ini menahan aliran atau keluarannya tersumbat. " +
                "Tambah mesin paralel atau bersihkan jalur berikutnya."
            InspectorStatus.NO_POWER_GRAY -> "Tanpa daya: sambungkan ke jaringan listrik atau tambah pembangkit."
        }
        return "$reason $measured"
    }

    private companion object {
        const val SLIDE_SECONDS = 0.22f
        const val REFRESH_SECONDS = 0.25f
    }
}
