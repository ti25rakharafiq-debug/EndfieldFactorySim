package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.NinePatch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ====================================================================== palette

private object TutColors {
    val GOLD: Color = Color.valueOf("F5C518FF")
    val CARD: Color = Color.valueOf("0D1117F5")
    val TEXT: Color = Color.valueOf("E8EEF5FF")
    val MUTED: Color = Color.valueOf("8A97A8FF")
    val CYAN: Color = Color.valueOf("22D3EEFF")
    val AMBER: Color = Color.valueOf("FFB020FF")
    val EMERALD: Color = Color.valueOf("34D399FF")
    val RED: Color = Color.valueOf("FF5A4FFF")
    val VIOLET: Color = Color.valueOf("A78BFAFF")
    val SKY: Color = Color.valueOf("60A5FAFF")
    val GRAY: Color = Color.valueOf("9AA7B8FF")
    val EDGE: Color = Color.valueOf("2B3645FF")

    fun kind(kind: TutorialNodeKind): Color = when (kind) {
        TutorialNodeKind.ACTION -> GOLD
        TutorialNodeKind.SOURCE -> CYAN
        TutorialNodeKind.BELT -> GRAY
        TutorialNodeKind.MACHINE -> AMBER
        TutorialNodeKind.MATERIAL -> VIOLET
        TutorialNodeKind.POWER -> EMERALD
        TutorialNodeKind.OUTPUT -> SKY
        TutorialNodeKind.QUALITY -> RED
    }
}

// ====================================================================== procedural art

/** Semua tekstur dibuat prosedural lewat Pixmap dan dilepas di dispose(). */
private class TutorialArt {
    private val textures = ArrayList<Texture>()
    private val plates = HashMap<String, NinePatchDrawable>()

    val white: TextureRegionDrawable
    val arrow: TextureRegion

    init {
        val pm = Pixmap(4, 4, Pixmap.Format.RGBA8888)
        pm.setColor(Color.WHITE)
        pm.fill()
        val whiteTexture = Texture(pm)
        pm.dispose()
        textures.add(whiteTexture)
        white = TextureRegionDrawable(TextureRegion(whiteTexture))

        val ap = Pixmap(48, 24, Pixmap.Format.RGBA8888)
        ap.setColor(Color.WHITE)
        ap.fillRectangle(2, 10, 28, 4)
        ap.fillTriangle(26, 2, 26, 21, 46, 11)
        val arrowTexture = Texture(ap)
        arrowTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        ap.dispose()
        textures.add(arrowTexture)
        arrow = TextureRegion(arrowTexture)
    }

    /** Pelat persegi membulat 9-patch: isi [fill] dengan garis tepi [edge]. */
    fun plate(fill: Color, edge: Color, radius: Int = 8, border: Float = 2f): NinePatchDrawable {
        val key = "$fill|$edge|$radius|$border"
        val cached = plates[key]
        if (cached != null) return cached

        val split = radius + 2
        val size = split * 2 + 2
        val half = size / 2f
        val pm = Pixmap(size, size, Pixmap.Format.RGBA8888)
        pm.blending = Pixmap.Blending.None
        for (py in 0 until size) {
            for (px in 0 until size) {
                val fx = px + 0.5f - half
                val fy = py + 0.5f - half
                val qx = abs(fx) - (half - radius)
                val qy = abs(fy) - (half - radius)
                val ox = max(qx, 0f)
                val oy = max(qy, 0f)
                val d = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - radius
                val cov = (0.5f - d).coerceIn(0f, 1f)
                val base = if (d > -border) edge else fill
                pm.drawPixel(px, py, Color.rgba8888(base.r, base.g, base.b, base.a * cov))
            }
        }
        val texture = Texture(pm)
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        pm.dispose()
        textures.add(texture)

        val drawable = NinePatchDrawable(NinePatch(texture, split, split, split, split))
        drawable.leftWidth = 0f
        drawable.rightWidth = 0f
        drawable.topHeight = 0f
        drawable.bottomHeight = 0f
        drawable.minWidth = 0f
        drawable.minHeight = 0f
        plates[key] = drawable
        return drawable
    }

    fun dispose() {
        for (t in textures) t.dispose()
        textures.clear()
        plates.clear()
    }
}

// ====================================================================== custom actors

/**
 * Diagram alur visual: kotak berwarna dihubungkan panah, otomatis turun baris bila lebar tidak cukup.
 * Seluruh ukuran dihitung di konstruktor dari lebar [boxW], jadi tinggi aktor sudah pasti saat dipasang.
 */
private class TutFlowDiagram(
    art: TutorialArt,
    private val font: BitmapFont,
    rows: List<TutorialFlowRow>,
    private val boxW: Float
) : Actor() {

    private class Chip(
        val text: String,
        val plate: Drawable,
        val w: Float,
        val h: Float,
        val textBoxW: Float
    ) {
        var x = 0f
        var y = 0f
    }

    private class Arrow(val w: Float, val h: Float) {
        var x = 0f
        var y = 0f
    }

    private class Caption(val text: String, val y: Float)

    private val chips = ArrayList<Chip>()
    private val arrowList = ArrayList<Arrow>()
    private val captions = ArrayList<Caption>()
    private val layout = GlyphLayout()
    private val tmp = Color()
    private val arrowRegion: TextureRegion = art.arrow
    private val lh = font.lineHeight
    private val padX = lh * 0.55f
    private val padY = lh * 0.35f

    init {
        touchable = Touchable.disabled
        val arrowW = lh * 1.3f
        val arrowH = lh * 0.65f
        val lineGap = lh * 0.45f
        val rowGap = lh * 0.9f
        val maxTextW = max(lh * 3f, boxW - arrowW - padX * 2f)
        var cursor = 0f

        for ((ri, row) in rows.withIndex()) {
            if (ri > 0) cursor += rowGap
            val cap = row.caption
            if (cap != null) {
                layout.setText(font, cap, Color.WHITE, boxW, Align.left, true)
                captions.add(Caption(cap, cursor))
                cursor += layout.height + lh * 0.45f
            }
            var lineTop = cursor
            var lineH = 0f
            var curX = 0f
            val lineChips = ArrayList<Chip>()
            val lineArrows = ArrayList<Arrow>()

            for ((i, node) in row.nodes.withIndex()) {
                val tone = TutColors.kind(node.kind)
                layout.setText(font, node.label, Color.WHITE, maxTextW, Align.center, true)
                val textBoxW = layout.width + 1f
                val chip = Chip(
                    text = node.label,
                    plate = art.plate(
                        Color(tone.r * 0.16f + 0.03f, tone.g * 0.16f + 0.04f, tone.b * 0.16f + 0.05f, 0.96f),
                        Color(tone.r, tone.g, tone.b, 0.9f),
                        6,
                        1.5f
                    ),
                    w = textBoxW + padX * 2f,
                    h = layout.height + padY * 2f + lh * 0.15f,
                    textBoxW = textBoxW
                )
                val needArrow = i > 0
                val need = chip.w + (if (needArrow) arrowW else 0f)
                if (curX > 0f && curX + need > boxW + 0.5f) {
                    place(lineChips, lineArrows, lineTop, lineH)
                    lineTop += lineH + lineGap
                    lineH = 0f
                    curX = 0f
                    lineChips.clear()
                    lineArrows.clear()
                }
                if (needArrow) {
                    val a = Arrow(arrowW, arrowH)
                    a.x = curX
                    lineArrows.add(a)
                    arrowList.add(a)
                    curX += arrowW
                }
                chip.x = curX
                curX += chip.w
                lineChips.add(chip)
                chips.add(chip)
                lineH = max(lineH, chip.h)
            }
            place(lineChips, lineArrows, lineTop, lineH)
            cursor = lineTop + lineH
        }
        setSize(boxW, max(cursor, lh))
    }

    private fun place(cs: List<Chip>, ars: List<Arrow>, top: Float, lineH: Float) {
        for (c in cs) c.y = top + (lineH - c.h) / 2f
        for (a in ars) a.y = top + (lineH - a.h) / 2f
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val top = y + height

        for (cap in captions) {
            tmp.set(TutColors.MUTED)
            tmp.a *= a
            layout.setText(font, cap.text, tmp, boxW, Align.left, true)
            font.draw(batch, layout, x, top - cap.y)
        }
        for (c in chips) {
            val bx = x + c.x
            val by = top - c.y - c.h
            batch.setColor(1f, 1f, 1f, a)
            c.plate.draw(batch, bx, by, c.w, c.h)
            tmp.set(TutColors.TEXT)
            tmp.a *= a
            layout.setText(font, c.text, tmp, c.textBoxW, Align.center, true)
            font.draw(batch, layout, bx + padX, by + c.h - padY)
        }
        for (ar in arrowList) {
            val ay = top - ar.y - ar.h
            batch.setColor(TutColors.MUTED.r, TutColors.MUTED.g, TutColors.MUTED.b, 0.95f * a)
            batch.draw(arrowRegion, x + ar.x + ar.w * 0.12f, ay, ar.w * 0.76f, ar.h)
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }
}

/** Indikator progres langkah berupa segmen-segmen. */
private class TutStepBar(
    private val art: TutorialArt,
    private val total: Int,
    private val current: Int
) : Actor() {
    private val tmp = Color()

    init {
        touchable = Touchable.disabled
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val n = max(1, total)
        val gap = 4f
        val segW = (width - gap * (n - 1)) / n
        for (i in 0 until n) {
            if (i < current - 1) {
                tmp.set(TutColors.GOLD.r, TutColors.GOLD.g, TutColors.GOLD.b, 0.55f * a)
            } else if (i == current - 1) {
                tmp.set(TutColors.GOLD.r, TutColors.GOLD.g, TutColors.GOLD.b, a)
            } else {
                tmp.set(TutColors.EDGE.r, TutColors.EDGE.g, TutColors.EDGE.b, 0.9f * a)
            }
            batch.setColor(tmp)
            art.white.draw(batch, x + i * (segW + gap), y, segW, height)
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }
}

/** Tombol datar: pelat dengan dua keadaan (normal dan ditekan). */
private class TutButton(
    private val up: Drawable,
    private val down: Drawable,
    private val onClick: () -> Unit
) : Table() {
    private val click = object : ClickListener() {
        override fun clicked(event: InputEvent?, x: Float, y: Float) {
            onClick()
        }
    }

    init {
        touchable = Touchable.enabled
        background = up
        addListener(click)
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        background = if (click.isPressed) down else up
        super.draw(batch, parentAlpha)
    }
}

private enum class BtnTone { GOLD, ACTIVE, NEUTRAL, DIM, RED }

private class BtnLook(val up: Color, val down: Color, val edge: Color, val text: Color)

// ====================================================================== overlay

/**
 * Overlay tutorial interaktif bergaya Tactical Industrial.
 *
 * Pasang sebagai aktor paling atas di Stage (setelah HUD). Selama [isOpen] bernilai true,
 * backdrop menangkap semua sentuhan sehingga grid pabrik di belakangnya tidak ikut tersentuh.
 * Panggil [dispose] satu kali saat game ditutup untuk melepas tekstur prosedural.
 */
class TutorialOverlay(
    @Suppress("UNUSED_PARAMETER") skin: Skin,
    private val fontTitle: BitmapFont,
    private val fontBody: BitmapFont,
    private val onTutorialSkippedToHudButton: (() -> Unit)? = null
) : Group() {

    private enum class Mode { ONBOARDING, FREE }

    /** True saat overlay sedang tampil di layar. */
    var isOpen: Boolean = false
        private set

    private val art = TutorialArt()
    private val chapters: List<TutorialChapter> = TutorialManager.getChapters()
    private val backdrop = Image(art.white)
    private val card = Table()
    private val measureLayout = GlyphLayout()

    private var mode = Mode.ONBOARDING
    private var chapterIndex = 0
    private var stepIndex = 0
    private var lastW = 0f
    private var lastH = 0f
    private var fallbackW = 0f
    private var fallbackH = 0f

    private val lh: Float get() = fontBody.lineHeight

    init {
        touchable = Touchable.disabled
        isVisible = false
        backdrop.color = Color(0f, 0f, 0f, 0.72f)
        backdrop.touchable = Touchable.enabled
        backdrop.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
            override fun scrolled(event: InputEvent?, x: Float, y: Float, amountX: Float, amountY: Float): Boolean = true
        })
        addActor(backdrop)
        addActor(card)
    }

    // ================================================================ public API

    /** Membuka Bab 1 Langkah 1 dalam mode onboarding. */
    fun showFirstLaunch() {
        mode = Mode.ONBOARDING
        chapterIndex = 0
        stepIndex = 0
        open()
    }

    /** Membuka menu pemilihan Bab 1 / 2 / 3 dalam mode panduan bebas. */
    fun openChapterMenu() {
        mode = Mode.FREE
        chapterIndex = 0
        stepIndex = 0
        open()
    }

    /** Menutup overlay dan melepas pemblokiran input. Aman dipanggil berulang. */
    fun close() {
        isOpen = false
        clearActions()
        isVisible = false
        touchable = Touchable.disabled
        stage?.unfocus(this)
        card.clearChildren()
    }

    /** Menjaga posisi dan ukuran modal tetap pas saat ukuran layar berubah. */
    fun resize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            fallbackW = width.toFloat()
            fallbackH = height.toFloat()
        }
        if (isOpen) rebuild()
    }

    /** Melepas semua tekstur prosedural. Jangan pakai overlay setelah ini. */
    fun dispose() {
        close()
        art.dispose()
    }

    override fun act(delta: Float) {
        super.act(delta)
        if (!isOpen) return
        val st = stage ?: return
        if (st.width != lastW || st.height != lastH) rebuild()
    }

    // ================================================================ state

    private fun open() {
        clearActions()
        isOpen = true
        isVisible = true
        touchable = Touchable.childrenOnly
        rebuild()
        toFront()
        color.a = 0f
        addAction(Actions.fadeIn(0.15f))
    }

    private fun selectChapter(index: Int) {
        chapterIndex = index
        stepIndex = 0
        rebuild()
    }

    private fun goTo(index: Int) {
        stepIndex = index
        rebuild()
    }

    private fun goNext() {
        val chapter = chapters[chapterIndex]
        if (stepIndex < chapter.steps.size - 1) {
            stepIndex++
            rebuild()
        } else if (mode == Mode.FREE && chapterIndex < chapters.size - 1) {
            chapterIndex++
            stepIndex = 0
            rebuild()
        } else {
            finish()
        }
    }

    private fun goPrev() {
        if (stepIndex > 0) {
            stepIndex--
            rebuild()
        } else if (mode == Mode.FREE && chapterIndex > 0) {
            chapterIndex--
            stepIndex = chapters[chapterIndex].steps.size - 1
            rebuild()
        }
    }

    private fun finish() {
        if (mode == Mode.ONBOARDING) TutorialManager.markTutorialCompleted()
        close()
    }

    private fun skip() {
        close()
        TutorialManager.markTutorialCompleted()
        onTutorialSkippedToHudButton?.invoke()
    }

    // ================================================================ layout

    private fun viewWidth(): Float = stage?.width ?: if (fallbackW > 0f) fallbackW else 1280f
    private fun viewHeight(): Float = stage?.height ?: if (fallbackH > 0f) fallbackH else 720f

    private fun rebuild() {
        val w = viewWidth()
        val h = viewHeight()
        lastW = w
        lastH = h
        setPosition(0f, 0f)
        setSize(w, h)
        backdrop.setBounds(0f, 0f, w, h)
        buildCard(w, h)
    }

    private fun textHeight(font: BitmapFont, text: String, width: Float): Float {
        measureLayout.setText(font, text, Color.WHITE, width, Align.left, true)
        return measureLayout.height + font.lineHeight * 0.35f
    }

    private fun textWidth(font: BitmapFont, text: String): Float {
        measureLayout.setText(font, text)
        return measureLayout.width
    }

    private fun wrapLabel(text: String, font: BitmapFont, color: Color, width: Float, align: Int = Align.topLeft): Label {
        val label = Label(text, Label.LabelStyle(font, Color(color)))
        label.setWrap(true)
        label.setAlignment(align)
        label.setWidth(width)
        label.touchable = Touchable.disabled
        return label
    }

    private fun look(tone: BtnTone): BtnLook = when (tone) {
        BtnTone.GOLD -> BtnLook(Color.valueOf("3A2F0AF2"), Color.valueOf("241C06F8"), TutColors.GOLD, TutColors.GOLD)
        BtnTone.ACTIVE -> BtnLook(Color.valueOf("5A4610F8"), Color.valueOf("3A2F0AF8"), TutColors.GOLD, Color.valueOf("FFE27AFF"))
        BtnTone.NEUTRAL -> BtnLook(Color.valueOf("1B2430F2"), Color.valueOf("121923F5"), Color.valueOf("4B5B70FF"), TutColors.TEXT)
        BtnTone.DIM -> BtnLook(Color.valueOf("11161EF2"), Color.valueOf("0A0E14F5"), TutColors.EDGE, TutColors.MUTED)
        BtnTone.RED -> BtnLook(Color.valueOf("40161AF2"), Color.valueOf("2F1014F5"), TutColors.RED, TutColors.RED)
    }

    private fun makeButton(text: String, tone: BtnTone, w: Float, h: Float, onClick: () -> Unit): TutButton {
        val look = look(tone)
        val btn = TutButton(
            art.plate(look.up, look.edge, 6, 1.5f),
            art.plate(look.down, look.edge, 6, 1.5f),
            onClick
        )
        val lw = max(8f, w - lh * 0.8f)
        val label = wrapLabel(text, fontBody, look.text, lw, Align.center)
        btn.add(label).width(lw).height(min(h, textHeight(fontBody, text, lw)))
        return btn
    }

    private fun buildCard(w: Float, h: Float) {
        card.clearChildren()
        chapterIndex = chapterIndex.coerceIn(0, chapters.size - 1)
        val chapter = chapters[chapterIndex]
        stepIndex = stepIndex.coerceIn(0, chapter.steps.size - 1)
        val step = chapter.steps[stepIndex]
        val total = chapter.steps.size

        val unit = lh
        val portrait = w < h
        val pad = unit * 0.8f
        val gap = unit * 0.35f
        val rowGap = unit * 0.5f
        val cardW = min(w * 0.94f, unit * 38f)
        val cardH = min(h * 0.92f, unit * (if (portrait) 40f else 30f))
        val innerW = cardW - pad * 2f

        card.background = art.plate(TutColors.CARD, TutColors.GOLD, 10, 2f)
        card.pad(pad)
        card.top()

        // ---- header
        if (mode == Mode.FREE) {
            val count = chapters.size
            val closeW = unit * 2.6f
            val tabH = unit * 2.9f
            val tabW = (innerW - closeW - gap * count) / count
            val header = Table()
            for ((i, ch) in chapters.withIndex()) {
                val tone = if (i == chapterIndex) BtnTone.ACTIVE else BtnTone.DIM
                header.add(makeButton(ch.tabLabel, tone, tabW, tabH) { selectChapter(i) })
                    .width(tabW).height(tabH).padRight(gap)
            }
            header.add(makeButton("X", BtnTone.RED, closeW, tabH) { close() }).width(closeW).height(tabH)
            card.add(header).width(innerW).height(tabH).padBottom(rowGap).row()
        } else {
            val tag = "PANDUAN AWAL PABRIK"
            val tagH = textHeight(fontBody, tag, innerW)
            card.add(wrapLabel(tag, fontBody, TutColors.MUTED, innerW)).width(innerW).height(tagH)
                .padBottom(rowGap * 0.6f).row()
        }

        // ---- chapter title
        val titleH = textHeight(fontTitle, chapter.title, innerW)
        card.add(wrapLabel(chapter.title, fontTitle, TutColors.GOLD, innerW)).width(innerW).height(titleH)
            .padBottom(gap).row()

        // ---- progress: "Langkah X / Y" + segmented bar
        val progText = "Langkah ${stepIndex + 1} / $total"
        val progLabelW = textWidth(fontBody, "Langkah 99 / 99") + gap
        val progRow = Table()
        progRow.add(wrapLabel(progText, fontBody, TutColors.TEXT, progLabelW)).width(progLabelW)
            .height(textHeight(fontBody, progText, progLabelW))
        progRow.add(TutStepBar(art, total, stepIndex + 1)).width(max(20f, innerW - progLabelW - gap))
            .height(unit * 0.5f).padLeft(gap)
        card.add(progRow).width(innerW).height(unit * 1.5f).padBottom(rowGap).row()

        // ---- quick step list (free mode only)
        if (mode == Mode.FREE) {
            val jump = "Lompat ke:"
            val jumpW = textWidth(fontBody, jump) + gap
            val chipSize = max(unit * 1.6f, min(unit * 2.2f, (innerW - jumpW - gap * (total + 1)) / total))
            val chipsRow = Table()
            chipsRow.left()
            chipsRow.add(wrapLabel(jump, fontBody, TutColors.MUTED, jumpW)).width(jumpW)
                .height(textHeight(fontBody, jump, jumpW)).padRight(gap)
            for (i in 0 until total) {
                val tone = if (i == stepIndex) BtnTone.ACTIVE else BtnTone.NEUTRAL
                chipsRow.add(makeButton("${i + 1}", tone, chipSize, chipSize) { goTo(i) })
                    .size(chipSize).padRight(gap)
            }
            card.add(chipsRow).width(innerW).height(chipSize).padBottom(rowGap).row()
        }

        // ---- divider
        val divider = Image(art.white)
        divider.color = Color(TutColors.GOLD.r, TutColors.GOLD.g, TutColors.GOLD.b, 0.6f)
        divider.touchable = Touchable.disabled
        card.add(divider).width(innerW).height(2f).padBottom(gap).row()

        // ---- scrolling content
        val contentW = innerW - unit * 0.6f
        val content = buildStepContent(step, contentW)
        val style = ScrollPane.ScrollPaneStyle()
        style.vScroll = art.white.tint(Color(1f, 1f, 1f, 0.07f))
        style.vScrollKnob = art.white.tint(Color(TutColors.GOLD.r, TutColors.GOLD.g, TutColors.GOLD.b, 0.8f))
        val scroll = ScrollPane(content, style)
        scroll.setScrollingDisabled(true, false)
        scroll.setOverscroll(false, false)
        scroll.setFadeScrollBars(false)
        scroll.setScrollbarsOnTop(true)
        scroll.setFlickScroll(true)
        card.add(scroll).width(innerW).expandY().fillY().minHeight(0f).prefHeight(0f).padBottom(rowGap).row()

        // ---- footer navigation
        val btnH = unit * 2.7f
        val btnW = min(unit * 7.8f, (innerW - gap * 3f) / 3f)
        val isLast = stepIndex == total - 1 && (mode == Mode.ONBOARDING || chapterIndex == chapters.size - 1)
        val showPrev = stepIndex > 0 || (mode == Mode.FREE && chapterIndex > 0)
        val footer = Table()
        if (mode == Mode.ONBOARDING) {
            footer.add(makeButton("Lewati / Skip", BtnTone.NEUTRAL, btnW, btnH) { skip() }).width(btnW).height(btnH)
        }
        footer.add().expandX().fillX()
        val prev = makeButton("Sebelumnya", BtnTone.NEUTRAL, btnW, btnH) { goPrev() }
        prev.isVisible = showPrev
        footer.add(prev).width(btnW).height(btnH).padRight(gap)
        footer.add(makeButton(if (isLast) "Selesai" else "Lanjut / Next", BtnTone.GOLD, btnW, btnH) { goNext() })
            .width(btnW).height(btnH)
        card.add(footer).width(innerW).height(btnH)

        card.setSize(cardW, cardH)
        card.setPosition(((w - cardW) / 2f).roundToInt().toFloat(), ((h - cardH) / 2f).roundToInt().toFloat())
        card.invalidateHierarchy()
        card.validate()
    }

    // ================================================================ step content

    private fun sectionHeader(text: String, color: Color): Table {
        val t = Table()
        val lw = textWidth(fontBody, text) + lh * 0.2f
        val label = Label(text, Label.LabelStyle(fontBody, Color(color)))
        label.touchable = Touchable.disabled
        t.add(label).width(lw).height(lh).left().padRight(lh * 0.5f)
        val line = Image(art.white)
        line.color = Color(color.r, color.g, color.b, 0.45f)
        line.touchable = Touchable.disabled
        t.add(line).growX().height(1f)
        return t
    }

    private fun bulletRow(text: String, width: Float, bullet: Color): Pair<Table, Float> {
        val dot = lh * 0.32f
        val dotPad = lh * 0.55f
        val textW = width - dot - dotPad
        val th = textHeight(fontBody, text, textW)
        val row = Table()
        row.top().left()
        val img = Image(art.white)
        img.color = Color(bullet)
        img.touchable = Touchable.disabled
        row.add(img).size(dot).top().padTop(lh * 0.3f).padRight(dotPad)
        row.add(wrapLabel(text, fontBody, TutColors.TEXT, textW)).width(textW).height(th)
        return Pair(row, th)
    }

    private fun tipBox(text: String, width: Float): Pair<Table, Float> {
        val boxPad = lh * 0.6f
        val textW = width - boxPad * 2f
        val textH = textHeight(fontBody, text, textW)
        val headH = lh * 1.1f
        val boxH = boxPad * 2f + headH + lh * 0.2f + textH
        val box = Table()
        box.background = art.plate(Color.valueOf("1A1507F2"), TutColors.AMBER, 6, 1.5f)
        box.pad(boxPad)
        box.top().left()
        val head = Label("TIPS", Label.LabelStyle(fontBody, Color(TutColors.AMBER)))
        head.touchable = Touchable.disabled
        box.add(head).left().height(headH).padBottom(lh * 0.2f).row()
        box.add(wrapLabel(text, fontBody, TutColors.TEXT, textW)).width(textW).height(textH).left()
        return Pair(box, boxH)
    }

    private fun buildStepContent(step: TutorialStep, cw: Float): Table {
        val t = Table()
        t.top().left()
        val gap = lh * 0.6f
        val headH = lh * 1.2f

        val titleH = textHeight(fontTitle, step.title, cw)
        t.add(wrapLabel(step.title, fontTitle, TutColors.TEXT, cw)).width(cw).height(titleH).left()
            .padBottom(gap).row()

        if (step.flowRows.isNotEmpty()) {
            t.add(sectionHeader("ALUR VISUAL", TutColors.CYAN)).width(cw).height(headH).left()
                .padBottom(gap * 0.5f).row()
            val diagram = TutFlowDiagram(art, fontBody, step.flowRows, cw)
            t.add(diagram).width(cw).height(diagram.height).left().padBottom(gap).row()
        }

        t.add(sectionHeader("PENJELASAN", TutColors.GOLD)).width(cw).height(headH).left()
            .padBottom(gap * 0.5f).row()
        val bodyH = textHeight(fontBody, step.body, cw)
        t.add(wrapLabel(step.body, fontBody, TutColors.TEXT, cw)).width(cw).height(bodyH).left()
            .padBottom(gap).row()

        if (step.details.isNotEmpty()) {
            t.add(sectionHeader("SPESIFIKASI", TutColors.EMERALD)).width(cw).height(headH).left()
                .padBottom(gap * 0.5f).row()
            for (detail in step.details) {
                val (row, rowH) = bulletRow(detail, cw, TutColors.EMERALD)
                t.add(row).width(cw).height(rowH).left().padBottom(gap * 0.35f).row()
            }
            t.add().height(gap * 0.65f).row()
        }

        val tip = step.tip
        if (tip != null) {
            val (box, boxH) = tipBox(tip, cw)
            t.add(box).width(cw).height(boxH).left().padBottom(gap).row()
        }
        return t
    }
}
