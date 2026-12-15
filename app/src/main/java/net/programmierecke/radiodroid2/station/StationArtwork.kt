package net.programmierecke.radiodroid2.station

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toBitmap
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import jp.wasabeef.picasso.transformations.CropCircleTransformation
import jp.wasabeef.picasso.transformations.CropSquareTransformation
import jp.wasabeef.picasso.transformations.RoundedCornersTransformation
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.Utils
import net.programmierecke.radiodroid2.widgets.WidgetPlayers
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

object StationArtwork {
    const val ACTION_CHANGED = "net.programmierecke.radiodroid2.station.artwork.changed"
    private const val MAX_IMAGE_EDGE = 768
    internal const val DEFAULT_COLOR = 0xff3c3836.toInt()
    private val hexPattern = Regex("#?[0-9a-fA-F]{6}")
    private val imageName = Regex("[0-9a-f-]{36}\\.png")
    private val genericCovers = intArrayOf(
        R.drawable.artwork_radio, R.drawable.artwork_general_headphones, R.drawable.artwork_general_tower,
        R.drawable.artwork_general_vinyl, R.drawable.artwork_general_signal
    )

    internal sealed interface Choice {
        data class Symbol(val symbol: ArtworkSymbol, val color: Int) : Choice
        data class Image(val filename: String) : Choice
    }

    private fun identity(station: DataRadioStation): String =
        station.StationUuid.orEmpty().ifBlank { station.StreamUrl.orEmpty().ifBlank { station.Name.orEmpty() } }

    private fun preferences(context: Context) =
        context.getSharedPreferences("station_artwork", Context.MODE_PRIVATE)

    private fun streamGenres(context: Context) =
        context.getSharedPreferences("station_artwork_stream_genres", Context.MODE_PRIVATE)

    private fun imageFile(context: Context, filename: String) =
        File(File(context.filesDir, "station-artwork"), filename)

    internal fun choice(context: Context, station: DataRadioStation): Choice? {
        val saved = preferences(context).getString(identity(station), null) ?: return null
        if (imageName.matches(saved)) return Choice.Image(saved).takeIf { imageFile(context, saved).isFile }
        val (symbolName, hex) = saved.split('|', limit = 2).takeIf { it.size == 2 } ?: return null
        val symbol = ArtworkSymbol.entries.firstOrNull { it.name == symbolName } ?: return null
        return Choice.Symbol(symbol, parseColor(hex) ?: return null)
    }

    internal fun parseColor(hex: String): Int? = hex.trim().takeIf(hexPattern::matches)
        ?.let { Color.parseColor("#" + it.removePrefix("#")) }

    internal fun formatColor(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xffffff)

    @JvmStatic
    fun hasCustomArtwork(context: Context, station: DataRadioStation): Boolean = choice(context, station) != null

    private fun automaticCover(context: Context, station: DataRadioStation): Int {
        SuggestedStations.cover(station.StationUuid)?.let { return it }
        StationArtworkGenre.fromTags(station.TagsAll)?.let { return it.cover }
        val key = identity(station)
        val streamGenre = streamGenres(context).getString(key, null)
        return StationArtworkGenre.entries.firstOrNull { it.name == streamGenre }?.cover
            ?: genericCovers[Math.floorMod(key.hashCode(), genericCovers.size)]
    }

    @JvmStatic
    fun rememberStreamGenre(context: Context, station: DataRadioStation?, genre: String?) {
        if (station == null || genre.isNullOrBlank() || StationArtworkGenre.fromTags(station.TagsAll) != null) return
        val recognized = StationArtworkGenre.fromTags(genre) ?: return
        val prefs = streamGenres(context)
        val key = identity(station)
        if (prefs.getString(key, null) == recognized.name) return
        prefs.edit().putString(key, recognized.name).apply()
        announceChange(context, station)
    }

    private fun stationImage(station: DataRadioStation): Uri? =
        station.IconUrl?.trim()?.takeIf(String::isNotEmpty)?.let(Uri::parse)
            ?.takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) }

    private fun artworkUri(context: Context, station: DataRadioStation, choice: Choice?): Uri? =
        when (choice) {
            is Choice.Image -> Uri.fromFile(imageFile(context, choice.filename))
            is Choice.Symbol -> null
            null -> stationImage(station)
        }

    private fun fallback(context: Context, station: DataRadioStation, choice: Choice?): Drawable =
        if (choice is Choice.Symbol) SymbolArtwork(context, choice.symbol, choice.color)
        else requireNotNull(AppCompatResources.getDrawable(context, automaticCover(context, station)))

    @JvmStatic
    fun bind(view: ImageView, station: DataRadioStation?, sizeDp: Int) {
        val picasso = Picasso.get()
        if (station == null) {
            picasso.cancelRequest(view)
            view.setImageResource(R.drawable.ic_launcher)
            return
        }
        val context = view.context
        val choice = choice(context, station)
        val drawable = fallback(context, station, choice)
        val uri = artworkUri(context, station, choice)
        if (uri == null) {
            picasso.cancelRequest(view)
            view.setImageDrawable(drawable)
            return
        }
        val size = (sizeDp * context.resources.displayMetrics.density).roundToInt().coerceIn(1, MAX_IMAGE_EDGE)
        picasso.load(uri).resize(size, size).centerInside().onlyScaleDown()
            .placeholder(drawable).error(drawable).into(view)
    }

    @JvmStatic
    fun bindTrackArtwork(view: ImageView, station: DataRadioStation, trackArtUrl: String) {
        val context = view.context
        val drawable = fallback(context, station, choice(context, station))
        val picasso = Picasso.get()
        picasso.load(trackArtUrl).resize(MAX_IMAGE_EDGE, MAX_IMAGE_EDGE).centerInside().onlyScaleDown()
            .noPlaceholder().error(drawable).into(view, object : com.squareup.picasso.Callback {
                override fun onSuccess() = Unit
                override fun onError(e: Exception?) = bind(view, station, 256)
            })
    }

    @JvmStatic
    fun browserArtworkUri(context: Context, station: DataRadioStation): Uri =
        stationImage(station)?.takeUnless { hasCustomArtwork(context, station) }
            ?: Utils.resourceToUri(context.resources, automaticCover(context, station))

    @JvmStatic
    fun loadShortcut(context: Context, station: DataRadioStation, target: Target) {
        val choice = choice(context, station)
        val drawable = fallback(context, station, choice)
        val size = 128
        val transform = if (Utils.useCircularIcons(context)) CropCircleTransformation() else CropSquareTransformation()
        val uri = artworkUri(context, station, choice)
        if (uri == null) {
            target.onBitmapLoaded(transform.transform(drawable.toBitmap(size, size)), Picasso.LoadedFrom.MEMORY)
            return
        }
        Picasso.get().load(uri).resize(size, size).centerCrop().error(drawable).transform(transform)
            .transform(RoundedCornersTransformation(12, 2, RoundedCornersTransformation.CornerType.ALL))
            .into(target)
    }

    internal fun loadWidget(context: Context, station: DataRadioStation, size: Int, target: Target) {
        val choice = choice(context, station)
        val drawable = fallback(context, station, choice)
        val uri = artworkUri(context, station, choice)
        if (uri == null) {
            target.onBitmapLoaded(drawable.toBitmap(size, size), Picasso.LoadedFrom.MEMORY)
            return
        }
        Picasso.get().load(uri).resize(size, size).centerInside().onlyScaleDown().error(drawable).into(target)
    }

    internal fun saveSymbol(context: Context, station: DataRadioStation, symbol: ArtworkSymbol, color: Int) =
        save(context, station, "${symbol.name}|${formatColor(color)}")

    internal fun reset(context: Context, station: DataRadioStation) = save(context, station, null)

    @Synchronized
    private fun save(context: Context, station: DataRadioStation, value: String?) {
        val prefs = preferences(context)
        val key = identity(station)
        val previous = prefs.getString(key, null)
        if (!prefs.edit().putString(key, value).commit()) throw IOException("Could not save artwork")
        if (previous != null && previous != value && imageName.matches(previous)) {
            imageFile(context, previous).delete()
        }
        announceChange(context, station)
    }

    private fun announceChange(context: Context, station: DataRadioStation) {
        WidgetPlayers.artworkChanged(context, station.StationUuid.orEmpty())
        val broadcasts = LocalBroadcastManager.getInstance(context)
        broadcasts.sendBroadcast(Intent(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED)
            .putExtra(DataRadioStation.RADIO_STATION_UUID, station.StationUuid))
        broadcasts.sendBroadcast(Intent(ACTION_CHANGED)
            .putExtra(DataRadioStation.RADIO_STATION_UUID, station.StationUuid))
    }

    internal fun importImage(context: Context, station: DataRadioStation, uri: Uri) {
        val filename = "${UUID.randomUUID()}.png"
        val file = imageFile(context, filename)
        val bitmap = decodeImage(context, uri)
        try {
            file.parentFile?.mkdirs()
            file.outputStream().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    throw IOException("Could not encode artwork")
                output.fd.sync()
            }
            save(context, station, filename)
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeImage(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = info.size
                val edge = maxOf(size.width, size.height)
                if (edge > MAX_IMAGE_EDGE) {
                    val scale = MAX_IMAGE_EDGE.toFloat() / edge
                    decoder.setTargetSize(
                        (size.width * scale).roundToInt().coerceAtLeast(1),
                        (size.height * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val edge = maxOf(options.outWidth, options.outHeight)
        if (edge <= 0) throw IOException("Invalid image")
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (edge / options.inSampleSize > MAX_IMAGE_EDGE) options.inSampleSize *= 2
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Invalid image")
        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: IOException) {
            null
        }
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        if (matrix.isIdentity) return bitmap
        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (bitmap !== oriented) bitmap.recycle()
        return oriented
    }
}
