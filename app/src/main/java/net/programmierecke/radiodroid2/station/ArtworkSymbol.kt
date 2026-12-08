package net.programmierecke.radiodroid2.station

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.typeface.IIcon
import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial.Icon as Material
import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial.Icon2 as Material2
import com.mikepenz.iconics.utils.colorInt
import net.programmierecke.radiodroid2.R

internal enum class ArtworkSymbol(val icon: IIcon, @param:StringRes val label: Int) {
    RADIO(Material2.cmd_radio, R.string.artwork_symbol_radio),
    ANTENNA(Material2.cmd_radio_tower, R.string.artwork_symbol_antenna),
    HEADPHONES(Material2.cmd_headphones, R.string.artwork_symbol_headphones),
    VINYL(Material2.cmd_record_player, R.string.artwork_symbol_vinyl),
    SIGNAL(Material2.cmd_signal, R.string.artwork_symbol_signal),
    NOTE(Material2.cmd_music_note, R.string.artwork_symbol_note),
    ELECTRIC_GUITAR(Material.cmd_guitar_electric, R.string.artwork_symbol_electric_guitar),
    SAXOPHONE(Material2.cmd_saxophone, R.string.artwork_symbol_saxophone),
    VIOLIN(Material2.cmd_violin, R.string.artwork_symbol_violin),
    PIANO(Material2.cmd_piano, R.string.artwork_symbol_piano),
    MIXER(Material2.cmd_tune, R.string.artwork_symbol_mixer),
    MICROPHONE(Material2.cmd_microphone, R.string.artwork_symbol_microphone),
    ACOUSTIC_GUITAR(Material.cmd_guitar_acoustic, R.string.artwork_symbol_acoustic_guitar),
    LEAF(Material2.cmd_leaf, R.string.artwork_symbol_leaf),
    SPEAKER(Material2.cmd_speaker, R.string.artwork_symbol_speaker),
    TRUMPET(Material2.cmd_trumpet, R.string.artwork_symbol_trumpet),
    GLOBE(Material.cmd_earth, R.string.artwork_symbol_globe),
    MOON(Material2.cmd_weather_night, R.string.artwork_symbol_moon),
    NEWS(Material2.cmd_newspaper, R.string.artwork_symbol_news),
    HEART(Material2.cmd_heart, R.string.artwork_symbol_heart),
    MEGAPHONE(Material.cmd_bullhorn, R.string.artwork_symbol_megaphone),
    CASSETTE(Material.cmd_cassette, R.string.artwork_symbol_cassette),
    TROPHY(Material2.cmd_trophy, R.string.artwork_symbol_trophy),
    STARS(Material.cmd_creation, R.string.artwork_symbol_stars);
}

internal class SymbolArtwork(context: Context, symbol: ArtworkSymbol, backgroundColor: Int) : Drawable() {
    private val background = Paint().apply { color = backgroundColor }
    private val symbolDrawable = IconicsDrawable(context, symbol.icon).apply {
        colorInt(if (ColorUtils.calculateContrast(Color.WHITE, backgroundColor) >= ColorUtils.calculateContrast(Color.BLACK, backgroundColor))
            Color.WHITE else Color.BLACK)
    }

    override fun onBoundsChange(bounds: Rect) {
        val halfSize = (minOf(bounds.width(), bounds.height()) * 0.28f).toInt()
        val x = bounds.centerX()
        val y = bounds.centerY()
        symbolDrawable.setBounds(x - halfSize, y - halfSize, x + halfSize, y + halfSize)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, background)
        symbolDrawable.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {
        background.alpha = alpha
        symbolDrawable.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        background.colorFilter = colorFilter
        symbolDrawable.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth() = 256
    override fun getIntrinsicHeight() = 256
}
