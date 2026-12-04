package com.factorysim.endfield.ui

import com.badlogic.gdx.math.Interpolation
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Scaling
import com.factorysim.endfield.core.*
import com.factorysim.endfield.render.ProceduralModelFactory
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

data class FactoryStatus(
    val generatedKw: Float,
    val consumedKw: Float,
    val batteryPercent: Float,
    val globalOeePercent: Float,
    val itemsPerMinute: Float
)

/**
 * Liquid Glass HUD: status pill on top, categorised build dock at the bottom.
 * Call [attachTo] once, and [renderPreview] every frame before the stage is drawn.
 */
class BuildToolbarUI(
    private val uiSkin: Skin,
    private val modelFactory: ProceduralModelFactory,
    private val statusProvider: () -> FactoryStatus
) : Table() {

    var onBuildSelectionChanged: ((MachineType?) -> Unit)? = null

    var selectedBuildType: MachineType? = null
        set(value) {
            if (field == value) return
            field = value
            refreshCards()
            refreshHint()
            onBuildSelectionChanged?.invoke(value)
        }

    var currentBuildDirection: Direction = Direction.EAST

    val isGuideOpen: Boolean
        get() = guideType != null

    private val scratch = Vector2()
    private var activeCategory = MachineCategory.LOGISTICS
    private var statusTimer = 0f
    private var powerAlertShown = false
    private var previewAngle = 30f
    private var guideType: MachineType? = null
    private var activeHold: CardHold? = null

    private val powerChip = Label("", uiSkin, "chip-sage")
    private val batteryChip = Label("", uiSkin, "chip-lavender")
    private val oeeChip = Label("", uiSkin, "chip-sky")
    private val flowChip = Label("", uiSkin, "chip-peach")
    private val lightButton = TextButton("Light", uiSkin, "mini-tab")
    private val darkButton = TextButton("Dark", uiSkin, "mini-tab")
    private val guideButton = TextButton("? Panduan", uiSkin, "mini")

    private val topBar = Table()
    private val dock = Table()
    private val tabRow = Table()
    private val tabButtons = LinkedHashMap<MachineCategory, TextButton>()
    private val hintLabel = Label("", uiSkin, "muted")
    private val cardRow = Table()
    private val scroll = ScrollPane(cardRow, uiSkin)
    private val cardTables = LinkedHashMap<MachineType, Table>()

    private val guideCard = Table()
    private val previewImage = Image()
    private val previewDrawable = TextureRegionDrawable()
    private val guideTitle = Label("", uiSkin, "title")
    private val guideCategoryChip = Label("", uiSkin, "chip-sky")
    private val guidePowerChip = Label("", uiSkin, "chip-sage")
    private val guideSummary = Label("", uiSkin, "default")
    private val guideUsage = Label("", uiSkin, "muted")
    private val guideRecipe = Label("", uiSkin, "small")
    private val guideSelectButton = TextButton("Pilih Mesin", uiSkin, "pill-sage")
    private val guideCloseButton = TextButton("Tutup", uiSkin, "pill-coral")

    private val quickGuide = Table()
    private val quickGuideText = Label(QUICK_GUIDE_TEXT, uiSkin, "small")

    init {
        setFillParent(true)
        touchable = Touchable.childrenOnly

        for (type in MachineType.values()) cardTables[type] = createCard(type)

        buildTopBar()
        buildDock()
        buildGuideCard()
        buildQuickGuide()

        add(topBar).top().padTop(6f).row()
        add().expand().row()
        add(dock).growX().bottom().padLeft(10f).padRight(10f).padBottom(4f)

        selectCategory(MachineCategory.LOGISTICS)
        refreshCards()
        refreshHint()
        refreshStatus()
    }

    /** Adds the toolbar and its floating cards to the stage in the correct order. */
    fun attachTo(stage: Stage) {
        stage.addActor(this)
        stage.addActor(guideCard)
        stage.addActor(quickGuide)
    }

    fun clearSelection() {
        selectedBuildType = null
    }

    fun dismissGuide() {
        if (guideType == null) return
        guideType = null
        guideCard.clearActions()
        guideCard.addAction(
            Actions.sequence(
                Actions.parallel(
                    Actions.fadeOut(0.12f),
                    Actions.scaleTo(0.92f, 0.92f, 0.12f)
                ),
                Actions.visible(false)
            )
        )
    }

    /** Draws the rotating 3D machine into the guide card. Call outside any batch drawing. */
    fun renderPreview(delta: Float) {
        val type = guideType ?: return
        previewAngle = (previewAngle + delta * 42f) % 360f
        val region = modelFactory.renderPreviewToTexture(type, previewAngle, PREVIEW_PX)
        previewDrawable.region = region
        if (previewImage.drawable !== previewDrawable) previewImage.drawable = previewDrawable
    }

    override fun act(delta: Float) {
        super.act(delta)
        statusTimer += delta
        if (statusTimer >= STATUS_REFRESH_SECONDS) {
            statusTimer = 0f
            refreshStatus()
        }
        val hold = activeHold
        if (hold != null && !hold.fired && !hold.moved) {
            hold.heldSec += delta
            if (hold.heldSec >= LONG_PRESS_SEC) {
                hold.fired = true
                openGuide(hold.type)
            }
        }
        positionFloaters()
    }

    // ------------------------------------------------------------------ construction

    private fun buildTopBar() {
        topBar.background = uiSkin.get("panel-slim", Drawable::class.java)
        blockInput(topBar)

        for (chip in listOf(powerChip, batteryChip, oeeChip, flowChip)) {
            chip.setAlignment(Align.center)
            chip.setEllipsis(true)
        }
        for (button in listOf(lightButton, darkButton, guideButton)) {
            button.setProgrammaticChangeEvents(false)
        }
        lightButton.isChecked = !UiThemeState.isDarkTheme
        darkButton.isChecked = UiThemeState.isDarkTheme
        lightButton.addListener(onChange { applyTheme(false) })
        darkButton.addListener(onChange { applyTheme(true) })
        guideButton.addListener(onChange { setQuickGuideVisible(guideButton.isChecked) })

        topBar.defaults().height(36f).padRight(8f)
        topBar.add(powerChip).width(244f)
        topBar.add(batteryChip).width(112f)
        topBar.add(oeeChip).width(122f)
        topBar.add(flowChip).width(184f)
        topBar.add(lightButton).width(84f).height(38f).padRight(2f)
        topBar.add(darkButton).width(84f).height(38f)
        topBar.add(guideButton).width(132f).height(38f).padRight(0f)
    }

    private fun buildDock() {
        dock.background = uiSkin.get("panel", Drawable::class.java)
        blockInput(dock)

        for (category in MachineCategory.values()) {
            val button = TextButton(category.label, uiSkin, "mini-tab")
            button.setProgrammaticChangeEvents(false)
            button.addListener(onChange { selectCategory(category) })
            tabButtons[category] = button
            tabRow.add(button).width(132f).height(42f).padRight(6f)
        }

        hintLabel.setEllipsis(true)
        hintLabel.setAlignment(Align.right)

        cardRow.defaults().size(CARD_W, CARD_H)
        scroll.setScrollingDisabled(false, true)
        scroll.setOverscroll(false, false)
        scroll.setFadeScrollBars(true)

        dock.add(tabRow).left()
        dock.add(hintLabel).expandX().fillX().minWidth(0f).padLeft(12f)
        dock.row()
        dock.add(scroll).colspan(2).growX().height(CARD_H).padTop(4f)
    }

    private fun createCard(type: MachineType): Table {
        val card = Table()
        card.touchable = Touchable.enabled
        val name = Label(splitName(type.displayName), uiSkin, "ink-small")
        name.setAlignment(Align.center)
        val power = Label(powerShort(type), uiSkin, "ink-small")
        power.setAlignment(Align.center)
        card.add(name).expand().center().row()
        card.add(power).padBottom(2f)
        card.addListener(CardHold(type))
        return card
    }

    private fun buildGuideCard() {
        guideCard.background = uiSkin.get("panel-strong", Drawable::class.java)
        guideCard.isVisible = false
        guideCard.isTransform = true
        blockInput(guideCard)

        previewImage.setScaling(Scaling.fit)
        guideTitle.setEllipsis(true)
        for (label in listOf(guideSummary, guideUsage, guideRecipe)) {
            label.setWrap(true)
            label.setAlignment(Align.topLeft)
        }
        guideSelectButton.setProgrammaticChangeEvents(false)
        guideSelectButton.addListener(onChange {
            val type = guideType
            dismissGuide()
            if (type != null) selectedBuildType = type
        })
        guideCloseButton.addListener(onChange { dismissGuide() })

        val chips = Table()
        chips.add(guideCategoryChip).height(36f).padRight(8f)
        chips.add(guidePowerChip).height(36f)

        val buttons = Table()
        buttons.add(guideSelectButton).width(180f).height(64f).padRight(4f)
        buttons.add(guideCloseButton).width(130f).height(64f)

        val right = Table()
        right.top().left()
        right.add(guideTitle).left().width(GUIDE_TEXT_W).padBottom(6f).row()
        right.add(chips).left().padBottom(8f).row()
        right.add(guideSummary).left().width(GUIDE_TEXT_W).padBottom(6f).row()
        right.add(guideUsage).left().width(GUIDE_TEXT_W).padBottom(6f).row()
        right.add(guideRecipe).left().width(GUIDE_TEXT_W).padBottom(8f).row()
        right.add(buttons).left()

        guideCard.add(previewImage).size(PREVIEW_UNITS).top().padRight(14f)
        guideCard.add(right).top().left()
        guideCard.pack()
    }

    private fun buildQuickGuide() {
        quickGuide.background = uiSkin.get("panel", Drawable::class.java)
        quickGuide.isVisible = false
        blockInput(quickGuide)
        quickGuideText.setWrap(true)
        quickGuideText.setAlignment(Align.topLeft)
        quickGuide.add(Label("Panduan Cepat", uiSkin, "title")).left().padBottom(6f).row()
        quickGuide.add(quickGuideText).width(QUICK_TEXT_W).left()
        fitCard(quickGuide, QUICK_W)
    }

    // ------------------------------------------------------------------ behaviour

    private fun applyTheme(dark: Boolean) {
        HudSkinFactory.applyTheme(uiSkin, dark)
        lightButton.isChecked = !dark
        darkButton.isChecked = dark
    }

    private fun setQuickGuideVisible(show: Boolean) {
        guideButton.isChecked = show
        quickGuide.clearActions()
        if (show) {
            quickGuide.isVisible = true
            quickGuide.color.a = 0f
            quickGuide.toFront()
            quickGuide.addAction(Actions.fadeIn(0.16f))
        } else {
            quickGuide.addAction(Actions.sequence(Actions.fadeOut(0.12f), Actions.visible(false)))
        }
    }

    private fun selectCategory(category: MachineCategory) {
        activeCategory = category
        for ((c, button) in tabButtons) button.isChecked = (c == category)
        cardRow.clearChildren()
        for (type in MachineType.values()) {
            if (type.category != category) continue
            val card = cardTables[type] ?: continue
            cardRow.add(card).size(CARD_W, CARD_H)
        }
        scroll.scrollX = 0f
    }

    private fun onCardTap(type: MachineType) {
        dismissGuide()
        selectedBuildType = if (selectedBuildType == type) null else type
    }

    private fun openGuide(type: MachineType) {
        guideType = type
        previewAngle = 30f
        guideTitle.setText(type.displayName)
        guideCategoryChip.setText(type.category.label)
        guidePowerChip.setText(powerDescription(type))
        val powerStyle = when {
            type.powerKw < 0f -> "chip-sage"
            type.powerKw > 0f -> "chip-peach"
            else -> "chip-neutral"
        }
        guidePowerChip.setStyle(uiSkin.get(powerStyle, Label.LabelStyle::class.java))
        guideSummary.setText(type.summary)
        guideUsage.setText(type.usageGuide)
        guideRecipe.setText(recipeText(type))
        guideSelectButton.setText(if (selectedBuildType == type) "Terpilih" else "Pilih Mesin")
        fitCard(guideCard, GUIDE_W)

        guideCard.clearActions()
        guideCard.isVisible = true
        guideCard.toFront()
        guideCard.color.a = 0f
        guideCard.setScale(0.88f)
        guideCard.addAction(
            Actions.parallel(
                Actions.fadeIn(0.14f),
                Actions.scaleTo(1f, 1f, 0.18f, Interpolation.swingOut)
            )
        )
        positionFloaters()
    }

    private fun positionFloaters() {
        val host = stage ?: return
        if (guideCard.isVisible) {
            dock.localToStageCoordinates(scratch.set(0f, dock.height))
            val gx = (host.width - guideCard.width) * 0.5f
            var gy = scratch.y + 6f
            val maxY = host.height - guideCard.height - 70f
            if (gy > maxY) gy = max(maxY, 4f)
            guideCard.setPosition(gx, gy)
            guideCard.setOrigin(guideCard.width * 0.5f, 0f)
        }
        if (quickGuide.isVisible) {
            topBar.localToStageCoordinates(scratch.set(0f, 0f))
            val qx = host.width - quickGuide.width - 14f
            val qy = scratch.y - quickGuide.height - 6f
            quickGuide.setPosition(qx, max(qy, 4f))
        }
    }

    private fun refreshCards() {
        for ((type, card) in cardTables) {
            val name = pastelFor(type)
            val selected = selectedBuildType == type
            card.background = uiSkin.get(if (selected) "card-$name-on" else "card-$name", Drawable::class.java)
        }
    }

    private fun refreshHint() {
        val type = selectedBuildType
        if (type == null) {
            hintLabel.setText("Ketuk kartu untuk memilih. Tahan kartu untuk pratinjau 3D.")
            return
        }
        if (type == MachineType.CONVEYOR || type == MachineType.FAST_CONVEYOR) {
            hintLabel.setText("${type.displayName}: seret jari untuk memasang jalur, atau ketuk kotak.")
        } else {
            hintLabel.setText("${type.displayName}: ketuk kotak kosong untuk meletakkan.")
        }
    }

    private fun refreshStatus() {
        val s = statusProvider()
        val alert = s.consumedKw > s.generatedKw + 0.01f
        if (alert != powerAlertShown) {
            powerAlertShown = alert
            powerChip.setStyle(uiSkin.get(if (alert) "chip-coral" else "chip-sage", Label.LabelStyle::class.java))
        }
        powerChip.setText(String.format(Locale.US, "Gen %.0f / Used %.0f kW", s.generatedKw, s.consumedKw))
        batteryChip.setText(String.format(Locale.US, "Bat %.0f%%", s.batteryPercent))
        oeeChip.setText(String.format(Locale.US, "OEE %.1f%%", s.globalOeePercent))
        flowChip.setText(String.format(Locale.US, "%.1f items/min", s.itemsPerMinute))
    }

    // ------------------------------------------------------------------ text helpers

    private fun pastelFor(type: MachineType): String {
        val index = MachineType.values().filter { it.category == type.category }.indexOf(type)
        val pair = when (type.category) {
            MachineCategory.LOGISTICS -> arrayOf("sky", "lavender")
            MachineCategory.PRODUCTION -> arrayOf("peach", "coral")
            MachineCategory.UTILITY -> arrayOf("sage", "sky")
        }
        return pair[index % 2]
    }

    private fun splitName(name: String): String {
        if (name.length <= 11) return name
        val spaces = name.indices.filter { name[it] == ' ' }
        if (spaces.isEmpty()) return name
        val mid = name.length / 2
        val cut = spaces.minByOrNull { abs(it - mid) } ?: return name
        return name.substring(0, cut) + "\n" + name.substring(cut + 1)
    }

    private fun powerShort(type: MachineType): String = when {
        type.powerKw > 0f -> String.format(Locale.US, "%.0f kW", type.powerKw)
        type.powerKw < 0f -> String.format(Locale.US, "+%.0f kW", -type.powerKw)
        else -> "Pasif"
    }

    private fun powerDescription(type: MachineType): String = when {
        type.powerKw < 0f -> String.format(Locale.US, "Menghasilkan %.0f kW", -type.powerKw)
        type.powerKw > 0f -> String.format(Locale.US, "Butuh %.0f kW", type.powerKw)
        else -> "Tanpa konsumsi daya"
    }

    private fun recipeText(type: MachineType): String {
        val recipes = RecipeRegistry.getRecipesFor(type)
        if (recipes.isEmpty()) {
            return when {
                type == MachineType.STORAGE_IN -> "Alur: gudang -> bahan mentah -> konveyor."
                type.isLogistics -> "Alur: barang masuk -> diteruskan ke kotak berikutnya."
                type == MachineType.INCINERATOR -> "Alur: barang berlebih -> dibakar (hilang)."
                type == MachineType.QC_STATION -> "Alur: barang masuk -> diperiksa -> lanjut ke jalur keluar."
                else -> "Alur: tidak memakai resep (penyalur listrik)."
            }
        }
        val sb = StringBuilder("Resep:")
        for (recipe in recipes) {
            val inputs = recipe.inputs.entries.joinToString(" + ") { "${it.value} ${it.key.displayName}" }
            sb.append("\n- ").append(inputs).append(" -> ")
                .append(recipe.outputQty).append(' ').append(recipe.output.displayName)
                .append(String.format(Locale.US, " (%.1f s)", recipe.standardCycleTimeSec))
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ utilities

    private fun fitCard(card: Table, width: Float) {
        card.setWidth(width)
        card.invalidateHierarchy()
        card.validate()
        card.invalidateHierarchy()
        card.setSize(width, card.prefHeight)
        card.validate()
    }

    private fun onChange(action: () -> Unit): ChangeListener = object : ChangeListener() {
        override fun changed(event: ChangeListener.ChangeEvent?, actor: Actor?) {
            action()
        }
    }

    private fun blockInput(target: Table) {
        target.touchable = Touchable.enabled
        target.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        })
    }

    /** Short tap selects the card; holding for [LONG_PRESS_SEC] opens the guide card instead. */
    private inner class CardHold(val type: MachineType) : InputListener() {
        var pressed = false
        var pointerId = -1
        var heldSec = 0f
        var fired = false
        var moved = false
        private var downX = 0f
        private var downY = 0f

        override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
            if (pressed) return false
            pressed = true
            pointerId = pointer
            heldSec = 0f
            fired = false
            moved = false
            downX = event.stageX
            downY = event.stageY
            activeHold = this
            return true
        }

        override fun touchDragged(event: InputEvent, x: Float, y: Float, pointer: Int) {
            if (pointer != pointerId) return
            if (abs(event.stageX - downX) > MOVE_SLOP || abs(event.stageY - downY) > MOVE_SLOP) moved = true
        }

        override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
            if (pointer != pointerId) return
            val cancelled = event.stageX < -1.0e8f
            val isTap = !cancelled && !fired && !moved
            pressed = false
            pointerId = -1
            if (activeHold === this) activeHold = null
            if (isTap) onCardTap(type)
        }
    }

    private companion object {
        const val CARD_W = 150f
        const val CARD_H = 96f
        const val STATUS_REFRESH_SECONDS = 0.25f
        const val LONG_PRESS_SEC = 0.32f
        const val MOVE_SLOP = 14f
        const val PREVIEW_PX = 256
        const val PREVIEW_UNITS = 230f
        const val GUIDE_TEXT_W = 440f
        const val GUIDE_W = 760f
        const val QUICK_TEXT_W = 380f
        const val QUICK_W = 440f
        const val QUICK_GUIDE_TEXT =
            "Ketuk kartu mesin untuk memilih, ketuk lagi untuk batal.\n" +
                "Tahan kartu sebentar untuk pratinjau 3D dan penjelasan.\n" +
                "Ketuk kotak kosong untuk pratinjau, lalu pilih Bangun.\n" +
                "Konveyor: seret jari melintasi kotak untuk memasang jalur.\n" +
                "Ketuk mesin untuk Putar, Info IE, atau Hapus.\n" +
                "Dua jari: zoom dan putar kamera."
    }
}
