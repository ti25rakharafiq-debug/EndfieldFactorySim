package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.NinePatch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.factorysim.endfield.core.AndonState
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.UiThemeState
import com.factorysim.endfield.core.V3RuntimeState
import com.factorysim.endfield.core.WorkerAssignment
import com.factorysim.endfield.core.WorkerType
import com.factorysim.endfield.world.FactoryTemplateId
import com.factorysim.endfield.world.GridCoord
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class V3ControlOverlay(private val uiSkin: Skin, private val hostStage: Stage) : Group() {

    var onModeChanged: (GameMode) -> Unit = {}
    var onSaveRequested: () -> Unit = {}
    var onResetConfirmed: () -> Unit = {}
    var onTemplateSelected: (FactoryTemplateId, Boolean) -> Unit = { _, _ -> }
    var onToggleHeatmap: (Boolean) -> Unit = {}
    var onOpenAnalytics: () -> Unit = {}
    var onToggleWorkerType: (GridCoord) -> Unit = {}
    var onRepairMachine: (GridCoord) -> Unit = {}

    private enum class Tone { NEUTRAL, ACTIVE, ACCENT, DANGER }
    private enum class ModalKind { NONE, RESET, TEMPLATE }

    private val font: BitmapFont = resolveFont()
    private val lh: Float get() = font.lineHeight

    var topInset: Float = font.lineHeight * 3f
    var sideInset: Float = font.lineHeight * 0.5f

    val isModalOpen: Boolean get() = modalKind != ModalKind.NONE

    private val mainBar = Table()
    private val toggleRow = Table()
    private val workerBar = Table()
    private val toneStyles = HashMap<Tone, TextButton.TextButtonStyle>()

    private lateinit var modeButton: TextButton
    private lateinit var heatmapButton: TextButton
    private lateinit var analyticsButton: TextButton
    private lateinit var sfxButton: TextButton
    private lateinit var bgmButton: TextButton
    private lateinit var swapButton: TextButton
    private lateinit var repairButton: TextButton
    private lateinit var workerTitle: Label
    private lateinit var workerMeter: Label
    private lateinit var workerState: Label
    private lateinit var goodStyle: Label.LabelStyle
    private lateinit var warnStyle: Label.LabelStyle
    private lateinit var badStyle: Label.LabelStyle

    private var selectedCoord: GridCoord? = null
    private var modalLayer: Table? = null
    private var modalKind = ModalKind.NONE
    private var toast: Table? = null
    private var builtDark = UiThemeState.isDarkTheme
    private var toggleRowAdvanced: Boolean? = null
    private var refreshTimer = 0f
    private var lastStageWidth = 0f
    private var lastStageHeight = 0f

    init {
        touchable = Touchable.childrenOnly
        mainBar.isTransform = true
        workerBar.isTransform = true
        mainBar.touchable = Touchable.enabled
        workerBar.touchable = Touchable.enabled
        mainBar.addListener(inputBlocker())
        workerBar.addListener(inputBlocker())
        workerBar.isVisible = false
        addActor(mainBar)
        addActor(workerBar)
        rebuild()
    }

    fun updateSelectedTile(coord: GridCoord?, isOccupied: Boolean) {
        selectedCoord = if (isOccupied) coord else null
        workerBar.isVisible = selectedCoord != null
        refreshNow()
    }

    fun showToast(message: String) {
        toast?.remove()
        val box = Table()
        box.touchable = Touchable.disabled
        box.setBackground(dialogDrawable())
        val label = Label(message, textStyle(primaryTextColor()))
        label.setWrap(true)
        label.setAlignment(Align.center)
        val textWidth = min(hostStage.width * 0.82f, lh * 20f)
        box.add(label).width(textWidth).pad(lh * 0.5f, lh * 0.8f, lh * 0.5f, lh * 0.8f)
        box.pack()
        box.setPosition((hostStage.width - box.width) / 2f, hostStage.height * 0.22f)
        box.color.a = 0f
        box.addAction(
            Actions.sequence(
                Actions.fadeIn(0.15f),
                Actions.delay(2.2f),
                Actions.fadeOut(0.3f),
                Actions.removeActor()
            )
        )
        hostStage.addActor(box)
        toast = box
    }

    override fun act(delta: Float) {
        super.act(delta)
        val stageWidth = hostStage.width
        val stageHeight = hostStage.height
        val themeChanged = builtDark != UiThemeState.isDarkTheme
        val resized = stageWidth != lastStageWidth || stageHeight != lastStageHeight
        if (themeChanged) rebuild()
        refreshTimer += delta
        if (resized || refreshTimer >= 0.2f) {
            refreshTimer = 0f
            refreshNow()
        }
        if (resized || themeChanged) {
            lastStageWidth = stageWidth
            lastStageHeight = stageHeight
            if (modalKind != ModalKind.NONE) openModal(modalKind)
        }
    }

    override fun remove(): Boolean {
        closeModal()
        toast?.remove()
        toast = null
        return super.remove()
    }

    private fun rebuild() {
        builtDark = UiThemeState.isDarkTheme
        toneStyles.clear()
        toggleRowAdvanced = null
        goodStyle = textStyle(if (builtDark) Color(0.50f, 0.90f, 0.65f, 1f) else Color(0.08f, 0.45f, 0.25f, 1f))
        warnStyle = textStyle(if (builtDark) Color(1f, 0.82f, 0.38f, 1f) else Color(0.62f, 0.40f, 0.02f, 1f))
        badStyle = textStyle(if (builtDark) Color(1f, 0.52f, 0.48f, 1f) else Color(0.75f, 0.12f, 0.12f, 1f))
        buildMainBar()
        buildWorkerBar()
        refreshNow()
    }

    private fun buildMainBar() {
        val gap = lh * 0.2f
        mainBar.clearChildren()
        mainBar.setBackground(panelDrawable())
        mainBar.pad(lh * 0.35f)

        modeButton = button("Mode", Tone.ACCENT) { cycleMode() }
        val saveButton = button("Simpan", Tone.ACTIVE) {
            showToast("Menyimpan pabrik...")
            onSaveRequested()
        }
        val resetButton = button("Reset", Tone.DANGER) { openModal(ModalKind.RESET) }
        val templateButton = button("Template", Tone.NEUTRAL) { openModal(ModalKind.TEMPLATE) }

        heatmapButton = button("Heatmap", Tone.NEUTRAL) {
            val enabled = !V3RuntimeState.heatmapEnabled
            V3RuntimeState.heatmapEnabled = enabled
            onToggleHeatmap(enabled)
            refreshNow()
        }
        analyticsButton = button("VSM Grafik", Tone.NEUTRAL) { onOpenAnalytics() }
        sfxButton = button("SFX", Tone.NEUTRAL) {
            V3RuntimeState.audioSfxEnabled = !V3RuntimeState.audioSfxEnabled
            refreshNow()
        }
        bgmButton = button("BGM", Tone.NEUTRAL) {
            V3RuntimeState.audioBgmEnabled = !V3RuntimeState.audioBgmEnabled
            refreshNow()
        }

        val actionRow = Table()
        for (item in listOf(modeButton, saveButton, resetButton, templateButton)) {
            actionRow.add(item).minHeight(lh * 2f).pad(gap)
        }
        mainBar.add(actionRow).right().row()
        mainBar.add(toggleRow).right()
    }

    private fun fillToggleRow(advanced: Boolean) {
        toggleRowAdvanced = advanced
        toggleRow.clearChildren()
        val items = if (advanced) {
            listOf(heatmapButton, analyticsButton, sfxButton, bgmButton)
        } else {
            listOf(sfxButton, bgmButton)
        }
        for (item in items) {
            toggleRow.add(item).minHeight(lh * 2f).pad(lh * 0.2f)
        }
    }

    private fun buildWorkerBar() {
        workerBar.clearChildren()
        workerBar.setBackground(panelDrawable())
        workerBar.pad(lh * 0.5f)

        workerTitle = Label("", textStyle(primaryTextColor()))
        workerMeter = Label("", textStyle(secondaryTextColor()))
        workerState = Label("", goodStyle)
        swapButton = button("Ganti Operator/Robot", Tone.ACCENT) {
            selectedCoord?.let { onToggleWorkerType(it) }
            refreshNow()
        }
        repairButton = button("Perbaiki Mesin", Tone.DANGER) {
            selectedCoord?.let { onRepairMachine(it) }
            refreshNow()
        }

        workerBar.add(workerTitle).colspan(2).left().row()
        workerBar.add(workerMeter).colspan(2).left().row()
        workerBar.add(workerState).colspan(2).left().padBottom(lh * 0.3f).row()
        workerBar.add(swapButton).minHeight(lh * 2f).padRight(lh * 0.3f)
        workerBar.add(repairButton).minHeight(lh * 2f)
    }

    private fun cycleMode() {
        val modes = GameMode.values()
        val next = modes[(V3RuntimeState.gameMode.ordinal + 1) % modes.size]
        V3RuntimeState.gameMode = next
        showToast("Mode ${next.label} aktif")
        onModeChanged(next)
        refreshNow()
    }

    private fun refreshNow() {
        syncToggles()
        refreshWorker()
        layoutBars()
    }

    private fun syncToggles() {
        val mode = V3RuntimeState.gameMode
        val advanced = mode != GameMode.EASY
        if (!advanced && V3RuntimeState.heatmapEnabled) {
            V3RuntimeState.heatmapEnabled = false
            onToggleHeatmap(false)
        }
        if (toggleRowAdvanced != advanced) fillToggleRow(advanced)

        modeButton.setText("Mode: ${mode.label}")
        val modeTone = when (mode) {
            GameMode.EASY -> Tone.ACTIVE
            GameMode.MEDIUM -> Tone.ACCENT
            GameMode.HARDCORE -> Tone.DANGER
        }
        applyTone(modeButton, modeTone)
        syncSwitch(heatmapButton, "Heatmap", V3RuntimeState.heatmapEnabled)
        syncSwitch(sfxButton, "SFX", V3RuntimeState.audioSfxEnabled)
        syncSwitch(bgmButton, "BGM", V3RuntimeState.audioBgmEnabled)
    }

    private fun syncSwitch(target: TextButton, caption: String, enabled: Boolean) {
        target.setText(if (enabled) "$caption: ON" else "$caption: OFF")
        applyTone(target, if (enabled) Tone.ACTIVE else Tone.NEUTRAL)
    }

    private fun refreshWorker() {
        val coord = selectedCoord ?: return
        val worker = V3RuntimeState.workers[coord] ?: WorkerAssignment()
        val andon = V3RuntimeState.andonByCoord[coord]
        val broken = worker.isBroken || andon == AndonState.BROKEN_RED
        val human = worker.type == WorkerType.HUMAN
        val percent = worker.staminaPercent.coerceIn(0f, 100f).roundToInt()
        val tired = V3RuntimeState.gameMode != GameMode.EASY && worker.staminaPercent < 30f

        workerTitle.setText("${worker.type.label} | Petak ${coord.x},${coord.z}")
        workerMeter.setText(if (human) "Stamina: $percent%" else "Status robot: $percent%")

        val stateText: String
        val stateStyle: Label.LabelStyle
        if (broken && worker.repairRemainingSec > 0f) {
            stateText = "Rusak, perbaikan ${ceil(worker.repairRemainingSec).toInt()} dtk"
            stateStyle = badStyle
        } else if (broken) {
            stateText = "Mesin rusak"
            stateStyle = badStyle
        } else if (andon == AndonState.NO_POWER_GRAY) {
            stateText = "Tanpa listrik"
            stateStyle = warnStyle
        } else if (tired) {
            stateText = if (human) "Lelah, siklus +20%" else "Performa turun, siklus +20%"
            stateStyle = warnStyle
        } else if (andon == AndonState.WARNING_YELLOW) {
            stateText = "Peringatan"
            stateStyle = warnStyle
        } else {
            stateText = "Normal"
            stateStyle = goodStyle
        }
        workerState.setText(stateText)
        workerState.setStyle(stateStyle)
        swapButton.setText(if (human) "Ganti ke Robot" else "Ganti ke Operator")
        setEnabled(repairButton, broken)
    }

    private fun layoutBars() {
        val stageWidth = hostStage.width
        val stageHeight = hostStage.height
        val available = max(1f, stageWidth - sideInset * 2f)

        mainBar.pack()
        val mainScale = min(1f, available / max(1f, mainBar.width))
        mainBar.setScale(mainScale)
        val mainX = stageWidth - sideInset - mainBar.width * mainScale
        val mainY = stageHeight - topInset - mainBar.height * mainScale
        mainBar.setPosition(mainX, mainY)

        if (!workerBar.isVisible) return
        workerBar.pack()
        val workerScale = min(1f, available / max(1f, workerBar.width))
        workerBar.setScale(workerScale)
        workerBar.setPosition(
            stageWidth - sideInset - workerBar.width * workerScale,
            mainY - lh * 0.4f - workerBar.height * workerScale
        )
    }

    private fun openModal(kind: ModalKind) {
        closeModal()
        if (kind == ModalKind.NONE) return
        val layer = Table()
        layer.setBackground(scrimDrawable())
        layer.touchable = Touchable.enabled
        layer.addListener(inputBlocker())
        layer.setBounds(0f, 0f, hostStage.width, hostStage.height)

        val dialogWidth = min(hostStage.width * 0.94f, lh * 26f)
        val dialog = if (kind == ModalKind.RESET) {
            buildResetDialog(dialogWidth)
        } else {
            buildTemplateDialog(dialogWidth)
        }
        layer.add(dialog).width(dialogWidth)
        layer.color.a = 0f
        layer.addAction(Actions.fadeIn(0.15f))
        hostStage.addActor(layer)
        modalLayer = layer
        modalKind = kind
    }

    private fun closeModal() {
        modalLayer?.remove()
        modalLayer = null
        modalKind = ModalKind.NONE
    }

    private fun buildResetDialog(dialogWidth: Float): Table {
        val pad = lh * 0.8f
        val inner = dialogWidth - pad * 2f
        val dialog = Table()
        dialog.setBackground(dialogDrawable())
        dialog.pad(pad)

        val title = Label("Konfirmasi Reset", textStyle(badStyle.fontColor))
        title.setAlignment(Align.center)
        val message = Label(
            "Reset Pabrik ke 0? Seluruh bangunan akan dihapus permanen.",
            textStyle(primaryTextColor())
        )
        message.setWrap(true)
        message.setAlignment(Align.center)

        val confirm = button("Ya, Kosongkan Semua", Tone.DANGER) {
            closeModal()
            updateSelectedTile(null, false)
            showToast("Pabrik dikosongkan")
            onResetConfirmed()
        }
        val cancel = button("Batal", Tone.NEUTRAL) { closeModal() }

        dialog.add(title).width(inner).padBottom(lh * 0.5f).row()
        dialog.add(message).width(inner).padBottom(lh).row()
        dialog.add(confirm).width(inner).minHeight(lh * 2.4f).padBottom(lh * 0.6f).row()
        dialog.add(cancel).width(inner).minHeight(lh * 2.4f)
        return dialog
    }

    private fun buildTemplateDialog(dialogWidth: Float): Table {
        val pad = lh * 0.6f
        val cardPad = lh * 0.5f
        val inner = dialogWidth - pad * 2f
        val textWidth = inner - cardPad * 2f
        val dialog = Table()
        dialog.setBackground(dialogDrawable())
        dialog.pad(pad)

        val header = Table()
        header.add(Label("Template Pabrik", textStyle(primaryTextColor()))).expandX().left()
        header.add(button("Tutup", Tone.NEUTRAL) { closeModal() }).minHeight(lh * 2f).right()
        dialog.add(header).width(inner).padBottom(pad).row()

        val list = Table()
        for (template in FactoryTemplateId.values()) {
            val card = Table()
            card.setBackground(cardDrawable())
            card.pad(cardPad)

            val title = Label(template.title, textStyle(primaryTextColor()))
            title.setWrap(true)
            val category = Label(template.category, goodStyle)
            val description = Label(template.description, textStyle(secondaryTextColor()))
            description.setWrap(true)

            val actions = Table()
            val append = button("Tambah ke Grid", Tone.ACTIVE) { chooseTemplate(template, false) }
            val replace = button("Ganti & Muat", Tone.DANGER) { chooseTemplate(template, true) }
            actions.add(append).expandX().fillX().uniformX().minHeight(lh * 2f).padRight(lh * 0.3f)
            actions.add(replace).expandX().fillX().uniformX().minHeight(lh * 2f)

            card.add(title).width(textWidth).left().row()
            card.add(category).left().row()
            card.add(description).width(textWidth).left().padBottom(lh * 0.4f).row()
            card.add(actions).width(textWidth)
            list.add(card).width(inner).padBottom(lh * 0.4f).row()
        }

        val scroll = ScrollPane(list, ScrollPane.ScrollPaneStyle())
        scroll.setScrollingDisabled(true, false)
        scroll.setOverscroll(false, false)
        dialog.add(scroll).width(inner).maxHeight(hostStage.height * 0.68f)
        return dialog
    }

    private fun chooseTemplate(template: FactoryTemplateId, clearFirst: Boolean) {
        closeModal()
        if (clearFirst) updateSelectedTile(null, false)
        showToast("Memuat ${template.title}...")
        onTemplateSelected(template, clearFirst)
    }

    private fun inputBlocker(): InputListener = object : InputListener() {
        override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        override fun scrolled(event: InputEvent?, x: Float, y: Float, amountX: Float, amountY: Float): Boolean = true
    }

    private fun button(text: String, tone: Tone, onClick: () -> Unit): TextButton {
        val result = TextButton(text, styleFor(tone))
        result.pad(lh * 0.3f, lh * 0.6f, lh * 0.3f, lh * 0.6f)
        result.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent?, x: Float, y: Float) {
                result.isChecked = false
                onClick()
            }
        })
        return result
    }

    private fun applyTone(target: TextButton, tone: Tone) {
        val style = styleFor(tone)
        if (target.style !== style) target.setStyle(style)
    }

    private fun setEnabled(target: TextButton, enabled: Boolean) {
        target.touchable = if (enabled) Touchable.enabled else Touchable.disabled
        target.color.a = if (enabled) 1f else 0.45f
    }

    private fun styleFor(tone: Tone): TextButton.TextButtonStyle = toneStyles.getOrPut(tone) {
        val candidates = when (tone) {
            Tone.NEUTRAL -> listOf("default")
            Tone.ACTIVE -> listOf("sage", "pastel-sage")
            Tone.ACCENT -> listOf("sky", "pastel-sky")
            Tone.DANGER -> listOf("coral", "pastel-coral")
        }
        val name = candidates.firstOrNull { uiSkin.has(it, TextButton.TextButtonStyle::class.java) }
        if (name != null) {
            uiSkin.get(name, TextButton.TextButtonStyle::class.java)
        } else {
            fallbackStyle(tone)
        }
    }

    private fun fallbackStyle(tone: Tone): TextButton.TextButtonStyle {
        val dark = builtDark
        val fill = when (tone) {
            Tone.NEUTRAL -> if (dark) Color(0.20f, 0.25f, 0.33f, 0.95f) else Color(0.87f, 0.90f, 0.95f, 0.95f)
            Tone.ACTIVE -> if (dark) Color(0.18f, 0.40f, 0.31f, 0.95f) else Color(0.72f, 0.90f, 0.78f, 0.95f)
            Tone.ACCENT -> if (dark) Color(0.17f, 0.35f, 0.52f, 0.95f) else Color(0.72f, 0.85f, 0.98f, 0.95f)
            Tone.DANGER -> if (dark) Color(0.52f, 0.22f, 0.22f, 0.95f) else Color(1f, 0.77f, 0.73f, 0.95f)
        }
        val edge = if (dark) Color(1f, 1f, 1f, 0.28f) else Color(1f, 1f, 1f, 0.95f)
        val pressed = Color(fill).mul(0.82f, 0.82f, 0.82f, 1f)
        val suffix = "${tone.name}-$dark"
        val up = glassDrawable("up-$suffix", fill, edge, 32, 10)
        val down = glassDrawable("down-$suffix", pressed, edge, 32, 10)
        val style = TextButton.TextButtonStyle(up, down, up, font)
        style.fontColor = primaryTextColor()
        return style
    }

    private fun primaryTextColor(): Color =
        if (builtDark) Color(0.94f, 0.97f, 1f, 1f) else Color(0.10f, 0.14f, 0.21f, 1f)

    private fun secondaryTextColor(): Color =
        if (builtDark) Color(0.70f, 0.77f, 0.86f, 1f) else Color(0.30f, 0.36f, 0.46f, 1f)

    private fun textStyle(color: Color): Label.LabelStyle = Label.LabelStyle(font, Color(color))

    private fun panelDrawable(): Drawable {
        val name = listOf("glass-panel", "panel", "glass").firstOrNull { uiSkin.has(it, Drawable::class.java) }
        if (name != null) return uiSkin.get(name, Drawable::class.java)
        val fill = if (builtDark) Color(0.08f, 0.11f, 0.16f, 0.82f) else Color(0.95f, 0.97f, 1f, 0.84f)
        val edge = if (builtDark) Color(1f, 1f, 1f, 0.22f) else Color(1f, 1f, 1f, 0.98f)
        return glassDrawable("panel-$builtDark", fill, edge, 48, 18)
    }

    private fun dialogDrawable(): Drawable {
        val fill = if (builtDark) Color(0.09f, 0.12f, 0.18f, 0.96f) else Color(0.95f, 0.97f, 1f, 0.96f)
        val edge = if (builtDark) Color(1f, 1f, 1f, 0.26f) else Color(1f, 1f, 1f, 1f)
        return glassDrawable("dialog-$builtDark", fill, edge, 48, 18)
    }

    private fun cardDrawable(): Drawable {
        val fill = if (builtDark) Color(0.15f, 0.19f, 0.27f, 0.92f) else Color(1f, 1f, 1f, 0.85f)
        val edge = if (builtDark) Color(1f, 1f, 1f, 0.16f) else Color(0.72f, 0.78f, 0.87f, 0.90f)
        return glassDrawable("card-$builtDark", fill, edge, 32, 12)
    }

    private fun scrimDrawable(): Drawable {
        val name = "v3ov-scrim"
        val texture = if (uiSkin.has(name, Texture::class.java)) {
            uiSkin.get(name, Texture::class.java)
        } else {
            val pixmap = Pixmap(4, 4, Pixmap.Format.RGBA8888)
            pixmap.setColor(Color.WHITE)
            pixmap.fill()
            val created = Texture(pixmap)
            pixmap.dispose()
            uiSkin.add(name, created, Texture::class.java)
            created
        }
        return TextureRegionDrawable(TextureRegion(texture)).tint(Color(0.02f, 0.04f, 0.08f, 0.62f))
    }

    private fun glassDrawable(key: String, fill: Color, edge: Color, size: Int, radius: Int): NinePatchDrawable {
        val name = "v3ov-$key"
        val texture = if (uiSkin.has(name, Texture::class.java)) {
            uiSkin.get(name, Texture::class.java)
        } else {
            val created = createGlassTexture(fill, edge, size, radius)
            uiSkin.add(name, created, Texture::class.java)
            created
        }
        val split = radius + 2
        val drawable = NinePatchDrawable(NinePatch(texture, split, split, split, split))
        drawable.leftWidth = 0f
        drawable.rightWidth = 0f
        drawable.topHeight = 0f
        drawable.bottomHeight = 0f
        drawable.minWidth = 0f
        drawable.minHeight = 0f
        return drawable
    }

    private fun createGlassTexture(fill: Color, edge: Color, size: Int, radius: Int): Texture {
        val pixmap = Pixmap(size, size, Pixmap.Format.RGBA8888)
        pixmap.blending = Pixmap.Blending.None
        val half = size / 2f
        for (py in 0 until size) {
            for (px in 0 until size) {
                val qx = abs(px + 0.5f - half) - (half - radius)
                val qy = abs(py + 0.5f - half) - (half - radius)
                val ox = max(qx, 0f)
                val oy = max(qy, 0f)
                val distance = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - radius
                val coverage = (0.5f - distance).coerceIn(0f, 1f)
                val onEdge = distance > -1.5f
                val base = if (onEdge) edge else fill
                val sheen = if (!onEdge && py < radius) 0.09f * (1f - py.toFloat() / radius) else 0f
                pixmap.drawPixel(
                    px,
                    py,
                    Color.rgba8888(
                        min(base.r + sheen, 1f),
                        min(base.g + sheen, 1f),
                        min(base.b + sheen, 1f),
                        base.a * coverage
                    )
                )
            }
        }
        val texture = Texture(pixmap)
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        pixmap.dispose()
        return texture
    }

    private fun resolveFont(): BitmapFont {
        if (uiSkin.has("default", Label.LabelStyle::class.java)) {
            return uiSkin.get("default", Label.LabelStyle::class.java).font
        }
        if (uiSkin.has("default", BitmapFont::class.java)) {
            return uiSkin.get("default", BitmapFont::class.java)
        }
        val existing = uiSkin.getAll(BitmapFont::class.java)?.values()?.firstOrNull()
        if (existing != null) return existing
        val created = BitmapFont()
        uiSkin.add("v3ov-font", created, BitmapFont::class.java)
        return created
    }
}
