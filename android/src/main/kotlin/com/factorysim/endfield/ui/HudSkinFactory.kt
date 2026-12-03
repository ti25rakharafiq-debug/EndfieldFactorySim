package com.factorysim.endfield.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.NinePatch
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.ui.Window

object HudSkinFactory {
    private const val FONT_SCALE = 1.8f

    fun create(): Skin {
        val skin = Skin()
        val font = BitmapFont()
        font.data.setScale(FONT_SCALE)
        font.setUseIntegerPositions(false)
        font.region.texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        skin.add("default-font", font)

        val cyan = Color.valueOf("00E5FFFF")
        val text = Color.valueOf("E6F1F5FF")
        val muted = Color.valueOf("8A9BA8FF")
        val dark = Color.valueOf("0B0E12FF")

        val panel = bordered(skin, "panel", Color.valueOf("141820DD"), cyan, 12f)
        val buttonUp = bordered(skin, "button-up", Color.valueOf("1D2430EE"), Color.valueOf("3A4A5CFF"), 10f)
        val buttonOver = bordered(skin, "button-over", Color.valueOf("253040EE"), cyan, 10f)
        val buttonDown = bordered(skin, "button-down", Color.valueOf("0F3A44FF"), cyan, 10f)
        val buttonChecked = bordered(skin, "button-checked", Color.valueOf("00E5FFFF"), Color.valueOf("FFFFFFFF"), 10f)
        val buttonDanger = bordered(skin, "button-danger", Color.valueOf("C62828FF"), Color.valueOf("FF8A80FF"), 10f)
        val scrollTrack = bordered(skin, "scroll-track", Color.valueOf("0B0E1288"), Color.valueOf("0B0E1288"), 3f)
        val scrollKnob = bordered(skin, "scroll-knob", cyan, cyan, 3f)

        skin.add("default", Label.LabelStyle(font, text))
        skin.add("title", Label.LabelStyle(font, cyan))
        skin.add("muted", Label.LabelStyle(font, muted))
        skin.add("alert", Label.LabelStyle(font, Color.valueOf("FF5252FF")))

        addBadge(skin, font, "badge-green", Color.valueOf("2E7D32FF"), text)
        addBadge(skin, font, "badge-yellow", Color.valueOf("FBC02DFF"), dark)
        addBadge(skin, font, "badge-red", Color.valueOf("C62828FF"), text)
        addBadge(skin, font, "badge-gray", Color.valueOf("616161FF"), text)

        val defaultButton = TextButton.TextButtonStyle()
        defaultButton.font = font
        defaultButton.fontColor = text
        defaultButton.up = buttonUp
        defaultButton.over = buttonOver
        defaultButton.down = buttonDown
        skin.add("default", defaultButton)

        val toggleButton = TextButton.TextButtonStyle(defaultButton)
        toggleButton.checked = buttonChecked
        toggleButton.checkedFontColor = dark
        skin.add("toggle", toggleButton)

        val dangerButton = TextButton.TextButtonStyle(defaultButton)
        dangerButton.checked = buttonDanger
        dangerButton.checkedFontColor = text
        skin.add("danger", dangerButton)

        val scrollStyle = ScrollPane.ScrollPaneStyle()
        scrollStyle.hScroll = scrollTrack
        scrollStyle.hScrollKnob = scrollKnob
        scrollStyle.vScroll = scrollTrack
        scrollStyle.vScrollKnob = scrollKnob
        skin.add("default", scrollStyle)

        skin.add("default", Window.WindowStyle(font, cyan, panel))
        return skin
    }

    private fun addBadge(skin: Skin, font: BitmapFont, name: String, fill: Color, textColor: Color) {
        val style = Label.LabelStyle(font, textColor)
        style.background = bordered(skin, "$name-bg", fill, fill, 10f)
        skin.add(name, style)
    }

    private fun bordered(skin: Skin, name: String, fill: Color, border: Color, padding: Float): Drawable {
        val size = 12
        val edge = 2
        val pixmap = Pixmap(size, size, Pixmap.Format.RGBA8888)
        pixmap.setBlending(Pixmap.Blending.None)
        pixmap.setColor(border)
        pixmap.fill()
        pixmap.setColor(fill)
        pixmap.fillRectangle(edge, edge, size - edge * 2, size - edge * 2)
        val texture = Texture(pixmap)
        pixmap.dispose()
        skin.add("$name-texture", texture)

        val drawable = NinePatchDrawable(NinePatch(texture, 3, 3, 3, 3))
        drawable.leftWidth = padding
        drawable.rightWidth = padding
        drawable.topHeight = padding
        drawable.bottomHeight = padding
        skin.add(name, drawable, Drawable::class.java)
        return drawable
    }
}
