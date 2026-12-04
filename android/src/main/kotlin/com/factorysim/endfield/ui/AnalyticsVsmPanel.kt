package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.glutils.PixmapTextureData
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.Widget
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Align
import com.factorysim.endfield.core.GameMode
import com.factorysim.endfield.core.HistoricalSample
import com.factorysim.endfield.core.UiThemeState
import com.factorysim.endfield.core.V3RuntimeState
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val MAX_SAMPLES = 180

private val C_OUTPUT = Color(0.30f, 0.78f, 0.42f, 1f)
private val C_POWER = Color(0.35f, 0.68f, 0.95f, 1f)
private val C_WASTE = Color(1.00f, 0.72f, 0.18f, 1f)
private val C_DEFECT = Color(0.95f, 0.40f, 0.38f, 1f)
private val C_PROC = Color(0.62f, 0.56f, 0.90f, 1f)
private val C_NEUTRAL = Color(0.55f, 0.62f, 0.74f, 1f)

private val BG_DARK = Color(1f, 1f, 1f, 0.06f)
private val BG_LIGHT = Color(0f, 0f, 0f, 0.05f)
private val GRID_DARK = Color(1f, 1f, 1f, 0.12f)
private val GRID_LIGHT = Color(0f, 0f, 0f, 0.12f)
private val TEXT_DARK = Color(0.92f, 0.94f, 0.97f, 1f)
private val TEXT_LIGHT = Color(0.17f, 0.19f, 0.24f, 1f)
private val MUTED_DARK = Color(0.70f, 0.74f, 0.80f, 1f)
private val MUTED_LIGHT = Color(0.40f, 0.44f, 0.52f, 1f)
private val TIP_BG = Color(0.07f, 0.08f, 0.11f, 0.92f)

private val SERIES_COLORS = arrayOf(C_OUTPUT, C_POWER, C_WASTE, C_DEFECT)
private val SERIES_FLOORS = floatArrayOf(1f, 1f, 0.5f, 5f)

private val NODE_LABELS = arrayOf("Raw Input", "Processing", "Pack/QC", "Good Output", "Reject", "Waste")
private val NODE_SHORT = arrayOf("Raw", "Proc", "QC", "Good", "Reject", "Waste")
private val NODE_COL = intArrayOf(0, 1, 2, 3, 3, 3)
private val NODE_COLORS = arrayOf(C_POWER, C_NEUTRAL, C_PROC, C_OUTPUT, C_DEFECT, C_WASTE)
private val B_FROM = intArrayOf(0, 1, 1, 2, 2)
private val B_TO = intArrayOf(1, 2, 5, 3, 4)
private val B_COLORS = arrayOf(C_POWER, C_PROC, C_WASTE, C_OUTPUT, C_DEFECT)

private fun f0(v: Float): String = String.format(Locale.US, "%.0f", v)
private fun f1(v: Float): String = String.format(Locale.US, "%.1f", v)
private fun fmtQty(v: Float): String = if (v >= 10f) f0(v) else f1(v)
private fun fInt(n: Long): String = String.format(Locale.US, "%,d", n)

private fun upperTailZ(p: Double): Double {
    val t = sqrt(-2.0 * ln(p))
    val num = 2.515517 + 0.802853 * t + 0.010328 * t * t
    val den = 1.0 + 1.432788 * t + 0.189269 * t * t + 0.001308 * t * t * t
    return t - num / den
}

private fun sigmaLevel(dpmo: Double): Double {
    if (dpmo <= 0.0) return 6.0
    val p = (dpmo / 1_000_000.0).coerceIn(1e-9, 0.999999)
    val z = if (p <= 0.5) upperTailZ(p) else -upperTailZ(1.0 - p)
    return (z + 1.5).coerceIn(0.0, 6.0)
}

private object WhitePixel {
    val region: TextureRegion by lazy {
        val pm = Pixmap(2, 2, Pixmap.Format.RGBA8888)
        pm.setColor(Color.WHITE)
        pm.fill()
        TextureRegion(Texture(PixmapTextureData(pm, null, false, false, true)))
    }
}

private fun Batch.rect(x: Float, y: Float, w: Float, h: Float, c: Color, a: Float) {
    if (w <= 0f || h <= 0f) return
    setColor(c.r, c.g, c.b, c.a * a)
    draw(WhitePixel.region, x, y, w, h)
}

private fun Batch.line(x1: Float, y1: Float, x2: Float, y2: Float, th: Float, c: Color, a: Float) {
    val dx = x2 - x1
    val dy = y2 - y1
    val len = sqrt(dx * dx + dy * dy)
    if (len < 0.01f) return
    val ang = MathUtils.atan2(dy, dx) * MathUtils.radiansToDegrees
    setColor(c.r, c.g, c.b, c.a * a)
    draw(WhitePixel.region, x1, y1 - th / 2f, 0f, th / 2f, len, th, 1f, 1f, ang)
}

private class ChartText(private val font: BitmapFont, private val factor: Float) {
    private val layout = GlyphLayout()
    private val tmp = Color()
    private var ox = 1f
    private var oy = 1f

    fun begin() {
        ox = font.data.scaleX
        oy = font.data.scaleY
        font.data.setScale(ox * factor, oy * factor)
    }

    fun end() {
        font.data.setScale(ox, oy)
    }

    fun lineHeight(): Float = font.lineHeight

    fun width(s: String): Float {
        layout.setText(font, s)
        return layout.width
    }

    fun draw(batch: Batch, s: String, x: Float, yCenter: Float, c: Color, a: Float, align: Int = Align.left) {
        tmp.set(c.r, c.g, c.b, c.a * a)
        layout.setText(font, s, tmp, 0f, Align.left, false)
        val dx = when (align) {
            Align.center -> x - layout.width / 2f
            Align.right -> x - layout.width
            else -> x
        }
        font.draw(batch, layout, dx, yCenter + layout.height / 2f)
    }
}

private class MeterBar : Widget() {
    var fraction: Float = 1f
    val fill = Color(C_OUTPUT)

    override fun getPrefWidth(): Float = 100f
    override fun getPrefHeight(): Float = 8f

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val dark = UiThemeState.isDarkTheme
        batch.rect(x, y, width, height, if (dark) GRID_DARK else GRID_LIGHT, a)
        batch.rect(x, y, width * fraction.coerceIn(0f, 1f), height, fill, a)
        batch.setColor(Color.WHITE)
    }
}

private class TrendChartWidget(private val text: ChartText) : Widget() {
    var prefW: Float = 420f
    var prefH: Float = 190f
    val visibleSeries = booleanArrayOf(true, true, true, true)
    var windowCount: Int = 30
    var scrubMinute: Int? = null
    var onScrub: (HistoricalSample?) -> Unit = {}

    private val maxV = FloatArray(4)

    init {
        touchable = Touchable.enabled
        addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, lx: Float, ly: Float, pointer: Int, button: Int): Boolean {
                pick(lx)
                return true
            }

            override fun touchDragged(event: InputEvent?, lx: Float, ly: Float, pointer: Int) {
                pick(lx)
            }
        })
    }

    override fun getPrefWidth(): Float = prefW
    override fun getPrefHeight(): Float = prefH

    private fun startIndex(n: Int): Int = if (windowCount <= 0) 0 else max(0, n - windowCount)

    private fun valueOf(s: HistoricalSample, series: Int): Float = when (series) {
        0 -> s.outputPerMin
        1 -> s.powerKw
        2 -> s.wastePerMin
        else -> s.defectRatePercent
    }

    private fun scrubIndex(n: Int, start: Int): Int {
        val sm = scrubMinute ?: return -1
        val h = V3RuntimeState.history
        for (i in start until n) if (h[i].minuteMark == sm) return i
        return -1
    }

    fun scrubSample(): HistoricalSample? {
        val h = V3RuntimeState.history
        val n = h.size
        val i = scrubIndex(n, startIndex(n))
        return if (i >= 0) h[i] else null
    }

    private fun pick(lx: Float) {
        val h = V3RuntimeState.history
        val n = h.size
        val start = startIndex(n)
        val cnt = n - start
        if (cnt <= 0) return
        val pw = max(10f, width - 16f)
        val frac = ((lx - 8f) / pw).coerceIn(0f, 1f)
        val k = if (cnt == 1) 0 else MathUtils.round(frac * (cnt - 1))
        val smp = h[start + k]
        scrubMinute = smp.minuteMark
        onScrub(smp)
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val dark = UiThemeState.isDarkTheme
        val fg = if (dark) TEXT_DARK else TEXT_LIGHT
        val muted = if (dark) MUTED_DARK else MUTED_LIGHT
        batch.rect(x, y, width, height, if (dark) BG_DARK else BG_LIGHT, a)

        val hist = V3RuntimeState.history
        val n = hist.size
        val start = startIndex(n)
        val cnt = n - start

        text.begin()
        try {
            val lineH = text.lineHeight()
            val padL = 8f
            val padR = 8f
            val padT = 10f
            val padB = lineH + 8f
            val px = x + padL
            val py = y + padB
            val pw = max(10f, width - padL - padR)
            val ph = max(10f, height - padB - padT)

            val grid = if (dark) GRID_DARK else GRID_LIGHT
            for (g in 0..4) batch.rect(px, py + ph * g / 4f - 0.5f, pw, 1f, grid, a)

            if (cnt <= 0) {
                text.draw(batch, "Menunggu sampel menit pertama...", x + width / 2f, y + height / 2f, muted, a, Align.center)
                return
            }

            for (s in 0..3) maxV[s] = SERIES_FLOORS[s]
            for (i in start until n) {
                val smp = hist[i]
                for (s in 0..3) {
                    val v = valueOf(smp, s)
                    if (v > maxV[s]) maxV[s] = v
                }
            }

            for (s in 0..3) {
                if (!visibleSeries[s]) continue
                val col = SERIES_COLORS[s]
                var prevX = 0f
                var prevY = 0f
                for (k in 0 until cnt) {
                    val v = valueOf(hist[start + k], s)
                    val sx = if (cnt == 1) px + pw / 2f else px + pw * k / (cnt - 1)
                    val sy = py + ph * (v / maxV[s]).coerceIn(0f, 1f)
                    if (k > 0) batch.line(prevX, prevY, sx, sy, 2.4f, col, a)
                    if (cnt <= 40 || k == cnt - 1) batch.rect(sx - 2.5f, sy - 2.5f, 5f, 5f, col, a)
                    prevX = sx
                    prevY = sy
                }
            }

            val yl = y + padB / 2f + 1f
            text.draw(batch, "M" + hist[start].minuteMark, px, yl, muted, a, Align.left)
            if (cnt > 2) {
                val mid = cnt / 2
                text.draw(batch, "M" + hist[start + mid].minuteMark, px + pw * mid / (cnt - 1), yl, muted, a, Align.center)
            }
            if (cnt > 1) text.draw(batch, "M" + hist[n - 1].minuteMark, px + pw, yl, muted, a, Align.right)

            val si = scrubIndex(n, start)
            if (si >= 0) {
                val k = si - start
                val sx = if (cnt == 1) px + pw / 2f else px + pw * k / (cnt - 1)
                batch.rect(sx - 0.75f, py, 1.5f, ph, fg, a * 0.55f)
                val smp = hist[si]
                for (s in 0..3) {
                    if (!visibleSeries[s]) continue
                    val sy = py + ph * (valueOf(smp, s) / maxV[s]).coerceIn(0f, 1f)
                    batch.rect(sx - 4.5f, sy - 4.5f, 9f, 9f, Color.WHITE, a)
                    batch.rect(sx - 3f, sy - 3f, 6f, 6f, SERIES_COLORS[s], a)
                }
                val lines = arrayOf(
                    "Menit " + smp.minuteMark,
                    "Output " + f1(smp.outputPerMin) + "/m",
                    "Daya " + f1(smp.powerKw) + " kW",
                    "Limbah " + f1(smp.wastePerMin) + "/m",
                    "Cacat " + f1(smp.defectRatePercent) + "%"
                )
                var bw = 0f
                for (l in lines) bw = max(bw, text.width(l))
                bw += 12f
                val bh = lineH * 5f + 10f
                var bx = sx + 10f
                if (bx + bw > x + width - 2f) bx = sx - 10f - bw
                bx = max(bx, x + 2f)
                val by = y + height - bh - 4f
                batch.rect(bx, by, bw, bh, TIP_BG, a)
                for (idx in lines.indices) {
                    val c = if (idx == 0) Color.WHITE else SERIES_COLORS[idx - 1]
                    text.draw(batch, lines[idx], bx + 6f, by + bh - 5f - lineH * (idx + 0.5f), c, a, Align.left)
                }
            }
        } finally {
            text.end()
            batch.setColor(Color.WHITE)
        }
    }
}

private class SankeyWidget(private val text: ChartText) : Widget() {
    var prefW: Float = 340f
    var prefH: Float = 190f
    var windowCount: Int = 30
    var onChanged: () -> Unit = {}

    private var good = 0f
    private var reject = 0f
    private var waste = 0f
    private var total = 0f
    private var minutes = 0
    private var fromHistory = true

    private var selKind = 0
    private var selIndex = -1

    private val colX = FloatArray(4)
    private val nodeOff = FloatArray(6)
    private val nodeH = FloatArray(6)
    private val bFromOff = FloatArray(5)
    private val bToOff = FloatArray(5)
    private val bH = FloatArray(5)
    private var nodeW = 10f
    private var regionTop = 0f
    private var layoutReady = false

    init {
        touchable = Touchable.enabled
        addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, lx: Float, ly: Float, pointer: Int, button: Int): Boolean {
                pick(lx, ly)
                return true
            }
        })
    }

    override fun getPrefWidth(): Float = prefW
    override fun getPrefHeight(): Float = prefH

    private fun nodeValue(i: Int): Float = when (i) {
        0, 1 -> total
        2 -> good + reject
        3 -> good
        4 -> reject
        else -> waste
    }

    private fun bandValue(b: Int): Float = when (b) {
        0 -> total
        1 -> good + reject
        2 -> waste
        3 -> good
        else -> reject
    }

    private fun refreshData() {
        val h = V3RuntimeState.history
        val n = h.size
        var g = 0f
        var r = 0f
        var w = 0f
        var m = 0
        if (n > 0) {
            val start = if (windowCount <= 0) 0 else max(0, n - windowCount)
            for (i in start until n) {
                val s = h[i]
                g += max(0f, s.goodFlow)
                r += max(0f, s.rejectFlow)
                w += max(0f, s.wastePerMin)
            }
            m = n - start
        }
        if (g + r + w > 0f) {
            good = g
            reject = r
            waste = w
            minutes = m
            fromHistory = true
        } else {
            good = V3RuntimeState.totalGoodItems.toFloat()
            reject = V3RuntimeState.totalDefectItems.toFloat()
            var ws = 0f
            for (wm in V3RuntimeState.wasteByCoord.values) ws += wm.solidWasteStored + wm.liquidWasteStored
            waste = ws
            minutes = 0
            fromHistory = false
        }
        total = good + reject + waste
    }

    private fun visH(v: Float, k: Float): Float = if (v > 0f) max(v * k, 2f) else 0f

    private fun computeLayout() {
        val lineH = text.lineHeight()
        nodeW = 10f
        val hdrH = lineH * 2f + 6f
        regionTop = height - hdrH - 2f
        val avail = max(16f, regionTop - 4f)
        val gap = max(8f, lineH + 2f)

        var lw = 0f
        for (i in 3..5) lw = max(lw, text.width(NODE_SHORT[i] + " " + fmtQty(nodeValue(i))))
        val left = 6f
        val rightEdge = max(left + 60f, width - 6f - lw - 6f - nodeW)
        for (c in 0..3) colX[c] = left + (rightEdge - left) * c / 3f

        val k = max(0f, (avail - 2f * gap) / total)
        for (i in 0..5) nodeH[i] = visH(nodeValue(i), k)
        nodeOff[0] = 0f
        nodeOff[1] = 0f
        nodeOff[2] = 0f
        nodeOff[3] = 0f
        nodeOff[4] = nodeH[3] + gap
        nodeOff[5] = nodeH[3] + gap + nodeH[4] + gap

        for (b in 0..4) bH[b] = visH(bandValue(b), k)
        bFromOff[0] = 0f; bToOff[0] = 0f
        bFromOff[1] = 0f; bToOff[1] = 0f
        bFromOff[2] = bH[1]; bToOff[2] = nodeOff[5]
        bFromOff[3] = 0f; bToOff[3] = 0f
        bFromOff[4] = bH[3]; bToOff[4] = nodeOff[4]
        layoutReady = true
    }

    private fun isBandHighlighted(b: Int): Boolean = when (selKind) {
        1 -> B_FROM[b] == selIndex || B_TO[b] == selIndex
        2 -> b == selIndex
        else -> false
    }

    private fun isNodeHighlighted(i: Int): Boolean {
        if (selKind == 2) return i == B_FROM[selIndex] || i == B_TO[selIndex]
        if (selKind == 1) {
            if (i == selIndex) return true
            for (b in 0..4) {
                if ((B_FROM[b] == selIndex && B_TO[b] == i) || (B_TO[b] == selIndex && B_FROM[b] == i)) return true
            }
        }
        return false
    }

    private fun drawBand(batch: Batch, b: Int, alpha: Float) {
        val x0 = x + colX[NODE_COL[B_FROM[b]]] + nodeW
        val x1 = x + colX[NODE_COL[B_TO[b]]]
        val w = x1 - x0
        if (w <= 0f) return
        val steps = max(1, ceil(w / 2f).toInt())
        val sw = w / steps
        val topY = y + regionTop
        val col = B_COLORS[b]
        for (s in 0 until steps) {
            val t = (s + 0.5f) / steps
            val sm = t * t * (3f - 2f * t)
            val off = bFromOff[b] + (bToOff[b] - bFromOff[b]) * sm
            batch.rect(x0 + s * sw, topY - off - bH[b], sw + 0.6f, bH[b], col, alpha)
        }
    }

    private fun pick(lx: Float, ly: Float) {
        if (!layoutReady || total <= 0f) return
        var kind = 0
        var idx = -1
        for (i in 0..5) {
            if (nodeH[i] <= 0f) continue
            val nx = colX[NODE_COL[i]]
            val top = regionTop - nodeOff[i]
            val bot = top - nodeH[i]
            val extra = if (NODE_COL[i] == 3) 60f else 0f
            if (lx >= nx - 5f && lx <= nx + nodeW + 5f + extra && ly <= top + 4f && ly >= bot - 4f) {
                kind = 1
                idx = i
                break
            }
        }
        if (kind == 0) {
            for (b in 0..4) {
                if (bH[b] <= 0f) continue
                val x0 = colX[NODE_COL[B_FROM[b]]] + nodeW
                val x1 = colX[NODE_COL[B_TO[b]]]
                if (x1 <= x0 || lx < x0 || lx > x1) continue
                val t = (lx - x0) / (x1 - x0)
                val sm = t * t * (3f - 2f * t)
                val off = bFromOff[b] + (bToOff[b] - bFromOff[b]) * sm
                val top = regionTop - off
                if (ly <= top + 2f && ly >= top - bH[b] - 2f) {
                    kind = 2
                    idx = b
                    break
                }
            }
        }
        if (kind == selKind && idx == selIndex) {
            selKind = 0
            selIndex = -1
        } else {
            selKind = kind
            selIndex = idx
        }
        onChanged()
    }

    fun infoText(): String {
        refreshData()
        if (total <= 0f) return "Belum ada data aliran produksi."
        val src = if (fromHistory) "$minutes menit terakhir" else "total sesi"
        return when (selKind) {
            1 -> {
                val v = nodeValue(selIndex)
                NODE_LABELS[selIndex] + ": " + fmtQty(v) + " unit (" + f1(v / total * 100f) + "% dari input). Sumber: " + src
            }
            2 -> {
                val v = bandValue(selIndex)
                NODE_LABELS[B_FROM[selIndex]] + " -> " + NODE_LABELS[B_TO[selIndex]] + ": " +
                    fmtQty(v) + " unit (" + f1(v / total * 100f) + "%). Sumber: " + src
            }
            else -> "Input " + fmtQty(total) + " unit, sumber: " + src + ". Sentuh node atau aliran untuk detail."
        }
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val dark = UiThemeState.isDarkTheme
        val fg = if (dark) TEXT_DARK else TEXT_LIGHT
        val muted = if (dark) MUTED_DARK else MUTED_LIGHT
        batch.rect(x, y, width, height, if (dark) BG_DARK else BG_LIGHT, a)

        text.begin()
        try {
            refreshData()
            if (total <= 0f) {
                layoutReady = false
                text.draw(batch, "Belum ada aliran produksi", x + width / 2f, y + height / 2f, muted, a, Align.center)
                return
            }
            computeLayout()
            val lineH = text.lineHeight()
            val anySel = selKind != 0

            for (b in 0..4) {
                if (bH[b] <= 0f) continue
                val alpha = if (!anySel) 0.55f else if (isBandHighlighted(b)) 0.92f else 0.14f
                drawBand(batch, b, a * alpha)
            }

            for (i in 0..5) {
                if (nodeH[i] <= 0f) continue
                val nx = x + colX[NODE_COL[i]]
                val ny = y + regionTop - nodeOff[i] - nodeH[i]
                if (selKind == 1 && selIndex == i) {
                    batch.rect(nx - 2f, ny - 2f, nodeW + 4f, nodeH[i] + 4f, fg, a * 0.9f)
                }
                val dim = anySel && !isNodeHighlighted(i)
                batch.rect(nx, ny, nodeW, nodeH[i], NODE_COLORS[i], a * (if (dim) 0.35f else 1f))
            }

            val line1 = y + height - lineH * 0.5f - 2f
            val line2 = y + height - lineH * 1.5f - 4f
            for (c in 0..2) {
                val label = NODE_LABELS[c]
                val vstr = fmtQty(nodeValue(c)) + " u"
                val cx0 = x + colX[c] + nodeW / 2f
                val tw = max(text.width(label), text.width(vstr))
                val lo = x + tw / 2f + 2f
                val hi = x + width - tw / 2f - 2f
                val cx = if (lo <= hi) cx0.coerceIn(lo, hi) else cx0
                text.draw(batch, label, cx, line1, fg, a, Align.center)
                text.draw(batch, vstr, cx, line2, muted, a, Align.center)
            }
            val gr = good + reject
            val yieldStr = if (gr > 0f) "Yield " + f0(good / gr * 100f) + "%" else "Yield -"
            text.draw(batch, "Output", x + colX[3], line1, fg, a, Align.left)
            text.draw(batch, yieldStr, x + colX[3], line2, muted, a, Align.left)

            for (i in 3..5) {
                if (nodeH[i] <= 0f) continue
                val cy = y + regionTop - nodeOff[i] - nodeH[i] / 2f
                text.draw(batch, NODE_SHORT[i] + " " + fmtQty(nodeValue(i)), x + colX[3] + nodeW + 4f, cy, fg, a, Align.left)
            }
        } finally {
            text.end()
            batch.setColor(Color.WHITE)
        }
    }
}

class AnalyticsVsmPanel(private val uiSkin: Skin, private val onClose: () -> Unit = {}) : Table() {

    var isOpen: Boolean = false

    private val chartFont: BitmapFont = run {
        val n = listOf("small", "default").firstOrNull { uiSkin.has(it, Label.LabelStyle::class.java) } ?: "default"
        uiSkin.get(n, Label.LabelStyle::class.java).font
    }
    private val chartText = ChartText(chartFont, 0.82f)
    private val trend = TrendChartWidget(chartText)
    private val sankey = SankeyWidget(chartText)
    private val repBar = MeterBar()

    private val titleLabel = makeLabel("Analitik & VSM", "title", "default")
    private val modeChip = makeChip("Mode: Easy", "chip-sky", "small")
    private val repChip = makeChip("Reputasi 100.0%", "chip-sage", "small")
    private val dpmoChip = makeChip("DPMO 0 | Sigma -", "chip-sage", "small")
    private val yieldChip = makeChip("Yield 100.0%", "chip-sky", "small")
    private val goodChip = makeChip("Good 0", "chip-sage", "small")
    private val defectChip = makeChip("Cacat 0", "chip-sky", "small")
    private val bottleneckChip = makeChip("Bottleneck 0", "chip-sage", "small")

    private val windowOptions = intArrayOf(10, 30, 0)
    private val windowChips = arrayOf(
        makeChip("10m", "chip-lavender", "chip-sky", "small"),
        makeChip("30m", "chip-lavender", "chip-sky", "small"),
        makeChip("Semua", "chip-lavender", "chip-sky", "small")
    )
    private val liveChip = makeChip("Live", "chip-sage", "small")
    private val legendChips = arrayOf(
        makeChip("Output -", "chip-sage", "small"),
        makeChip("Daya -", "chip-sky", "small"),
        makeChip("Limbah -", "chip-peach", "small"),
        makeChip("Cacat -", "chip-coral", "small")
    )

    private val trendHint = makeLabel("", "muted", "small")
    private val sankeyInfo = makeLabel("", "small", "default")

    private lateinit var trendCell: Cell<TrendChartWidget>
    private lateinit var sankeyCell: Cell<SankeyWidget>
    private lateinit var trendHintCell: Cell<Label>
    private lateinit var sankeyInfoCell: Cell<Label>

    private var trendW = 420f
    private var sankeyW = 340f
    private var chartH = 190f
    private var windowCount = 30
    private var statTimer = 0f
    private var dirty = true

    init {
        touchable = Touchable.enabled
        isVisible = false
        try {
            val bg: Drawable = uiSkin.getDrawable("panel-strong")
            background(bg)
        } catch (e: Exception) {
        }
        pad(12f)

        trendHint.setWrap(true)
        sankeyInfo.setWrap(true)

        trend.onScrub = {
            dirty = true
            refreshStats()
        }
        sankey.onChanged = { sankeyInfo.setText(sankey.infoText()) }

        val header = Table()
        header.add(titleLabel).left().expandX().fillX()
        header.add(modeChip).padRight(8f)
        header.add(makeCloseButton())
        add(header).growX().colspan(2).row()

        val kpi = Table()
        kpi.defaults().padRight(4f)
        kpi.add(repChip)
        kpi.add(dpmoChip)
        kpi.add(yieldChip)
        kpi.add(goodChip)
        kpi.add(defectChip)
        kpi.add(bottleneckChip)
        kpi.add().expandX()
        add(kpi).left().growX().colspan(2).padTop(6f).row()

        add(repBar).growX().height(8f).colspan(2).padTop(6f).row()

        val controls = Table()
        for (i in windowChips.indices) {
            val opt = windowOptions[i]
            windowChips[i].touchable = Touchable.enabled
            windowChips[i].addListener(object : ClickListener() {
                override fun clicked(event: InputEvent?, x: Float, y: Float) {
                    setWindow(opt)
                }
            })
            controls.add(windowChips[i]).padRight(4f)
        }
        liveChip.touchable = Touchable.enabled
        liveChip.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent?, x: Float, y: Float) {
                trend.scrubMinute = null
                dirty = true
                refreshStats()
            }
        })
        controls.add(liveChip).padRight(10f)
        controls.add().expandX()
        for (s in legendChips.indices) {
            val chip = legendChips[s]
            chip.touchable = Touchable.enabled
            chip.addListener(object : ClickListener() {
                override fun clicked(event: InputEvent?, x: Float, y: Float) {
                    trend.visibleSeries[s] = !trend.visibleSeries[s]
                    chip.color.a = if (trend.visibleSeries[s]) 1f else 0.4f
                }
            })
            controls.add(chip).padLeft(4f)
        }
        add(controls).growX().colspan(2).padTop(8f).row()

        trendCell = add(trend).size(trendW, chartH).padTop(6f).padRight(8f).top()
        sankeyCell = add(sankey).size(sankeyW, chartH).padTop(6f).top()
        row()
        trendHintCell = add(trendHint).width(trendW).left().top().padTop(4f).padRight(8f)
        sankeyInfoCell = add(sankeyInfo).width(sankeyW).left().top().padTop(4f)
        row()

        setWindow(30)
        refreshStats()
        pack()
    }

    fun recordMinuteSample(sample: HistoricalSample) {
        val h = V3RuntimeState.history
        if (h.isNotEmpty() && h[h.size - 1].minuteMark == sample.minuteMark) {
            h[h.size - 1] = sample
        } else {
            h.add(sample)
        }
        while (h.size > MAX_SAMPLES) h.removeAt(0)
        dirty = true
    }

    fun show() {
        isOpen = true
        isVisible = true
        touchable = Touchable.enabled
        clearActions()
        color.a = 0f
        addAction(Actions.fadeIn(0.18f))
        dirty = true
        statTimer = 0f
        refreshStats()
        toFront()
    }

    fun hide() {
        if (!isOpen && !isVisible) return
        isOpen = false
        touchable = Touchable.disabled
        clearActions()
        addAction(Actions.sequence(Actions.fadeOut(0.15f), Actions.run(Runnable { isVisible = false })))
    }

    fun resize(stageWidth: Float, stageHeight: Float, center: Boolean = true) {
        val availW = min(max(stageWidth - 24f, 320f), 860f)
        val inner = availW - 24f
        trendW = max(150f, inner * 0.56f - 4f)
        sankeyW = max(130f, inner * 0.44f - 4f)
        chartH = (stageHeight - 230f).coerceIn(110f, 260f)
        trend.prefW = trendW
        trend.prefH = chartH
        sankey.prefW = sankeyW
        sankey.prefH = chartH
        trendCell.size(trendW, chartH)
        sankeyCell.size(sankeyW, chartH)
        trendHintCell.width(trendW)
        sankeyInfoCell.width(sankeyW)
        invalidateHierarchy()
        pack()
        if (center) {
            setPosition(
                MathUtils.round((stageWidth - width) / 2f).toFloat(),
                MathUtils.round((stageHeight - height) / 2f).toFloat()
            )
        }
    }

    override fun act(delta: Float) {
        super.act(delta)
        if (!isOpen) return
        statTimer += delta
        if (dirty || statTimer >= 0.4f) {
            statTimer = 0f
            dirty = false
            refreshStats()
        }
    }

    private fun setWindow(count: Int) {
        windowCount = count
        trend.windowCount = count
        sankey.windowCount = count
        for (i in windowChips.indices) {
            windowChips[i].color.a = if (windowOptions[i] == count) 1f else 0.45f
        }
        dirty = true
        refreshStats()
    }

    private fun refreshStats() {
        val s = V3RuntimeState

        modeChip.setText("Mode: " + s.gameMode.label)
        applyChipStyle(
            modeChip,
            when (s.gameMode) {
                GameMode.EASY -> "chip-sage"
                GameMode.MEDIUM -> "chip-peach"
                GameMode.HARDCORE -> "chip-coral"
            },
            "small"
        )

        val rep = s.factoryReputation.coerceIn(0f, 100f)
        repChip.setText("Reputasi " + f1(rep) + "%")
        applyChipStyle(repChip, if (rep >= 80f) "chip-sage" else if (rep >= 50f) "chip-peach" else "chip-coral", "small")
        repBar.fraction = rep / 100f
        repBar.fill.set(if (rep >= 80f) C_OUTPUT else if (rep >= 50f) C_WASTE else C_DEFECT)

        val good = s.totalGoodItems
        val bad = s.totalDefectItems
        val tot = good + bad
        if (tot > 0) {
            val dpmo = bad.toDouble() / tot.toDouble() * 1_000_000.0
            val sigma = sigmaLevel(dpmo)
            val sigStr = if (dpmo <= 0.0) "6.0+" else f1(sigma.toFloat())
            dpmoChip.setText("DPMO " + fInt(Math.round(dpmo)) + " | Sigma " + sigStr)
            applyChipStyle(dpmoChip, if (sigma >= 4.0) "chip-sage" else if (sigma >= 3.0) "chip-peach" else "chip-coral", "small")
            yieldChip.setText("Yield " + f1(good.toFloat() / tot * 100f) + "%")
        } else {
            dpmoChip.setText("DPMO 0 | Sigma -")
            applyChipStyle(dpmoChip, "chip-sage", "small")
            yieldChip.setText("Yield 100.0%")
        }
        goodChip.setText("Good " + fInt(good.toLong()))
        defectChip.setText("Cacat " + fInt(bad.toLong()))
        applyChipStyle(defectChip, if (bad > 0) "chip-coral" else "chip-sky", "small")
        val bn = s.activeBottleneckCount
        bottleneckChip.setText("Bottleneck $bn")
        applyChipStyle(bottleneckChip, if (bn <= 0) "chip-sage" else if (bn <= 2) "chip-peach" else "chip-coral", "small")

        val scrub = trend.scrubSample()
        val ref = scrub ?: (if (s.history.isNotEmpty()) s.history[s.history.size - 1] else null)
        if (ref != null) {
            legendChips[0].setText("Output " + f1(ref.outputPerMin) + "/m")
            legendChips[1].setText("Daya " + f1(ref.powerKw) + " kW")
            legendChips[2].setText("Limbah " + f1(ref.wastePerMin) + "/m")
            legendChips[3].setText("Cacat " + f1(ref.defectRatePercent) + "%")
        } else {
            legendChips[0].setText("Output -")
            legendChips[1].setText("Daya -")
            legendChips[2].setText("Limbah -")
            legendChips[3].setText("Cacat -")
        }

        trendHint.setText(
            if (scrub != null) "Menit " + scrub.minuteMark + " dipilih. Sentuh Live untuk kembali ke data terbaru."
            else "Tiap garis memakai skala sendiri (0 sampai maks). Sentuh grafik untuk nilai per menit."
        )
        sankeyInfo.setText(sankey.infoText())
    }

    private fun makeLabel(text: String, vararg styles: String): Label {
        for (st in styles) {
            if (uiSkin.has(st, Label.LabelStyle::class.java)) return Label(text, uiSkin, st)
        }
        return Label(text, uiSkin)
    }

    private fun makeChip(text: String, vararg styles: String): Label {
        val l = makeLabel(text, *styles)
        l.setAlignment(Align.center)
        return l
    }

    private fun applyChipStyle(label: Label, vararg styles: String) {
        for (st in styles) {
            if (uiSkin.has(st, Label.LabelStyle::class.java)) {
                val style = uiSkin.get(st, Label.LabelStyle::class.java)
                if (label.style !== style) label.style = style
                return
            }
        }
    }

    private fun makeCloseButton(): Actor {
        val btn: Actor = if (uiSkin.has("pill-coral", Label.LabelStyle::class.java)) {
            val l = Label("Tutup", uiSkin, "pill-coral")
            l.setAlignment(Align.center)
            l
        } else if (uiSkin.has("pill-coral", TextButton.TextButtonStyle::class.java)) {
            TextButton("Tutup", uiSkin, "pill-coral")
        } else {
            makeChip("Tutup", "chip-coral", "small")
        }
        btn.touchable = Touchable.enabled
        btn.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent?, x: Float, y: Float) {
                hide()
                onClose()
            }
        })
        return btn
    }
}
