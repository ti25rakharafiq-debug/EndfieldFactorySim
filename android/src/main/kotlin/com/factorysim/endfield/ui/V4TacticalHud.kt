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
import com.badlogic.gdx.scenes.scene2d.Stage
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
import com.badlogic.gdx.utils.Scaling
import com.factorysim.endfield.core.*
import com.factorysim.endfield.render.*
import com.factorysim.endfield.world.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class TacTone { NEUTRAL, CYAN, AMBER, EMERALD, RED }
internal enum class TacEdge { NONE, TOP, BOTTOM, LEFT }
internal enum class TacCategory(val label: String, val tone: TacTone) {
    LOGISTIK("Logistik", TacTone.CYAN),
    PRODUKSI("Produksi", TacTone.AMBER),
    UTILITAS("Utilitas", TacTone.EMERALD)
}

/** Tiny supersampled vector-style glyph painter (unit coordinates 0..1). */
private class TacGlyph(private val p: Pixmap) {
    private val s = p.width.toFloat()
    var ox = 0f
    var oy = 0f
    var sc = 1f
    private fun gx(v: Float): Int = ((ox + v * sc) * s).roundToInt()
    private fun gy(v: Float): Int = ((oy + v * sc) * s).roundToInt()
    private fun gl(v: Float): Int = max(1, (v * sc * s).roundToInt())
    fun solid() { p.setColor(1f, 1f, 1f, 1f) }
    fun erase() { p.setColor(0f, 0f, 0f, 0f) }
    fun rect(x: Float, y: Float, w: Float, h: Float) { p.fillRectangle(gx(x), gy(y), gl(w), gl(h)) }
    fun circle(cx: Float, cy: Float, r: Float) { p.fillCircle(gx(cx), gy(cy), gl(r)) }
    fun tri(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        p.fillTriangle(gx(x1), gy(y1), gx(x2), gy(y2), gx(x3), gy(y3))
    }
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, t: Float) {
        val ax = gx(x1).toFloat()
        val ay = gy(y1).toFloat()
        val bx = gx(x2).toFloat()
        val by = gy(y2).toFloat()
        val steps = max(1, hypot(bx - ax, by - ay).roundToInt())
        val r = max(1, gl(t) / 2)
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            p.fillCircle((ax + (bx - ax) * f).roundToInt(), (ay + (by - ay) * f).roundToInt(), r)
        }
    }
    fun ring(cx: Float, cy: Float, r: Float, t: Float) {
        solid(); circle(cx, cy, r); erase(); circle(cx, cy, r - t); solid()
    }
}

private val GEN_ANY = arrayOf("generat", "genkw", "supply", "poweroutput", "powerproduc")
private val GEN_NONE = arrayOf("batt", "consum", "used", "demand", "load", "item", "permin", "oee", "waste", "defect", "throughput", "cap", "max")
private val USED_ANY = arrayOf("powerused", "usedkw", "used", "consum", "demand", "powerload", "loadkw")
private val USED_NONE = arrayOf("batt", "item", "waste", "defect", "permin")
private val BATT_ANY = arrayOf("batt")
private val BATT_NONE = arrayOf("capacity", "max", "cap")
private val BATT_CAP_ANY = arrayOf("batterycap", "battcap", "batterymax", "battmax")
private val OEE_ANY = arrayOf("oee")
private val OEE_NONE = arrayOf("target", "goal", "best", "worst")
private val TP_ANY = arrayOf("throughput", "permin", "perminute", "itemsperm", "ipm")
private val NO_TOKENS = arrayOf<String>()

/** Reads numeric telemetry out of FactoryStatus by reflection (field names are not part of the frozen contract). */
private object TacStatusReader {
    fun collect(source: Any?, prefix: String, depth: Int, out: LinkedHashMap<String, Float>) {
        if (source == null || depth > 1) return
        val cls = source.javaClass
        try {
            for (m in cls.methods) {
                if (m.parameterTypes.isNotEmpty() || m.declaringClass == Any::class.java) continue
                val n = m.name
                val key = when {
                    n == "getClass" -> continue
                    n.startsWith("get") && n.length > 3 -> n.substring(3)
                    n.startsWith("is") && n.length > 2 -> n.substring(2)
                    else -> continue
                }
                val r = try { m.invoke(source) } catch (e: Throwable) { null }
                accept(prefix + key, r, depth, out)
            }
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    val r = try {
                        f.isAccessible = true
                        f.get(source)
                    } catch (e: Throwable) {
                        null
                    }
                    accept(prefix + f.name, r, depth, out)
                }
                c = c.superclass
            }
        } catch (e: Throwable) {
        }
    }

    private fun accept(key: String, r: Any?, depth: Int, out: LinkedHashMap<String, Float>) {
        if (r == null) return
        if (r is Number) {
            val v = r.toFloat()
            if (!v.isNaN() && !out.containsKey(key)) out[key] = v
            return
        }
        if (depth < 1 && r.javaClass.name.startsWith("com.factorysim")) collect(r, "$key.", depth + 1, out)
    }

    fun find(map: Map<String, Float>, any: Array<String>, none: Array<String>): Pair<Float, String>? {
        for ((k, v) in map) {
            val lk = k.lowercase().replace(".", "").replace("_", "")
            var bad = false
            for (n in none) {
                if (lk.contains(n)) { bad = true; break }
            }
            if (bad) continue
            for (a in any) {
                if (lk.contains(a)) return Pair(v, k)
            }
        }
        return null
    }
}

internal object TacticalArt {
    val TEXT: Color = Color.valueOf("E8EEF5FF")
    val MUTED: Color = Color.valueOf("8A97A8FF")
    val AMBER: Color = Color.valueOf("FFB020FF")
    val CYAN: Color = Color.valueOf("22D3EEFF")
    val EMERALD: Color = Color.valueOf("34D399FF")
    val RED: Color = Color.valueOf("FF5A4FFF")
    val GRAY: Color = Color.valueOf("6B7685FF")
    val PANEL: Color = Color.valueOf("11161EE0")
    val PANEL_SOLID: Color = Color.valueOf("11161EF5")
    val CARD: Color = Color.valueOf("19212CF2")
    val TRACK: Color = Color.valueOf("0A0E14F0")
    val EDGE: Color = Color.valueOf("2B3645FF")

    fun toneColor(tone: TacTone): Color = when (tone) {
        TacTone.NEUTRAL -> TEXT
        TacTone.CYAN -> CYAN
        TacTone.AMBER -> AMBER
        TacTone.EMERALD -> EMERALD
        TacTone.RED -> RED
    }

    fun toneFill(tone: TacTone, pressed: Boolean): Color = when (tone) {
        TacTone.NEUTRAL -> Color.valueOf(if (pressed) "121923F5" else "1B2430F2")
        TacTone.CYAN -> Color.valueOf(if (pressed) "082A32F5" else "0E3A44F2")
        TacTone.AMBER -> Color.valueOf(if (pressed) "2E2108F5" else "3F2E0BF2")
        TacTone.EMERALD -> Color.valueOf(if (pressed) "092D21F5" else "0E3D2DF2")
        TacTone.RED -> Color.valueOf(if (pressed) "2F1014F5" else "40161AF2")
    }

    fun toneEdge(tone: TacTone): Color = when (tone) {
        TacTone.NEUTRAL -> Color.valueOf("2E3B4CFF")
        TacTone.CYAN -> Color.valueOf("22D3EEE0")
        TacTone.AMBER -> Color.valueOf("FFB020E0")
        TacTone.EMERALD -> Color.valueOf("34D399E0")
        TacTone.RED -> Color.valueOf("FF5A4FE0")
    }

    // ------------------------------------------------------------------ fonts

    fun fontBody(skin: Skin): BitmapFont = pickFont(skin, "font-body")
    fun fontSmall(skin: Skin): BitmapFont = pickFont(skin, "font-small")

    private fun pickFont(skin: Skin, preferred: String): BitmapFont {
        if (skin.has(preferred, BitmapFont::class.java)) return skin.get(preferred, BitmapFont::class.java)
        if (skin.has("default", Label.LabelStyle::class.java)) return skin.get("default", Label.LabelStyle::class.java).font
        if (skin.has("default", BitmapFont::class.java)) return skin.get("default", BitmapFont::class.java)
        val existing = skin.getAll(BitmapFont::class.java)?.values()?.firstOrNull()
        if (existing != null) return existing
        val created = BitmapFont()
        skin.add("v4-font", created, BitmapFont::class.java)
        return created
    }

    fun labelStyle(font: BitmapFont, color: Color): Label.LabelStyle = Label.LabelStyle(font, Color(color))

    // ------------------------------------------------------------------ drawables

    fun whiteRegion(skin: Skin): TextureRegionDrawable {
        val key = "v4-white"
        val texture = if (skin.has(key, Texture::class.java)) {
            skin.get(key, Texture::class.java)
        } else {
            val pm = Pixmap(4, 4, Pixmap.Format.RGBA8888)
            pm.setColor(Color.WHITE)
            pm.fill()
            val created = Texture(pm)
            pm.dispose()
            skin.add(key, created, Texture::class.java)
            created
        }
        return TextureRegionDrawable(TextureRegion(texture))
    }

    fun slate(skin: Skin, fill: Color, edge: Color, accent: Color?, side: TacEdge, radius: Int): NinePatchDrawable {
        val key = "v4s-$fill-$edge-${accent ?: "none"}-$side-$radius"
        val texture = if (skin.has(key, Texture::class.java)) {
            skin.get(key, Texture::class.java)
        } else {
            val created = makeSlate(fill, edge, accent, side, radius)
            skin.add(key, created, Texture::class.java)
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

    private fun makeSlate(fill: Color, edge: Color, accent: Color?, side: TacEdge, radius: Int): Texture {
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
                var base = fill
                if (d > -1.5f) {
                    base = edge
                } else if (accent != null) {
                    val onAccent = when (side) {
                        TacEdge.TOP -> py in 2..4
                        TacEdge.BOTTOM -> py in (size - 5)..(size - 3)
                        TacEdge.LEFT -> px in 2..4
                        TacEdge.NONE -> false
                    }
                    if (onAccent) base = accent
                }
                pm.drawPixel(px, py, Color.rgba8888(base.r, base.g, base.b, base.a * cov))
            }
        }
        val texture = Texture(pm)
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        pm.dispose()
        return texture
    }

    // ------------------------------------------------------------------ icons

    fun icon(skin: Skin, name: String): TextureRegionDrawable {
        val key = "v4i-$name"
        val texture = if (skin.has(key, Texture::class.java)) {
            skin.get(key, Texture::class.java)
        } else {
            val created = makeIcon(name)
            skin.add(key, created, Texture::class.java)
            created
        }
        return TextureRegionDrawable(TextureRegion(texture))
    }

    private fun makeIcon(name: String): Texture {
        val big = Pixmap(128, 128, Pixmap.Format.RGBA8888)
        big.blending = Pixmap.Blending.None
        big.setColor(0f, 0f, 0f, 0f)
        big.fill()
        val g = TacGlyph(big)
        g.solid()
        paint(g, name)
        val small = Pixmap(64, 64, Pixmap.Format.RGBA8888)
        small.blending = Pixmap.Blending.None
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                var a = 0
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        a += big.getPixel(x * 2 + dx, y * 2 + dy) and 0xFF
                    }
                }
                val avg = (a / 4).coerceIn(0, 255)
                small.drawPixel(x, y, (255 shl 24) or (255 shl 16) or (255 shl 8) or avg)
            }
        }
        val texture = Texture(small)
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        big.dispose()
        small.dispose()
        return texture
    }

    private fun boltShape(g: TacGlyph) {
        g.tri(0.62f, 0.04f, 0.22f, 0.56f, 0.54f, 0.56f)
        g.tri(0.46f, 0.44f, 0.78f, 0.44f, 0.38f, 0.96f)
    }

    private fun paint(g: TacGlyph, name: String) {
        when (name) {
            "bolt" -> boltShape(g)
            "help" -> {
                g.line(0.30f, 0.32f, 0.35f, 0.19f, 0.12f); g.line(0.35f, 0.19f, 0.50f, 0.13f, 0.12f)
                g.line(0.50f, 0.13f, 0.65f, 0.19f, 0.12f); g.line(0.65f, 0.19f, 0.70f, 0.32f, 0.12f)
                g.line(0.70f, 0.32f, 0.65f, 0.44f, 0.12f); g.line(0.65f, 0.44f, 0.50f, 0.55f, 0.12f)
                g.line(0.50f, 0.55f, 0.50f, 0.64f, 0.12f); g.circle(0.50f, 0.84f, 0.08f)
            }
            "battery" -> {
                g.rect(0.10f, 0.30f, 0.72f, 0.40f); g.rect(0.82f, 0.42f, 0.08f, 0.16f)
                g.erase(); g.rect(0.16f, 0.36f, 0.60f, 0.28f)
                g.solid(); g.rect(0.20f, 0.40f, 0.14f, 0.20f); g.rect(0.38f, 0.40f, 0.14f, 0.20f); g.rect(0.56f, 0.40f, 0.16f, 0.20f)
            }
            "gauge" -> {
                g.circle(0.5f, 0.62f, 0.40f)
                g.erase(); g.circle(0.5f, 0.62f, 0.29f); g.rect(0f, 0.62f, 1f, 0.5f)
                g.solid(); g.rect(0.10f, 0.62f, 0.80f, 0.07f)
                g.line(0.5f, 0.62f, 0.72f, 0.34f, 0.09f); g.circle(0.5f, 0.62f, 0.08f)
            }
            "flow" -> {
                g.line(0.18f, 0.20f, 0.46f, 0.50f, 0.11f); g.line(0.46f, 0.50f, 0.18f, 0.80f, 0.11f)
                g.line(0.50f, 0.20f, 0.78f, 0.50f, 0.11f); g.line(0.78f, 0.50f, 0.50f, 0.80f, 0.11f)
            }
            "heat" -> {
                val c = floatArrayOf(0.2f, 0.5f, 0.8f)
                val r = arrayOf(
                    floatArrayOf(0.07f, 0.10f, 0.07f),
                    floatArrayOf(0.10f, 0.16f, 0.10f),
                    floatArrayOf(0.07f, 0.10f, 0.07f)
                )
                for (iy in 0..2) for (ix in 0..2) g.circle(c[ix], c[iy], r[iy][ix])
            }
            "chart" -> {
                g.rect(0.14f, 0.52f, 0.17f, 0.36f); g.rect(0.41f, 0.30f, 0.17f, 0.58f); g.rect(0.68f, 0.12f, 0.17f, 0.76f)
                g.rect(0.08f, 0.90f, 0.84f, 0.05f)
            }
            "menu" -> {
                g.line(0.18f, 0.24f, 0.82f, 0.24f, 0.10f); g.line(0.18f, 0.50f, 0.82f, 0.50f, 0.10f); g.line(0.18f, 0.76f, 0.82f, 0.76f, 0.10f)
            }
            "chevron_up" -> { g.line(0.20f, 0.65f, 0.50f, 0.35f, 0.12f); g.line(0.50f, 0.35f, 0.80f, 0.65f, 0.12f) }
            "chevron_down" -> { g.line(0.20f, 0.35f, 0.50f, 0.65f, 0.12f); g.line(0.50f, 0.65f, 0.80f, 0.35f, 0.12f) }
            "rotate" -> {
                g.circle(0.5f, 0.5f, 0.36f)
                g.erase(); g.circle(0.5f, 0.5f, 0.24f); g.tri(0.5f, 0.5f, 0.98f, 0.05f, 0.98f, 0.5f)
                g.solid(); g.tri(0.60f, 0.02f, 0.60f, 0.44f, 0.94f, 0.23f)
            }
            "close" -> { g.line(0.22f, 0.22f, 0.78f, 0.78f, 0.12f); g.line(0.78f, 0.22f, 0.22f, 0.78f, 0.12f) }
            "gear" -> {
                g.circle(0.5f, 0.5f, 0.27f)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val cx = cos(a).toFloat()
                    val cy = sin(a).toFloat()
                    g.line(0.5f + cx * 0.28f, 0.5f + cy * 0.28f, 0.5f + cx * 0.42f, 0.5f + cy * 0.42f, 0.14f)
                }
                g.erase(); g.circle(0.5f, 0.5f, 0.11f)
            }
            "wrench" -> {
                g.line(0.24f, 0.76f, 0.62f, 0.38f, 0.15f); g.circle(0.68f, 0.32f, 0.22f); g.circle(0.22f, 0.78f, 0.09f)
                g.erase(); g.tri(0.70f, 0.30f, 1.0f, 0.08f, 1.0f, 0.34f)
            }
            "save" -> {
                g.rect(0.14f, 0.14f, 0.72f, 0.72f)
                g.erase(); g.rect(0.30f, 0.14f, 0.34f, 0.24f); g.rect(0.28f, 0.54f, 0.44f, 0.32f)
                g.solid(); g.rect(0.34f, 0.62f, 0.32f, 0.07f); g.rect(0.34f, 0.74f, 0.32f, 0.07f)
            }
            "trash" -> {
                g.rect(0.26f, 0.34f, 0.48f, 0.54f); g.rect(0.18f, 0.22f, 0.64f, 0.08f); g.rect(0.40f, 0.12f, 0.20f, 0.10f)
                g.erase(); g.rect(0.36f, 0.44f, 0.07f, 0.36f); g.rect(0.57f, 0.44f, 0.07f, 0.36f)
            }
            "user" -> {
                g.circle(0.5f, 0.30f, 0.17f); g.rect(0.28f, 0.24f, 0.44f, 0.06f); g.circle(0.5f, 0.95f, 0.34f)
            }
            "robot" -> {
                g.rect(0.16f, 0.84f, 0.68f, 0.09f)
                g.line(0.5f, 0.84f, 0.36f, 0.48f, 0.11f); g.line(0.36f, 0.48f, 0.66f, 0.30f, 0.11f)
                g.circle(0.36f, 0.48f, 0.10f); g.circle(0.5f, 0.84f, 0.09f)
                g.line(0.66f, 0.30f, 0.82f, 0.20f, 0.08f); g.line(0.66f, 0.30f, 0.84f, 0.38f, 0.08f)
            }
            "check" -> { g.line(0.20f, 0.55f, 0.42f, 0.76f, 0.12f); g.line(0.42f, 0.76f, 0.82f, 0.28f, 0.12f) }
            "template" -> {
                g.rect(0.12f, 0.12f, 0.34f, 0.34f); g.rect(0.54f, 0.12f, 0.34f, 0.34f)
                g.rect(0.12f, 0.54f, 0.34f, 0.34f); g.rect(0.54f, 0.54f, 0.34f, 0.34f)
            }
            "sound" -> {
                g.ring(0.5f, 0.5f, 0.30f, 0.07f)
                g.erase(); g.rect(0f, 0f, 0.5f, 1f)
                g.solid(); g.rect(0.12f, 0.38f, 0.14f, 0.24f)
                g.tri(0.26f, 0.38f, 0.26f, 0.62f, 0.48f, 0.80f); g.tri(0.26f, 0.38f, 0.48f, 0.20f, 0.48f, 0.80f)
            }
            "music" -> {
                g.circle(0.32f, 0.76f, 0.14f); g.line(0.44f, 0.76f, 0.44f, 0.20f, 0.08f); g.line(0.44f, 0.20f, 0.78f, 0.36f, 0.10f)
            }
            "box_in" -> {
                g.rect(0.12f, 0.40f, 0.76f, 0.50f)
                g.erase(); g.rect(0.20f, 0.48f, 0.60f, 0.34f)
                g.solid(); g.line(0.5f, 0.06f, 0.5f, 0.60f, 0.10f); g.tri(0.30f, 0.46f, 0.70f, 0.46f, 0.5f, 0.74f)
            }
            "box_out" -> {
                g.rect(0.12f, 0.40f, 0.76f, 0.50f)
                g.erase(); g.rect(0.20f, 0.48f, 0.60f, 0.34f)
                g.solid(); g.line(0.5f, 0.74f, 0.5f, 0.22f, 0.10f); g.tri(0.30f, 0.30f, 0.70f, 0.30f, 0.5f, 0.02f)
            }
            "conveyor" -> {
                g.rect(0.14f, 0.56f, 0.72f, 0.20f); g.circle(0.16f, 0.66f, 0.12f); g.circle(0.84f, 0.66f, 0.12f)
                g.erase(); g.circle(0.16f, 0.66f, 0.045f); g.circle(0.84f, 0.66f, 0.045f)
                g.solid(); g.line(0.16f, 0.32f, 0.58f, 0.32f, 0.09f); g.tri(0.56f, 0.16f, 0.56f, 0.48f, 0.86f, 0.32f)
            }
            "crusher" -> {
                g.tri(0.12f, 0.12f, 0.88f, 0.12f, 0.50f, 0.52f)
                g.ring(0.35f, 0.74f, 0.17f, 0.06f); g.ring(0.65f, 0.74f, 0.17f, 0.06f)
                g.circle(0.35f, 0.74f, 0.05f); g.circle(0.65f, 0.74f, 0.05f)
            }
            "smelter" -> {
                g.rect(0.16f, 0.34f, 0.60f, 0.56f); g.rect(0.60f, 0.10f, 0.12f, 0.26f)
                g.erase(); g.rect(0.34f, 0.62f, 0.24f, 0.28f); g.circle(0.46f, 0.62f, 0.12f)
                g.solid(); g.tri(0.46f, 0.60f, 0.37f, 0.88f, 0.55f, 0.88f)
            }
            "solar" -> {
                g.rect(0.10f, 0.50f, 0.80f, 0.36f)
                g.erase(); g.rect(0.36f, 0.50f, 0.03f, 0.36f); g.rect(0.61f, 0.50f, 0.03f, 0.36f); g.rect(0.10f, 0.66f, 0.80f, 0.03f)
                g.solid(); g.circle(0.5f, 0.26f, 0.11f)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val cx = cos(a).toFloat()
                    val cy = sin(a).toFloat()
                    g.line(0.5f + cx * 0.18f, 0.26f + cy * 0.18f, 0.5f + cx * 0.27f, 0.26f + cy * 0.27f, 0.05f)
                }
            }
            "pole" -> {
                g.line(0.5f, 0.10f, 0.5f, 0.94f, 0.09f); g.line(0.22f, 0.28f, 0.78f, 0.28f, 0.08f); g.line(0.32f, 0.48f, 0.68f, 0.48f, 0.08f)
                g.circle(0.22f, 0.28f, 0.06f); g.circle(0.78f, 0.28f, 0.06f)
            }
            "substation" -> {
                g.rect(0.16f, 0.42f, 0.68f, 0.48f)
                g.line(0.32f, 0.42f, 0.32f, 0.14f, 0.07f); g.line(0.68f, 0.42f, 0.68f, 0.14f, 0.07f)
                g.circle(0.32f, 0.12f, 0.06f); g.circle(0.68f, 0.12f, 0.06f)
                g.erase()
                g.ox = 0.34f; g.oy = 0.50f; g.sc = 0.32f
                boltShape(g)
                g.ox = 0f; g.oy = 0f; g.sc = 1f
                g.solid()
            }
            else -> paint(g, "gear")
        }
    }

    // ------------------------------------------------------------------ machine metadata

    fun prettify(raw: String): String =
        raw.split('_', ' ').filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.substring(0, 1).uppercase() + w.substring(1).lowercase() }

    fun categoryOf(type: MachineType): TacCategory {
        val n = type.name
        return when {
            n.contains("POWER") || n.contains("SOLAR") || n.contains("SUBSTATION") ||
                n.contains("BATTERY") || n.contains("GENERATOR") -> TacCategory.UTILITAS
            n.contains("CONVEY") || n.contains("BELT") || n.contains("STORAGE") || n.contains("SPLIT") ||
                n.contains("MERGE") || n.contains("JUNCTION") || n.contains("SORT") || n.contains("ROUTER") ||
                n.contains("BRIDGE") -> TacCategory.LOGISTIK
            else -> TacCategory.PRODUKSI
        }
    }

    fun iconFor(type: MachineType): String {
        val n = type.name
        return when {
            n.contains("CRUSH") || n.contains("GRIND") || n.contains("MILL") -> "crusher"
            n.contains("SMELT") || n.contains("FURNACE") || n.contains("FOUNDRY") || n.contains("KILN") -> "smelter"
            n.contains("CONVEY") || n.contains("BELT") -> "conveyor"
            n.contains("SOLAR") -> "solar"
            n.contains("SUBSTATION") -> "substation"
            n.contains("POLE") -> "pole"
            n.contains("BATTERY") -> "battery"
            n.contains("GENERATOR") || n.contains("POWER") -> "bolt"
            n.contains("STORAGE") && n.contains("OUT") -> "box_out"
            n.contains("STORAGE") -> "box_in"
            n.contains("SPLIT") || n.contains("MERGE") || n.contains("JUNCTION") || n.contains("ROUTER") || n.contains("SORT") -> "flow"
            n.contains("ASSEMBL") || n.contains("PACK") || n.contains("CRAFT") -> "template"
            else -> "gear"
        }
    }
}

/**
 * Simulation speed presets shared by the HUD speed button and the mod menu.
 * 0.0x is a full pause; every preset writes straight into CheatFlags.simSpeedMultiplier.
 */
internal object TacSimSpeed {
    val STEPS: List<Float> = listOf(0.0f, 0.5f, 1.0f, 1.5f, 2.0f, 3.0f)
    private const val EPS = 0.01f
    private const val PAUSE_BELOW = 0.001f

    private fun sane(speed: Float): Float = if (speed.isNaN() || speed.isInfinite()) 1f else max(0f, speed)

    fun indexOf(speed: Float): Int {
        val s = sane(speed)
        return STEPS.indexOfFirst { abs(it - s) < EPS }
    }

    /** Next preset in the cycle; an off-preset value (for example 0.45x) snaps up to the next larger preset. */
    fun next(speed: Float): Float {
        val s = sane(speed)
        val idx = indexOf(s)
        if (idx >= 0) return STEPS[(idx + 1) % STEPS.size]
        return STEPS.firstOrNull { it > s + EPS } ?: STEPS.first()
    }

    fun isPaused(speed: Float): Boolean = sane(speed) < PAUSE_BELOW

    fun label(speed: Float): String {
        val s = sane(speed)
        if (s < PAUSE_BELOW) return "PAUSE 0.0x"
        val tenths = (s * 10f).roundToInt()
        return if (abs(s * 10f - tenths) < 0.05f) String.format(Locale.US, "%.1fx", s)
        else String.format(Locale.US, "%.2fx", s)
    }

    fun tone(speed: Float): TacTone {
        val s = sane(speed)
        return when {
            s < PAUSE_BELOW -> TacTone.RED
            s < 0.995f -> TacTone.AMBER
            s <= 1.005f -> TacTone.NEUTRAL
            else -> TacTone.CYAN
        }
    }
}

/** Flat tactical button: optional icon + optional caption on a slate plate. */
internal class TacticalButton(
    private val skin: Skin,
    iconName: String?,
    text: String?,
    tone: TacTone,
    iconSize: Float,
    private val onClick: () -> Unit
) : Table() {
    private val btnFont: BitmapFont = TacticalArt.fontSmall(skin)
    private val iconImage: Image? = if (iconName != null) Image(TacticalArt.icon(skin, iconName)) else null
    private val captionLabel: Label? =
        if (text != null) Label(text, Label.LabelStyle(btnFont, Color(TacticalArt.TEXT))) else null
    private var toneNow: TacTone = tone
    private var upDrawable: Drawable =
        TacticalArt.slate(skin, TacticalArt.toneFill(tone, false), TacticalArt.toneEdge(tone), null, TacEdge.NONE, 6)
    private var downDrawable: Drawable =
        TacticalArt.slate(skin, TacticalArt.toneFill(tone, true), TacticalArt.toneEdge(tone), null, TacEdge.NONE, 6)
    var clickable: Boolean = true

    init {
        touchable = Touchable.enabled
        val h = btnFont.lineHeight
        val padH = if (text == null) h * 0.2f else h * 0.5f
        pad(h * 0.15f, padH, h * 0.15f, padH)
        background = upDrawable
        if (iconImage != null) {
            iconImage.setScaling(Scaling.fit)
            add(iconImage).size(iconSize)
        }
        if (captionLabel != null) {
            add(captionLabel).padLeft(if (iconImage != null) h * 0.3f else 0f)
        }
        applyIconTint()
        addListener(object : ClickListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean {
                if (clickable) background = downDrawable
                return super.touchDown(event, x, y, pointer, button)
            }

            override fun touchUp(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int) {
                background = upDrawable
                super.touchUp(event, x, y, pointer, button)
            }

            override fun clicked(event: InputEvent?, x: Float, y: Float) {
                if (clickable) onClick()
            }
        })
    }

    private fun applyIconTint() {
        val c = if (toneNow == TacTone.NEUTRAL) TacticalArt.TEXT else TacticalArt.toneColor(toneNow)
        iconImage?.color = Color(c)
    }

    fun setTone(newTone: TacTone) {
        if (newTone == toneNow) return
        toneNow = newTone
        upDrawable = TacticalArt.slate(skin, TacticalArt.toneFill(newTone, false), TacticalArt.toneEdge(newTone), null, TacEdge.NONE, 6)
        downDrawable = TacticalArt.slate(skin, TacticalArt.toneFill(newTone, true), TacticalArt.toneEdge(newTone), null, TacEdge.NONE, 6)
        background = upDrawable
        applyIconTint()
    }

    fun setText(value: String) {
        captionLabel?.setText(value)
    }

    fun setDimmed(dim: Boolean) {
        color.a = if (dim) 0.45f else 1f
    }
}

/** Compact bar with overlaid caption (telemetry strip + inspector gauges). */
internal class TacticalMeter(skin: Skin, private val meterFont: BitmapFont) : Actor() {
    var fraction: Float = -1f
    var text: String = ""
    val fillColor: Color = Color(TacticalArt.EMERALD)
    private val white = TacticalArt.whiteRegion(skin)
    private val layout = GlyphLayout()
    private val tmp = Color()

    override fun draw(batch: Batch, parentAlpha: Float) {
        val a = parentAlpha * color.a
        val track = TacticalArt.TRACK
        batch.setColor(track.r, track.g, track.b, track.a * a)
        white.draw(batch, x, y, width, height)
        if (fraction >= 0f) {
            val f = fraction.coerceIn(0f, 1f)
            batch.setColor(fillColor.r, fillColor.g, fillColor.b, 0.78f * a)
            white.draw(batch, x, y, width * f, height)
            if (f > 0f) {
                batch.setColor(fillColor.r, fillColor.g, fillColor.b, a)
                white.draw(batch, x + width * f - 2f, y, 2f, height)
            }
        }
        val e = TacticalArt.EDGE
        batch.setColor(e.r, e.g, e.b, 0.95f * a)
        white.draw(batch, x, y, width, 1f)
        white.draw(batch, x, y + height - 1f, width, 1f)
        white.draw(batch, x, y, 1f, height)
        white.draw(batch, x + width - 1f, y, 1f, height)
        if (text.isNotEmpty()) {
            tmp.set(TacticalArt.TEXT)
            tmp.a *= a
            layout.setText(meterFont, text, tmp, 0f, Align.left, false)
            meterFont.draw(batch, layout, x + (width - layout.width) / 2f, y + (height + layout.height) / 2f)
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }
}

/** Glow and breathing outline drawn over its parent button while the button is being highlighted. */
private class TacPulseRing(private val white: TextureRegionDrawable) : Actor() {
    var phase = 0f

    init {
        touchable = Touchable.disabled
        isVisible = false
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        val host = parent ?: return
        val beat = 0.5f + 0.5f * sin(phase * 7f)
        val glow = TacticalArt.AMBER
        val a = parentAlpha * color.a

        batch.setColor(glow.r, glow.g, glow.b, (0.08f + 0.24f * beat) * a)
        white.draw(batch, x, y, host.width, host.height)

        val grow = 1f + 4f * beat
        val t = 3f
        val left = x - grow
        val bottom = y - grow
        val w = host.width + grow * 2f
        val h = host.height + grow * 2f
        batch.setColor(glow.r, glow.g, glow.b, (0.55f + 0.45f * beat) * a)
        white.draw(batch, left, bottom, w, t)
        white.draw(batch, left, bottom + h - t, w, t)
        white.draw(batch, left, bottom + t, t, h - t * 2f)
        white.draw(batch, left + w - t, bottom + t, t, h - t * 2f)
        batch.setColor(1f, 1f, 1f, 1f)
    }
}

class V4TacticalHud(
    private val uiSkin: Skin,
    private val hostStage: Stage,
    @Suppress("unused") private val modelFactory: ProceduralModelFactory,
    private val statusProvider: () -> FactoryStatus
) : Group() {

    // ---------------------------------------------------------------- frozen contract
    var onBuildSelectionChanged: ((MachineType?) -> Unit)? = null
    var selectedBuildType: MachineType? = null
        set(value) {
            field = value
            refreshCardStates()
        }
    var currentBuildDirection: Direction = Direction.values().first()
        set(value) {
            field = value
            refreshBuildLabels()
        }
    var onModeChanged: (GameMode) -> Unit = {}
    var onSaveRequested: () -> Unit = {}
    var onResetConfirmed: () -> Unit = {}
    var onTemplateSelected: (FactoryTemplateId, Boolean) -> Unit = { _, _ -> }
    var onToggleHeatmap: (Boolean) -> Unit = {}
    var onOpenAnalytics: () -> Unit = {}
    var onToggleWorkerType: (GridCoord) -> Unit = {}
    var onRepairMachine: (GridCoord) -> Unit = {}

    // ---------------------------------------------------------------- optional extras for the master wiring
    var inspectorProvider: ((GridCoord) -> InspectorSnapshot?)? = null
    var onSwitchRecipe: (GridCoord) -> Unit = {}
    var onRotateMachine: (GridCoord) -> Unit = {}
    var onDeleteMachine: (GridCoord) -> Unit = {}
    var onInspectorClosed: () -> Unit = {}

    private enum class HudModal { NONE, RESET, TEMPLATE }

    private class CardView(val root: Table, val accent: Image, val normal: Drawable, val selected: Drawable)

    private val font: BitmapFont = TacticalArt.fontSmall(uiSkin)
    private val bodyFont: BitmapFont = TacticalArt.fontBody(uiSkin)
    private val lh: Float get() = font.lineHeight
    private val white: TextureRegionDrawable = TacticalArt.whiteRegion(uiSkin)
    private val stripH: Float get() = max(44f, lh * 2.1f)
    private val btnH: Float get() = stripH - lh * 0.5f
    private val iconSize: Float get() = max(18f, lh * 1.05f)
    private val cardW: Float get() = max(84f, lh * 4.4f)
    private val cardH: Float get() = lh * 5.3f
    private val sw: Float get() = (stage ?: hostStage).width
    private val sh: Float get() = (stage ?: hostStage).height

    var topInset: Float = font.lineHeight * 0.4f
    var sideInset: Float = font.lineHeight * 0.5f
    var bottomInset: Float = font.lineHeight * 0.4f

    val isModalOpen: Boolean get() = modalKind != HudModal.NONE
    val isInspectorOpen: Boolean get() = inspector.isOpen

    private val strip = Table()
    private val menuCatcher = Table()
    private val menuPanel = Table()
    private val dockPanel = Table()
    private val cardsRow = Table()
    private val cardsScroll = ScrollPane(cardsRow, ScrollPane.ScrollPaneStyle())
    private val selectionLabel = Label("", Label.LabelStyle(font, Color(Color.WHITE)))
    private val powerBar = TacticalMeter(uiSkin, font)
    private val batteryBar = TacticalMeter(uiSkin, font)
    private val oeeBar = TacticalMeter(uiSkin, font)
    private val flowBar = TacticalMeter(uiSkin, font)

    private val speedButton = TacticalButton(uiSkin, "flow", "1.0x", TacTone.NEUTRAL, iconSize) { cycleSimSpeed() }
    private val modeButton = TacticalButton(uiSkin, null, "Easy", TacTone.EMERALD, iconSize) { cycleMode() }
    private val heatButton = TacticalButton(uiSkin, "heat", null, TacTone.NEUTRAL, iconSize) { toggleHeatmap() }
    private val vsmButton = TacticalButton(uiSkin, "chart", "VSM", TacTone.NEUTRAL, iconSize) { openAnalytics() }
    private val menuButton = TacticalButton(uiSkin, "menu", "Menu", TacTone.NEUTRAL, iconSize) { setMenu(!menuOpen) }
    private val saveItem = TacticalButton(uiSkin, "save", "Simpan Pabrik", TacTone.EMERALD, iconSize) {
        setMenu(false)
        showToast("Menyimpan pabrik...")
        onSaveRequested()
    }
    private val templateItem = TacticalButton(uiSkin, "template", "Template Pabrik", TacTone.CYAN, iconSize) {
        setMenu(false)
        openModal(HudModal.TEMPLATE)
    }
    private val sfxItem = TacticalButton(uiSkin, "sound", "SFX: ON", TacTone.EMERALD, iconSize) { toggleSfx() }
    private val bgmItem = TacticalButton(uiSkin, "music", "BGM: ON", TacTone.EMERALD, iconSize) { toggleBgm() }
    private val resetItem = TacticalButton(uiSkin, "trash", "Reset Pabrik", TacTone.RED, iconSize) {
        setMenu(false)
        openModal(HudModal.RESET)
    }
    private val rotateButton = TacticalButton(uiSkin, "rotate", "Arah", TacTone.NEUTRAL, iconSize) { rotateBuild() }
    private val cancelButton = TacticalButton(uiSkin, "close", "Batal", TacTone.RED, iconSize) { userSelect(null) }
    private val chevronButton = TacticalButton(uiSkin, "chevron_down", null, TacTone.NEUTRAL, iconSize) { setDockOpen(false) }
    private val dockHandle = TacticalButton(uiSkin, "chevron_up", "Bangun", TacTone.CYAN, iconSize) { setDockOpen(true) }
    private val categoryButtons = LinkedHashMap<TacCategory, TacticalButton>()
    private val cardViews = HashMap<MachineType, CardView>()
    private val inspector = MachineInspectorPanel(uiSkin) { handleInspectorClosed() }

    private var selectedCoord: GridCoord? = null
    private var activeCategory = TacCategory.LOGISTIK
    private var menuOpen = false
    private var dockOpen = true
    private var dockAmount = 1f
    private var dockClosedByInspector = false
    private var pulse = 0f
    private var refreshTimer = 0f
    private var lastW = 0f
    private var lastH = 0f
    private var stripBottomY = 0f
    private var modalLayer: Table? = null
    private var modalKind = HudModal.NONE
    private var toast: Table? = null
    private var guide: Table? = null
    private var guideTimer = 0f

    // ---------------------------------------------------------------- tutorial
    private val tutorialButton = TacticalButton(uiSkin, "help", "TUTORIAL", TacTone.NEUTRAL, iconSize) { openTutorialMenu() }
    private val tutorialRing = TacPulseRing(white)
    private var highlightTimer = 0f
    private val tutorialOverlay: TutorialOverlay = TutorialOverlay(
        skin = uiSkin,
        fontTitle = bodyFont,
        fontBody = font,
        onTutorialSkippedToHudButton = { highlightTutorialButton() }
    )

    init {
        touchable = Touchable.childrenOnly
        buildStrip()
        buildMenu()
        buildDock()
        inspector.onToggleWorker = { onToggleWorkerType(it) }
        inspector.onRepair = { onRepairMachine(it) }
        inspector.onRotate = { onRotateMachine(it) }
        inspector.onDelete = { onDeleteMachine(it) }
        addActor(menuCatcher)
        addActor(dockPanel)
        addActor(dockHandle)
        addActor(inspector)
        addActor(strip)
        addActor(menuPanel)
        rebuildCards()
        refreshBuildLabels()
        setMenu(false)
        showGuide()
        refreshAll()
    }

    // ================================================================ public API

    fun attachTo(stage: Stage) {
        parent?.removeActor(this, false)
        stage.addActor(this)
        toFront()
        layoutAll()
        stage.addActor(tutorialOverlay)
        tutorialOverlay.toFront()
        syncTutorialSize()
    }

    /** Opens the tutorial on first launch only. Call after every other actor has been added to the stage. */
    fun checkAndShowFirstLaunchTutorial() {
        if (TutorialManager.isTutorialCompleted() || tutorialOverlay.isOpen) return
        dismissGuide()
        setMenu(false)
        syncTutorialSize()
        tutorialOverlay.toFront()
        tutorialOverlay.showFirstLaunch()
    }

    fun isTutorialOpen(): Boolean = tutorialOverlay.isOpen

    /** Call after the stage viewport has been updated. */
    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        layoutAll()
        syncTutorialSize()
    }

    fun dispose() {
        tutorialOverlay.remove()
        tutorialOverlay.dispose()
    }

    fun clearSelection() {
        selectedBuildType = null
        selectedCoord = null
        setMenu(false)
        if (inspector.isOpen) inspector.hide()
    }

    fun dismissGuide() {
        guide?.remove()
        guide = null
    }

    fun renderPreview(delta: Float) {
        pulse += delta
        val sel = selectedBuildType ?: return
        val view = cardViews[sel] ?: return
        view.accent.color.a = 0.6f + 0.4f * sin(pulse * 4f)
    }

    fun updateSelectedTile(coord: GridCoord?, isOccupied: Boolean) {
        if (coord != null && isOccupied) {
            if (inspector.isOpen && selectedCoord == coord) return
            selectedCoord = coord
            setMenu(false)
            openInspector(coord)
        } else {
            selectedCoord = null
            if (inspector.isOpen) inspector.hide()
        }
    }

    fun showToast(message: String) {
        toast?.remove()
        val box = Table()
        box.touchable = Touchable.disabled
        box.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL_SOLID, TacticalArt.EDGE, TacticalArt.AMBER, TacEdge.LEFT, 8)
        val label = Label(message, Label.LabelStyle(font, Color(TacticalArt.TEXT)))
        label.setWrap(true)
        label.setAlignment(Align.center)
        val textWidth = min(sw * 0.8f, lh * 22f)
        box.add(label).width(textWidth).pad(lh * 0.5f, lh * 0.9f, lh * 0.5f, lh * 0.7f)
        box.pack()
        box.setPosition((hostStage.width - box.width) / 2f, hostStage.height * 0.30f)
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
        val w = sw
        val h = sh
        val resized = w != lastW || h != lastH
        val target = if (dockOpen) 1f else 0f
        if (dockAmount != target) {
            dockAmount += (target - dockAmount) * min(1f, delta * 14f)
            if (abs(target - dockAmount) < 0.004f) dockAmount = target
            positionDock()
        }
        refreshTimer += delta
        if (resized || refreshTimer >= 0.25f) {
            refreshTimer = 0f
            refreshAll()
        }
        if (resized) {
            lastW = w
            lastH = h
            if (modalKind != HudModal.NONE) openModal(modalKind)
            syncTutorialSize()
        }
        updateTutorialHighlight(delta)
        // Toasts, modals and panels added later must not cover an open tutorial.
        if (tutorialOverlay.isOpen) tutorialOverlay.toFront()
        if (guide != null) {
            guideTimer += delta
            if (guideTimer > 18f) dismissGuide()
        }
    }

    override fun remove(): Boolean {
        closeModal()
        toast?.remove()
        toast = null
        tutorialOverlay.remove()
        return super.remove()
    }

    // ================================================================ building

    private fun inputBlocker(): InputListener = object : InputListener() {
        override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean = true
        override fun scrolled(event: InputEvent?, x: Float, y: Float, amountX: Float, amountY: Float): Boolean = true
    }

    private fun telemetryCell(iconName: String, tint: Color, meter: TacticalMeter, width: Float): Table {
        val cell = Table()
        val img = Image(TacticalArt.icon(uiSkin, iconName))
        img.setScaling(Scaling.fit)
        img.color = Color(tint)
        cell.add(img).size(iconSize).padRight(lh * 0.25f)
        cell.add(meter).width(width).height(max(22f, lh * 1.25f))
        return cell
    }

    private fun buildStrip() {
        strip.isTransform = true
        strip.touchable = Touchable.enabled
        strip.addListener(inputBlocker())
        strip.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL, TacticalArt.EDGE, TacticalArt.AMBER, TacEdge.BOTTOM, 6)
        strip.pad(0f, lh * 0.6f, 0f, lh * 0.6f)
        val gap = lh * 0.5f
        strip.add(telemetryCell("bolt", TacticalArt.AMBER, powerBar, lh * 8.5f)).padRight(gap)
        strip.add(telemetryCell("battery", TacticalArt.EMERALD, batteryBar, lh * 4.2f)).padRight(gap)
        strip.add(telemetryCell("gauge", TacticalArt.CYAN, oeeBar, lh * 5.4f)).padRight(gap)
        strip.add(telemetryCell("flow", TacticalArt.AMBER, flowBar, lh * 5.8f))
        strip.add().expandX().fillX()
        strip.add(speedButton).height(btnH).width(lh * 9.2f).padRight(gap * 0.6f)
        strip.add(modeButton).height(btnH).padRight(gap * 0.6f)
        strip.add(heatButton).height(btnH).width(btnH * 1.25f).padRight(gap * 0.6f)
        strip.add(vsmButton).height(btnH).padRight(gap * 0.6f)
        strip.add(menuButton).height(btnH).padRight(gap * 0.6f)
        strip.add(tutorialButton).height(btnH)
        tutorialButton.addActor(tutorialRing)
        addActor(strip)
    }

    private fun buildMenu() {
        menuCatcher.touchable = Touchable.enabled
        menuCatcher.addListener(object : InputListener() {
            override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean {
                setMenu(false)
                return true
            }
        })
        menuPanel.touchable = Touchable.enabled
        menuPanel.addListener(inputBlocker())
        menuPanel.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL_SOLID, TacticalArt.EDGE, TacticalArt.AMBER, TacEdge.TOP, 8)
        menuPanel.pad(lh * 0.7f, lh * 0.5f, lh * 0.4f, lh * 0.5f)
        val itemW = lh * 9.5f
        val gap = lh * 0.25f
        for (item in listOf(saveItem, templateItem, sfxItem, bgmItem, resetItem)) {
            item.left()
            menuPanel.add(item).width(itemW).height(btnH * 1.1f).padBottom(gap).row()
        }
    }

    private fun buildDock() {
        dockPanel.touchable = Touchable.enabled
        dockPanel.addListener(inputBlocker())
        dockPanel.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL, TacticalArt.EDGE, TacticalArt.CYAN, TacEdge.TOP, 8)
        dockPanel.pad(lh * 0.6f, lh * 0.6f, lh * 0.4f, lh * 0.6f)
        val gap = lh * 0.3f
        for (cat in TacCategory.values()) {
            categoryButtons[cat] = TacticalButton(uiSkin, null, cat.label, TacTone.NEUTRAL, iconSize) { setCategory(cat) }
        }
        selectionLabel.setEllipsis(true)
        val header = Table()
        for (cat in TacCategory.values()) {
            header.add(categoryButtons.getValue(cat)).height(btnH).padRight(gap)
        }
        header.add(selectionLabel).expandX().fillX().minWidth(0f).padLeft(gap).padRight(gap)
        header.add(rotateButton).height(btnH).padRight(gap)
        header.add(cancelButton).height(btnH).padRight(gap)
        header.add(chevronButton).height(btnH).width(btnH * 1.25f)
        cardsScroll.setScrollingDisabled(false, true)
        cardsScroll.setOverscroll(false, false)
        cardsRow.left()
        dockPanel.add(header).growX().row()
        dockPanel.add(cardsScroll).growX().height(cardH).padTop(gap)
    }

    private fun buildCard(type: MachineType): CardView {
        val tone = TacticalArt.categoryOf(type).tone
        val root = Table()
        root.touchable = Touchable.enabled
        val normal = TacticalArt.slate(uiSkin, TacticalArt.CARD, TacticalArt.EDGE, null, TacEdge.NONE, 6)
        val selected = TacticalArt.slate(uiSkin, Color.valueOf("1F2A38F8"), TacticalArt.AMBER, null, TacEdge.NONE, 6)
        root.background = normal
        root.pad(lh * 0.3f, lh * 0.2f, lh * 0.2f, lh * 0.2f)
        val icon = Image(TacticalArt.icon(uiSkin, TacticalArt.iconFor(type)))
        icon.setScaling(Scaling.fit)
        icon.color = Color(TacticalArt.toneColor(tone))
        val name = Label(TacticalArt.prettify(type.name), Label.LabelStyle(font, Color(TacticalArt.TEXT)))
        name.setWrap(true)
        name.setAlignment(Align.center)
        val accent = Image(white)
        accent.color = Color(TacticalArt.AMBER)
        accent.color.a = 0f
        root.add(icon).size(lh * 1.9f).row()
        root.add(name).width(cardW - lh * 0.5f).padTop(2f).row()
        root.add(accent).growX().height(3f).padTop(2f)
        root.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent?, x: Float, y: Float) {
                userSelect(if (selectedBuildType == type) null else type)
            }
        })
        return CardView(root, accent, normal, selected)
    }

    private fun rebuildCards() {
        cardsRow.clearChildren()
        cardViews.clear()
        val gap = lh * 0.3f
        for (type in MachineType.values()) {
            if (TacticalArt.categoryOf(type) != activeCategory) continue
            val view = buildCard(type)
            cardsRow.add(view.root).width(cardW).height(cardH).padRight(gap)
            cardViews[type] = view
        }
        cardsScroll.setScrollX(0f)
        for ((cat, button) in categoryButtons) {
            button.setTone(if (cat == activeCategory) cat.tone else TacTone.NEUTRAL)
        }
        refreshCardStates()
    }

    private fun setCategory(cat: TacCategory) {
        if (cat == activeCategory) return
        activeCategory = cat
        rebuildCards()
        layoutDock()
    }

    private fun showGuide() {
        val box = Table()
        box.touchable = Touchable.enabled
        box.addListener(inputBlocker())
        box.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL_SOLID, TacticalArt.EDGE, TacticalArt.AMBER, TacEdge.LEFT, 8)
        box.pad(lh * 0.6f, lh * 0.9f, lh * 0.6f, lh * 0.7f)
        val text = Label(
            "Pilih kategori dan mesin di dock bawah, lalu ketuk grid untuk membangun. Ketuk mesin untuk membuka inspektur.",
            Label.LabelStyle(font, Color(TacticalArt.TEXT))
        )
        text.setWrap(true)
        box.add(text).width(min(lh * 22f, sw * 0.8f)).padBottom(lh * 0.4f).row()
        box.add(TacticalButton(uiSkin, "check", "Mengerti", TacTone.AMBER, iconSize) { dismissGuide() }).height(btnH).right()
        guide = box
        guideTimer = 0f
        addActor(box)
    }

    // ================================================================ tutorial

    private fun openTutorialMenu() {
        setMenu(false)
        dismissGuide()
        highlightTimer = 0f
        updateTutorialHighlight(0f)
        syncTutorialSize()
        tutorialOverlay.toFront()
        tutorialOverlay.openChapterMenu()
    }

    private fun highlightTutorialButton() {
        // A skipped tutorial must not reappear on the next launch.
        TutorialManager.markTutorialCompleted()
        highlightTimer = TUTORIAL_HIGHLIGHT_SEC
        updateTutorialHighlight(0f)
    }

    private fun updateTutorialHighlight(delta: Float) {
        highlightTimer = max(0f, highlightTimer - delta)
        val active = highlightTimer > 0f
        tutorialRing.isVisible = active
        tutorialRing.phase = TUTORIAL_HIGHLIGHT_SEC - highlightTimer
        tutorialButton.setTone(if (active) TacTone.AMBER else TacTone.NEUTRAL)
    }

    /** The overlay lives on the stage, so it is sized in stage units rather than screen pixels. */
    private fun syncTutorialSize() {
        tutorialOverlay.resize(sw.roundToInt(), sh.roundToInt())
    }

    // ================================================================ interaction

    private fun userSelect(type: MachineType?) {
        selectedBuildType = type
        if (type != null) {
            dismissGuide()
            if (inspector.isOpen) inspector.hide()
        }
        onBuildSelectionChanged?.invoke(type)
    }

    private fun rotateBuild() {
        val all = Direction.values()
        currentBuildDirection = all[(currentBuildDirection.ordinal + 1) % all.size]
    }

    private fun refreshBuildLabels() {
        rotateButton.setText("Arah: " + TacticalArt.prettify(currentBuildDirection.name))
    }

    private fun refreshCardStates() {
        for ((type, view) in cardViews) {
            val selected = type == selectedBuildType
            view.root.background = if (selected) view.selected else view.normal
            view.accent.color.a = if (selected) 1f else 0f
        }
        val sel = selectedBuildType
        if (sel != null) {
            val name = TacticalArt.prettify(sel.name)
            selectionLabel.setText("Bangun: $name")
            selectionLabel.color = Color(TacticalArt.AMBER)
            dockHandle.setText("Bangun: $name")
        } else {
            selectionLabel.setText("Pilih mesin untuk dibangun")
            selectionLabel.color = Color(TacticalArt.MUTED)
            dockHandle.setText("Bangun")
        }
        cancelButton.setDimmed(sel == null)
        cancelButton.clickable = sel != null
    }

    private fun setDockOpen(open: Boolean) {
        dockOpen = open
        dockClosedByInspector = false
    }

    private fun setMenu(open: Boolean) {
        menuOpen = open
        menuPanel.isVisible = open
        menuCatcher.isVisible = open
        menuButton.setTone(if (open) TacTone.AMBER else TacTone.NEUTRAL)
        if (open) {
            syncToggles()
            layoutMenu()
        }
    }

    private fun cycleMode() {
        val modes = GameMode.values()
        val next = modes[(V3RuntimeState.gameMode.ordinal + 1) % modes.size]
        V3RuntimeState.gameMode = next
        showToast("Mode ${next.label} aktif")
        onModeChanged(next)
        refreshAll()
    }

    private fun toggleHeatmap() {
        if (V3RuntimeState.gameMode == GameMode.EASY) {
            showToast("Heatmap tersedia di mode Medium dan Hardcore")
            return
        }
        val enabled = !V3RuntimeState.heatmapEnabled
        V3RuntimeState.heatmapEnabled = enabled
        onToggleHeatmap(enabled)
        syncToggles()
    }

    private fun openAnalytics() {
        if (V3RuntimeState.gameMode == GameMode.EASY) {
            showToast("Grafik VSM tersedia di mode Medium dan Hardcore")
            return
        }
        onOpenAnalytics()
    }

    private fun toggleSfx() {
        V3RuntimeState.audioSfxEnabled = !V3RuntimeState.audioSfxEnabled
        syncToggles()
    }

    private fun toggleBgm() {
        V3RuntimeState.audioBgmEnabled = !V3RuntimeState.audioBgmEnabled
        syncToggles()
    }

    /** Cycles 0.0x (pause) -> 0.5x -> 1.0x -> 1.5x -> 2.0x -> 3.0x and applies it to the simulation at once. */
    private fun cycleSimSpeed() {
        CheatFlags.simSpeedMultiplier = TacSimSpeed.next(CheatFlags.simSpeedMultiplier)
        syncSpeed()
    }

    private fun syncSpeed() {
        val speed = CheatFlags.simSpeedMultiplier
        speedButton.setText(TacSimSpeed.label(speed))
        speedButton.setTone(TacSimSpeed.tone(speed))
    }

    // ================================================================ inspector

    private fun openInspector(coord: GridCoord) {
        if (dockOpen) {
            dockOpen = false
            dockClosedByInspector = true
        }
        if (selectedBuildType != null) {
            selectedBuildType = null
            onBuildSelectionChanged?.invoke(null)
        }
        inspector.topMargin = sh - stripBottomY + lh * 0.3f
        inspector.sideMargin = sideInset
        inspector.bottomMargin = bottomInset
        inspector.show(
            { inspectorProvider?.invoke(coord) ?: fallbackSnapshot(coord) },
            { onSwitchRecipe(coord) }
        )
    }

    private fun handleInspectorClosed() {
        selectedCoord = null
        if (dockClosedByInspector) {
            dockOpen = true
            dockClosedByInspector = false
        }
        onInspectorClosed()
    }

    private fun fallbackSnapshot(coord: GridCoord): InspectorSnapshot {
        val andon = V3RuntimeState.andonByCoord[coord]
        val status = when (andon) {
            AndonState.NO_POWER_GRAY -> InspectorStatus.NO_POWER_GRAY
            AndonState.WARNING_YELLOW -> InspectorStatus.STARVED_YELLOW
            AndonState.BROKEN_RED -> InspectorStatus.BOTTLENECK_RED
            else -> InspectorStatus.BALANCED_GREEN
        }
        return InspectorSnapshot(
            machineName = "Mesin",
            coord = coord,
            status = status,
            standardCycleSeconds = null,
            actualCycleSeconds = null,
            motionTransferSeconds = null,
            utilizationPercent = null,
            oeePercent = null,
            diagnosis = if (andon == AndonState.BROKEN_RED) "Mesin rusak: lakukan perbaikan manual agar produksi berjalan lagi." else null
        )
    }

    // ================================================================ refresh

    private fun refreshAll() {
        refreshTelemetry()
        syncToggles()
        layoutAll()
    }

    private fun hudFmt(v: Float): String =
        if (abs(v) >= 100f) v.roundToInt().toString() else String.format(Locale.US, "%.1f", v)

    private fun percentOf(found: Pair<Float, String>?): Float? {
        if (found == null) return null
        val v = found.first
        val key = found.second.lowercase()
        return if (key.contains("percent") || key.contains("pct")) v else if (v in 0f..1.0001f) v * 100f else v
    }

    private fun levelColor(percent: Float, good: Float, warn: Float): Color =
        if (percent >= good) TacticalArt.EMERALD else if (percent >= warn) TacticalArt.AMBER else TacticalArt.RED

    private fun refreshTelemetry() {
        val status: Any? = try { statusProvider() } catch (e: Throwable) { null }
        val map = LinkedHashMap<String, Float>()
        TacStatusReader.collect(status, "", 0, map)

        val gen = TacStatusReader.find(map, GEN_ANY, GEN_NONE)?.first
        val used = TacStatusReader.find(map, USED_ANY, USED_NONE)?.first
        powerBar.text = when {
            gen != null && used != null -> "${hudFmt(gen)}/${hudFmt(used)} kW"
            gen != null -> "${hudFmt(gen)} kW"
            used != null -> "-/${hudFmt(used)} kW"
            else -> "-- kW"
        }
        if (gen != null && used != null) {
            val ratio = if (gen > 0f) used / gen else 1f
            powerBar.fraction = ratio
            powerBar.fillColor.set(if (ratio <= 0.85f) TacticalArt.EMERALD else if (ratio <= 1f) TacticalArt.AMBER else TacticalArt.RED)
        } else {
            powerBar.fraction = -1f
        }

        val bat = TacStatusReader.find(map, BATT_ANY, BATT_NONE)
        val batCap = TacStatusReader.find(map, BATT_CAP_ANY, NO_TOKENS)
        var batPct = percentOf(bat)
        if (bat != null && batCap != null && !bat.second.lowercase().contains("percent") &&
            batCap.first > 1f && bat.first > 1.0001f
        ) {
            batPct = bat.first / batCap.first * 100f
        }
        if (batPct != null) {
            batteryBar.text = "${batPct.roundToInt()}%"
            batteryBar.fraction = batPct / 100f
            batteryBar.fillColor.set(levelColor(batPct, 50f, 20f))
        } else {
            batteryBar.text = "--%"
            batteryBar.fraction = -1f
        }

        val oee = percentOf(TacStatusReader.find(map, OEE_ANY, OEE_NONE))
        if (oee != null) {
            oeeBar.text = "OEE ${oee.roundToInt()}%"
            oeeBar.fraction = oee / 100f
            oeeBar.fillColor.set(levelColor(oee, 85f, 60f))
        } else {
            oeeBar.text = "OEE --%"
            oeeBar.fraction = -1f
        }

        val tp = TacStatusReader.find(map, TP_ANY, NO_TOKENS)?.first
        flowBar.text = if (tp != null) "${hudFmt(tp)}/min" else "--/min"
        flowBar.fraction = -1f
    }

    private fun syncToggles() {
        val mode = V3RuntimeState.gameMode
        val advanced = mode != GameMode.EASY
        if (!advanced && V3RuntimeState.heatmapEnabled) {
            V3RuntimeState.heatmapEnabled = false
            onToggleHeatmap(false)
        }
        when (mode) {
            GameMode.EASY -> { modeButton.setText("Easy"); modeButton.setTone(TacTone.EMERALD) }
            GameMode.MEDIUM -> { modeButton.setText("Med"); modeButton.setTone(TacTone.AMBER) }
            GameMode.HARDCORE -> { modeButton.setText("Hardcore"); modeButton.setTone(TacTone.RED) }
        }
        heatButton.setTone(if (V3RuntimeState.heatmapEnabled) TacTone.CYAN else TacTone.NEUTRAL)
        heatButton.setDimmed(!advanced)
        vsmButton.setDimmed(!advanced)
        val sfx = V3RuntimeState.audioSfxEnabled
        val bgm = V3RuntimeState.audioBgmEnabled
        sfxItem.setText(if (sfx) "SFX: ON" else "SFX: OFF")
        sfxItem.setTone(if (sfx) TacTone.EMERALD else TacTone.NEUTRAL)
        bgmItem.setText(if (bgm) "BGM: ON" else "BGM: OFF")
        bgmItem.setTone(if (bgm) TacTone.EMERALD else TacTone.NEUTRAL)
        syncSpeed()
    }

    // ================================================================ layout

    private fun layoutAll() {
        layoutStrip()
        layoutMenu()
        layoutDock()
        positionGuide()
        inspector.topMargin = sh - stripBottomY + lh * 0.3f
        inspector.sideMargin = sideInset
        inspector.bottomMargin = bottomInset
        inspector.reflow()
    }

    private fun layoutStrip() {
        val w = sw
        val h = stripH
        strip.invalidateHierarchy()
        val contentW = max(w, strip.prefWidth)
        strip.setSize(contentW, h)
        strip.validate()
        val scale = min(1f, w / contentW)
        strip.setScale(scale)
        stripBottomY = sh - topInset - h * scale
        strip.setPosition(0f, stripBottomY)
    }

    private fun layoutMenu() {
        menuCatcher.setBounds(0f, 0f, sw, sh)
        menuPanel.pack()
        menuPanel.setPosition(sw - sideInset - menuPanel.width, stripBottomY - menuPanel.height - lh * 0.2f)
    }

    private fun layoutDock() {
        val dockW = min(sw - sideInset * 2f, lh * 46f)
        dockPanel.setWidth(dockW)
        val ph = dockPanel.prefHeight
        dockPanel.setSize(dockW, ph)
        dockPanel.validate()
        dockHandle.pack()
        positionDock()
    }

    private fun positionDock() {
        val shownY = bottomInset
        val hiddenY = -(dockPanel.height + bottomInset + 8f)
        dockPanel.setPosition((sw - dockPanel.width) / 2f, hiddenY + (shownY - hiddenY) * dockAmount)
        dockPanel.isVisible = dockAmount > 0.01f
        dockHandle.setPosition((sw - dockHandle.width) / 2f, bottomInset)
        dockHandle.isVisible = !dockOpen && dockAmount < 0.5f && !inspector.isOpen
    }

    private fun positionGuide() {
        val box = guide ?: return
        box.pack()
        val baseY = max(dockPanel.y + dockPanel.height, bottomInset + btnH)
        box.setPosition((sw - box.width) / 2f, baseY + lh * 0.5f)
    }

    // ================================================================ modals

    private fun scrimDrawable(): Drawable = white.tint(Color(0.02f, 0.04f, 0.08f, 0.62f))

    private fun openModal(kind: HudModal) {
        closeModal()
        if (kind == HudModal.NONE) return
        val layer = Table()
        layer.background = scrimDrawable()
        layer.touchable = Touchable.enabled
        layer.addListener(inputBlocker())
        layer.setBounds(0f, 0f, hostStage.width, hostStage.height)
        val dialogWidth = min(hostStage.width * 0.94f, lh * 26f)
        val dialog = if (kind == HudModal.RESET) buildResetDialog(dialogWidth) else buildTemplateDialog(dialogWidth)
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
        modalKind = HudModal.NONE
    }

    private fun buildResetDialog(dialogWidth: Float): Table {
        val pad = lh * 0.8f
        val inner = dialogWidth - pad * 2f
        val dialog = Table()
        dialog.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL_SOLID, TacticalArt.EDGE, TacticalArt.RED, TacEdge.TOP, 10)
        dialog.pad(pad + 6f, pad, pad, pad)
        val title = Label("KONFIRMASI RESET", Label.LabelStyle(bodyFont, Color(TacticalArt.RED)))
        title.setAlignment(Align.center)
        val message = Label(
            "Reset pabrik ke 0? Seluruh bangunan akan dihapus permanen.",
            Label.LabelStyle(font, Color(TacticalArt.TEXT))
        )
        message.setWrap(true)
        message.setAlignment(Align.center)
        val confirm = TacticalButton(uiSkin, "trash", "Ya, Kosongkan Semua", TacTone.RED, iconSize) {
            closeModal()
            updateSelectedTile(null, false)
            showToast("Pabrik dikosongkan")
            onResetConfirmed()
        }
        val cancel = TacticalButton(uiSkin, "close", "Batal", TacTone.NEUTRAL, iconSize) { closeModal() }
        dialog.add(title).width(inner).padBottom(lh * 0.5f).row()
        dialog.add(message).width(inner).padBottom(lh).row()
        dialog.add(confirm).width(inner).height(lh * 2.4f).padBottom(lh * 0.5f).row()
        dialog.add(cancel).width(inner).height(lh * 2.4f)
        return dialog
    }

    private fun buildTemplateDialog(dialogWidth: Float): Table {
        val pad = lh * 0.6f
        val cardPad = lh * 0.5f
        val inner = dialogWidth - pad * 2f
        val textWidth = inner - cardPad * 2f
        val dialog = Table()
        dialog.background = TacticalArt.slate(uiSkin, TacticalArt.PANEL_SOLID, TacticalArt.EDGE, TacticalArt.CYAN, TacEdge.TOP, 10)
        dialog.pad(pad + 6f, pad, pad, pad)

        val header = Table()
        header.add(Label("TEMPLATE PABRIK", Label.LabelStyle(bodyFont, Color(TacticalArt.TEXT)))).expandX().left()
        header.add(TacticalButton(uiSkin, "close", "Tutup", TacTone.NEUTRAL, iconSize) { closeModal() }).height(lh * 2f).right()
        dialog.add(header).width(inner).padBottom(pad).row()

        val list = Table()
        for (template in FactoryTemplateId.values()) {
            val card = Table()
            card.background = TacticalArt.slate(uiSkin, TacticalArt.CARD, TacticalArt.EDGE, null, TacEdge.NONE, 6)
            card.pad(cardPad)
            val title = Label(template.title, Label.LabelStyle(font, Color(TacticalArt.TEXT)))
            title.setWrap(true)
            val category = Label(template.category, Label.LabelStyle(font, Color(TacticalArt.EMERALD)))
            val description = Label(template.description, Label.LabelStyle(font, Color(TacticalArt.MUTED)))
            description.setWrap(true)
            val actions = Table()
            val append = TacticalButton(uiSkin, null, "Tambah ke Grid", TacTone.EMERALD, iconSize) { chooseTemplate(template, false) }
            val replace = TacticalButton(uiSkin, null, "Ganti & Muat", TacTone.RED, iconSize) { chooseTemplate(template, true) }
            actions.add(append).expandX().fillX().uniformX().height(lh * 2f).padRight(lh * 0.3f)
            actions.add(replace).expandX().fillX().uniformX().height(lh * 2f)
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

    private companion object {
        const val TUTORIAL_HIGHLIGHT_SEC = 5.0f
    }
}
