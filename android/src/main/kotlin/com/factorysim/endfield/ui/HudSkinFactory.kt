package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.NinePatch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.Window
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.factorysim.endfield.core.UiThemeState
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Draws the light or dark variant depending on [UiThemeState.isDarkTheme], so a theme switch is instant. */
class ThemedDrawable(private val light: Drawable, private val dark: Drawable) : BaseDrawable() {
    init {
        leftWidth = light.leftWidth
        rightWidth = light.rightWidth
        topHeight = light.topHeight
        bottomHeight = light.bottomHeight
        minWidth = light.minWidth
        minHeight = light.minHeight
    }

    override fun draw(batch: Batch, x: Float, y: Float, width: Float, height: Float) {
        val target = if (UiThemeState.isDarkTheme) dark else light
        target.draw(batch, x, y, width, height)
    }
}

object HudSkinFactory {

    private const val DENSITY = 2f
    private const val BODY_SCALE = 1.5f
    private const val SMALL_SCALE = 1.2f
    private const val TITLE_SCALE = 1.9f

    val pastelNames: List<String> = listOf("sage", "peach", "sky", "lavender", "coral")

    private val pastelHex: Map<String, String> = mapOf(
        "sage" to "B7D3AFFF",
        "peach" to "F6C7A4FF",
        "sky" to "AFD3EEFF",
        "lavender" to "CEC2EEFF",
        "coral" to "F2AEB2FF"
    )

    private class GlassSpec(
        val top: Color,
        val mid: Color,
        val bottom: Color,
        val outline: Color,
        val outlinePx: Float,
        val inner: Color,
        val specular: Color,
        val shadow: Color
    )

    private class Acc {
        var r = 0f
        var g = 0f
        var b = 0f
        var a = 0f

        fun reset() {
            r = 0f
            g = 0f
            b = 0f
            a = 0f
        }

        /** Premultiplied accumulation of a straight-alpha colour on top of the current result. */
        fun over(cr: Float, cg: Float, cb: Float, ca: Float) {
            if (ca <= 0f) return
            val inv = 1f - ca
            r = cr * ca + r * inv
            g = cg * ca + g * inv
            b = cb * ca + b * inv
            a = ca + a * inv
        }
    }

    private class Parts(val light: NinePatchDrawable, val dark: NinePatchDrawable) {
        fun themed(): ThemedDrawable = ThemedDrawable(light, dark)

        fun pressed(): ThemedDrawable {
            val tint = Color(0.86f, 0.86f, 0.88f, 1f)
            return ThemedDrawable(light.tint(tint), dark.tint(tint))
        }
    }

    fun create(): Skin {
        val skin = Skin()

        val body = newFont(BODY_SCALE)
        val small = newFont(SMALL_SCALE)
        val title = newFont(TITLE_SCALE)
        skin.add("font-body", body)
        skin.add("font-small", small)
        skin.add("font-title", title)

        val text = Color.valueOf("1F242DFF")
        val muted = Color.valueOf("626A76FF")
        val alert = Color.valueOf("C2373EFF")
        val ink = Color.valueOf("1F242DFF")
        skin.add("text", text, Color::class.java)
        skin.add("muted", muted, Color::class.java)
        skin.add("alert", alert, Color::class.java)
        skin.add("ink", ink, Color::class.java)

        val whitePixmap = Pixmap(4, 4, Pixmap.Format.RGBA8888)
        whitePixmap.setColor(1f, 1f, 1f, 1f)
        whitePixmap.fill()
        val whiteTexture = Texture(whitePixmap)
        whitePixmap.dispose()
        skin.add("white-texture", whiteTexture)
        val white = TextureRegionDrawable(TextureRegion(whiteTexture))
        skin.add("white", white, Drawable::class.java)
        skin.add(
            "divider",
            ThemedDrawable(
                white.tint(Color(0.12f, 0.1f, 0.07f, 0.14f)),
                white.tint(Color(1f, 1f, 1f, 0.16f))
            ),
            Drawable::class.java
        )

        val panel = parts(skin, "panel", panelSpec(false, false), panelSpec(true, false), 26f, 14f, 3f, true, 16f, 8f)
        val panelStrong = parts(skin, "panel-strong", panelSpec(false, true), panelSpec(true, true), 26f, 14f, 3f, true, 16f, 8f)
        val panelSlim = parts(skin, "panel-slim", panelSpec(false, false), panelSpec(true, false), 22f, 12f, 3f, true, 12f, 2f)
        skin.add("panel", panel.themed(), Drawable::class.java)
        skin.add("panel-strong", panelStrong.themed(), Drawable::class.java)
        skin.add("panel-slim", panelSlim.themed(), Drawable::class.java)

        val pillNeutral = parts(skin, "pill-neutral", neutralSpec(false), neutralSpec(true), 24f, 6f, 2f, true, 14f, 4f)
        val chipNeutral = parts(skin, "chip-neutral", neutralSpec(false), neutralSpec(true), 15f, 1.5f, 0f, false, 12f, 5f)
        skin.add("pill-neutral", pillNeutral.themed(), Drawable::class.java)

        val pills = HashMap<String, Parts>()
        val chips = HashMap<String, Parts>()
        for (name in pastelNames) {
            val base = Color.valueOf(pastelHex.getValue(name))
            val pill = parts(
                skin, "pill-$name", pastelSpec(base, false, false), pastelSpec(base, true, false),
                24f, 6f, 2f, true, 14f, 4f
            )
            val chip = parts(
                skin, "chip-$name", pastelSpec(base, false, false), pastelSpec(base, true, false),
                15f, 1.5f, 0f, false, 12f, 5f
            )
            val cardOff = parts(
                skin, "card-$name", pastelSpec(base, false, false), pastelSpec(base, true, false),
                20f, 8f, 2f, true, 10f, 6f
            )
            val cardOn = parts(
                skin, "card-$name-on", pastelSpec(base, false, true), pastelSpec(base, true, true),
                20f, 8f, 2f, true, 10f, 6f
            )
            pills[name] = pill
            chips[name] = chip
            skin.add("pill-$name", pill.themed(), Drawable::class.java)
            skin.add("card-$name", cardOff.themed(), Drawable::class.java)
            skin.add("card-$name-on", cardOn.themed(), Drawable::class.java)
        }

        skin.add("default", Label.LabelStyle(body, text))
        skin.add("small", Label.LabelStyle(small, text))
        skin.add("muted", Label.LabelStyle(small, muted))
        skin.add("title", Label.LabelStyle(title, text))
        skin.add("alert", Label.LabelStyle(body, alert))
        skin.add("ink", Label.LabelStyle(body, ink))
        skin.add("ink-small", Label.LabelStyle(small, ink))

        for (name in pastelNames) {
            val style = Label.LabelStyle(small, ink)
            style.background = chips.getValue(name).themed()
            skin.add("chip-$name", style)
        }
        val neutralChipStyle = Label.LabelStyle(small, text)
        neutralChipStyle.background = chipNeutral.themed()
        skin.add("chip-neutral", neutralChipStyle)

        skin.add("badge-green", Label.LabelStyle(skin.get("chip-sage", Label.LabelStyle::class.java)))
        skin.add("badge-yellow", Label.LabelStyle(skin.get("chip-peach", Label.LabelStyle::class.java)))
        skin.add("badge-red", Label.LabelStyle(skin.get("chip-coral", Label.LabelStyle::class.java)))
        skin.add("badge-gray", Label.LabelStyle(skin.get("chip-neutral", Label.LabelStyle::class.java)))

        val defaultButton = TextButton.TextButtonStyle()
        defaultButton.font = body
        defaultButton.fontColor = text
        defaultButton.up = pillNeutral.themed()
        defaultButton.down = pillNeutral.pressed()
        skin.add("default", defaultButton)

        val toggleButton = TextButton.TextButtonStyle(defaultButton)
        toggleButton.checked = pills.getValue("sage").themed()
        toggleButton.checkedDown = pills.getValue("sage").pressed()
        toggleButton.checkedFontColor = ink
        skin.add("toggle", toggleButton)

        val tabButton = TextButton.TextButtonStyle(defaultButton)
        tabButton.checked = pills.getValue("sky").themed()
        tabButton.checkedDown = pills.getValue("sky").pressed()
        tabButton.checkedFontColor = ink
        skin.add("tab", tabButton)

        val miniButton = TextButton.TextButtonStyle()
        miniButton.font = small
        miniButton.fontColor = text
        miniButton.up = chipNeutral.themed()
        miniButton.down = chipNeutral.pressed()
        miniButton.checked = chips.getValue("sage").themed()
        miniButton.checkedDown = chips.getValue("sage").pressed()
        miniButton.checkedFontColor = ink
        skin.add("mini", miniButton)

        val miniTab = TextButton.TextButtonStyle(miniButton)
        miniTab.checked = chips.getValue("sky").themed()
        miniTab.checkedDown = chips.getValue("sky").pressed()
        miniTab.checkedFontColor = ink
        skin.add("mini-tab", miniTab)

        for (name in pastelNames) {
            val style = TextButton.TextButtonStyle()
            style.font = body
            style.fontColor = ink
            style.up = pills.getValue(name).themed()
            style.down = pills.getValue(name).pressed()
            skin.add("pill-$name", style)
        }
        skin.add("danger", TextButton.TextButtonStyle(skin.get("pill-coral", TextButton.TextButtonStyle::class.java)))

        skin.add("default", ScrollPane.ScrollPaneStyle())
        skin.add("default", Window.WindowStyle(body, text, panel.themed()))

        applyTheme(skin, UiThemeState.isDarkTheme)
        return skin
    }

    /**
     * Live theme switch. Drawables follow [UiThemeState] by themselves; the shared colour
     * objects used by label and button styles are recoloured in place here.
     */
    fun applyTheme(skin: Skin, isDark: Boolean) {
        UiThemeState.isDarkTheme = isDark
        skin.get("text", Color::class.java).set(Color.valueOf(if (isDark) "F5F2EBFF" else "1F242DFF"))
        skin.get("muted", Color::class.java).set(Color.valueOf(if (isDark) "A8AEB8FF" else "626A76FF"))
        skin.get("alert", Color::class.java).set(Color.valueOf(if (isDark) "FF9A9FFF" else "C2373EFF"))
    }

    private fun newFont(scale: Float): BitmapFont {
        val font = BitmapFont()
        font.data.setScale(scale)
        font.setUseIntegerPositions(false)
        font.region.texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        return font
    }

    // ------------------------------------------------------------------ colour helpers

    private fun alpha(c: Color, a: Float): Color = Color(c.r, c.g, c.b, a)

    private fun lighten(c: Color, t: Float): Color =
        Color(c.r + (1f - c.r) * t, c.g + (1f - c.g) * t, c.b + (1f - c.b) * t, c.a)

    private fun darken(c: Color, t: Float): Color =
        Color(c.r * (1f - t), c.g * (1f - t), c.b * (1f - t), c.a)

    private fun mixColor(a: Color, b: Color, t: Float): Color = Color(
        a.r + (b.r - a.r) * t,
        a.g + (b.g - a.g) * t,
        a.b + (b.b - a.b) * t,
        a.a + (b.a - a.a) * t
    )

    // ------------------------------------------------------------------ glass specs

    private fun panelSpec(dark: Boolean, strong: Boolean): GlassSpec =
        if (!dark) {
            GlassSpec(
                top = Color.valueOf(if (strong) "FFFFFFF5" else "FEFCF9EC"),
                mid = Color.valueOf(if (strong) "FAF8F4F3" else "F8F6F2D8"),
                bottom = Color.valueOf(if (strong) "F2EEE8F0" else "F1EDE6D2"),
                outline = Color.valueOf("B6AC9C70"),
                outlinePx = 2f,
                inner = Color.valueOf("FFFFFFE0"),
                specular = Color.valueOf("FFFFFFF2"),
                shadow = Color.valueOf("3A2E1E3A")
            )
        } else {
            GlassSpec(
                top = Color.valueOf(if (strong) "2C323EF3" else "2A303CE6"),
                mid = Color.valueOf(if (strong) "1D2129F2" else "1B1F27D8"),
                bottom = Color.valueOf(if (strong) "14171EF2" else "13161CDC"),
                outline = Color.valueOf("0000009A"),
                outlinePx = 2f,
                inner = Color.valueOf("FFFFFF26"),
                specular = Color.valueOf("FFFFFFA0"),
                shadow = Color.valueOf("000000A0")
            )
        }

    private fun neutralSpec(dark: Boolean): GlassSpec =
        if (!dark) {
            GlassSpec(
                top = Color.valueOf("FFFFFFF2"),
                mid = Color.valueOf("FBF9F5E8"),
                bottom = Color.valueOf("EEEAE3E4"),
                outline = Color.valueOf("B6AC9C66"),
                outlinePx = 2f,
                inner = Color.valueOf("FFFFFFE6"),
                specular = Color.valueOf("FFFFFFF2"),
                shadow = Color.valueOf("3A2E1E30")
            )
        } else {
            GlassSpec(
                top = Color.valueOf("3B4252EA"),
                mid = Color.valueOf("2B313CE4"),
                bottom = Color.valueOf("1F242DE4"),
                outline = Color.valueOf("00000090"),
                outlinePx = 2f,
                inner = Color.valueOf("FFFFFF2E"),
                specular = Color.valueOf("FFFFFFA6"),
                shadow = Color.valueOf("00000090")
            )
        }

    private fun pastelSpec(base: Color, dark: Boolean, selected: Boolean): GlassSpec =
        if (!dark) {
            GlassSpec(
                top = alpha(lighten(base, 0.42f), 0.97f),
                mid = alpha(base, 0.95f),
                bottom = alpha(darken(base, 0.07f), 0.96f),
                outline = if (selected) alpha(darken(base, 0.55f), 0.95f) else alpha(darken(base, 0.25f), 0.55f),
                outlinePx = if (selected) 5f else 2f,
                inner = Color(1f, 1f, 1f, 0.7f),
                specular = Color(1f, 1f, 1f, 0.95f),
                shadow = Color(0.23f, 0.18f, 0.12f, 0.24f)
            )
        } else {
            val deep = darken(base, 0.2f)
            GlassSpec(
                top = alpha(lighten(deep, 0.2f), 0.96f),
                mid = alpha(deep, 0.94f),
                bottom = alpha(darken(deep, 0.12f), 0.96f),
                outline = if (selected) alpha(lighten(base, 0.35f), 0.98f) else Color(0f, 0f, 0f, 0.4f),
                outlinePx = if (selected) 5f else 2f,
                inner = Color(1f, 1f, 1f, 0.32f),
                specular = Color(1f, 1f, 1f, 0.8f),
                shadow = Color(0f, 0f, 0f, 0.55f)
            )
        }

    // ------------------------------------------------------------------ glass renderer

    private fun parts(
        skin: Skin,
        key: String,
        light: GlassSpec,
        dark: GlassSpec,
        radius: Float,
        margin: Float,
        dy: Float,
        shadow: Boolean,
        padH: Float,
        padV: Float
    ): Parts = Parts(
        patch(skin, "$key-light", light, radius, margin, dy, shadow, padH, padV),
        patch(skin, "$key-dark", dark, radius, margin, dy, shadow, padH, padV)
    )

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun sdf(x: Float, y: Float, flat: Float, r: Float): Float {
        val qx = abs(x) - flat
        val qy = abs(y) - flat
        val ox = max(qx, 0f)
        val oy = max(qy, 0f)
        return sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - r
    }

    private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    /**
     * Rasterises one frosted-glass rounded rectangle (signed distance field) into a nine-patch:
     * vertical gradient fill, outline, inner border, luminous top specular line, faint bottom rim
     * light and a soft drop shadow. Rendered at [DENSITY] texels per UI unit for crisp edges.
     */
    private fun patch(
        skin: Skin,
        key: String,
        spec: GlassSpec,
        radius: Float,
        margin: Float,
        dy: Float,
        shadow: Boolean,
        padH: Float,
        padV: Float
    ): NinePatchDrawable {
        val r = radius * DENSITY
        val m = margin * DENSITY
        val drop = dy * DENSITY
        val split = ceil(m + r).toInt() + 1
        val size = split * 2 + 2
        val half = size * 0.5f
        val flat = half - m - r
        val blur = max(2f, m - drop - 1f)
        val gradSpan = max(1f, split - m)
        val ow = spec.outlinePx
        val acc = Acc()

        val pixmap = Pixmap(size, size, Pixmap.Format.RGBA8888)
        pixmap.setBlending(Pixmap.Blending.None)

        for (py in 0 until size) {
            val yy = py + 0.5f
            val fy = yy - half
            val row = when {
                yy < split -> mixColor(spec.top, spec.mid, ((yy - m) / gradSpan).coerceIn(0f, 1f))
                yy > size - split -> mixColor(spec.mid, spec.bottom, ((yy - (size - split)) / gradSpan).coerceIn(0f, 1f))
                else -> spec.mid
            }
            for (px in 0 until size) {
                val fx = px + 0.5f - half
                val d = sdf(fx, fy, flat, r)
                val cov = (0.5f - d).coerceIn(0f, 1f)
                acc.reset()

                if (shadow && cov < 1f) {
                    val ds = sdf(fx, fy - drop, flat, r)
                    val s = smooth(-blur * 0.35f, blur, ds)
                    val sa = spec.shadow.a * (1f - s) * (1f - s) * (1f - cov)
                    acc.over(spec.shadow.r, spec.shadow.g, spec.shadow.b, sa)
                }

                if (cov > 0f) {
                    acc.over(row.r, row.g, row.b, row.a * cov)

                    if (d > -ow) {
                        val band = smooth(-ow, -ow * 0.35f, d)
                        acc.over(spec.outline.r, spec.outline.g, spec.outline.b, spec.outline.a * band * cov)
                    }

                    val innerRing = (1f - abs(d + (ow + 2.5f)) / 2.2f).coerceIn(0f, 1f)
                    if (innerRing > 0f) {
                        acc.over(spec.inner.r, spec.inner.g, spec.inner.b, spec.inner.a * innerRing * cov)
                    }

                    if (d > -(ow + 16f)) {
                        val gx = sdf(fx + 1f, fy, flat, r) - sdf(fx - 1f, fy, flat, r)
                        val gy = sdf(fx, fy + 1f, flat, r) - sdf(fx, fy - 1f, flat, r)
                        val len = sqrt(gx * gx + gy * gy)
                        if (len > 0.0001f) {
                            val ny = gy / len
                            val up = max(0f, -ny)
                            val down = max(0f, ny)
                            val line = (1f - abs(d + (ow + 3.5f)) / 1.7f).coerceIn(0f, 1f)
                            val glow = (1f - abs(d + (ow + 7f)) / 8f).coerceIn(0f, 1f)
                            val upPow = up * up * sqrt(up)
                            val sa = spec.specular.a * (line * upPow + 0.22f * glow * up * up)
                            acc.over(spec.specular.r, spec.specular.g, spec.specular.b, sa.coerceIn(0f, 1f))
                            val rim = (1f - abs(d + (ow + 2f)) / 2f).coerceIn(0f, 1f)
                            val rimA = spec.specular.a * 0.28f * rim * down * down * down
                            acc.over(spec.specular.r, spec.specular.g, spec.specular.b, rimA)
                        }
                    }
                }

                val packed = if (acc.a > 0.002f) {
                    val inv = 1f / acc.a
                    (channel(acc.r * inv) shl 24) or
                        (channel(acc.g * inv) shl 16) or
                        (channel(acc.b * inv) shl 8) or
                        channel(acc.a)
                } else {
                    0
                }
                pixmap.drawPixel(px, py, packed)
            }
        }

        val texture = Texture(pixmap)
        pixmap.dispose()
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        skin.add(key, texture)

        val ninePatch = NinePatch(texture, split, split, split, split)
        ninePatch.scale(1f / DENSITY, 1f / DENSITY)
        val drawable = NinePatchDrawable(ninePatch)
        drawable.leftWidth = margin + padH
        drawable.rightWidth = margin + padH
        drawable.topHeight = margin + padV
        drawable.bottomHeight = margin + padV
        return drawable
    }
}
