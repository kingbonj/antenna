package net.programmierecke.radiodroid2.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.SizeF
import android.util.SparseArray
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.StationSaveManager
import net.programmierecke.radiodroid2.players.PlayState
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.station.StationArtwork
import kotlin.math.roundToInt

/** Playback state is shared. Every widget keeps its own configured source. */
object WidgetPlayers {
    private val providers = mapOf(
        CompactWidgetProvider::class.java to R.layout.widget_compact,
        MediumWidgetProvider::class.java to R.layout.widget_medium,
        LargeWidgetProvider::class.java to R.layout.widget_large
    )
    private var playback = Playback(null, PlayState.Idle, "", false)
    private var collection: Pair<Int, StationSaveManager>? = null
    private val artwork = SparseArray<Cover>()
    private val main = Handler(Looper.getMainLooper())
    private val compact = SizeF(146f, 48f)
    private val wideCompact = SizeF(302f, 48f)
    private val medium = SizeF(208f, 108f)
    private val wideMedium = SizeF(302f, 108f)
    private val large = SizeF(250f, 148f)
    private val wide = SizeF(302f, 148f)
    private val tall = SizeF(342f, 186f)
    private val portrait = SizeF(302f, 308f)

    private data class Playback(
        val station: WidgetEntry?,
        val state: PlayState,
        val track: String,
        val seekable: Boolean,
        val queue: StationSaveManager? = null
    )

    private data class Display(
        val title: String,
        val subtitle: String,
        val entry: WidgetEntry?,
        val playing: Boolean,
        val skip: Boolean,
        val seek: Boolean,
        val configured: Boolean
    )

    private class Cover(val entry: WidgetEntry, val target: Target) {
        var bitmap: Bitmap? = null
    }

    internal fun ids(context: Context): List<Int> {
        val manager = AppWidgetManager.getInstance(context)
        return providers.keys.flatMap { manager.getAppWidgetIds(ComponentName(context, it)).toList() }
    }

    internal fun isManaged(context: Context, id: Int): Boolean {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return false
        val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider ?: return false
        return providers.keys.any { provider == ComponentName(context, it) }
    }

    @JvmStatic
    fun sessionChanged(context: Context, station: DataRadioStation?, state: PlayState, track: String, seekable: Boolean) {
        val next = Playback(station?.let(::WidgetEntry), state, track, seekable, station?.queue)
        if (playback == next) return
        playback = next
        refresh(context)
    }

    @JvmStatic
    fun refresh(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { refresh(context.applicationContext) }
            return
        }
        ids(context).forEach { update(context, it) }
    }

    @JvmStatic
    fun artworkChanged(context: Context, stationId: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { artworkChanged(context.applicationContext, stationId) }
            return
        }
        for (id in ids(context)) {
            if (artwork[id]?.entry?.id != stationId) continue
            clearCover(id)
            update(context, id)
        }
    }

    internal fun forget(id: Int) {
        clearCover(id)
        if (collection?.first == id) collection = null
    }

    private fun clearCover(id: Int) {
        artwork[id]?.let { Picasso.get().cancelRequest(it.target) }
        artwork.remove(id)
    }

    internal fun entries(context: Context, source: WidgetSource): List<WidgetEntry> =
        when (source) {
            is WidgetSource.Item -> {
                val saved = (context.applicationContext as RadioDroidApp).favouriteManager.getById(source.entry.id)
                listOf(saved?.let(::WidgetEntry) ?: source.entry)
            }
            is WidgetSource.Series -> source.episodes
            WidgetSource.Favorites -> (context.applicationContext as RadioDroidApp).favouriteManager.list
                .filter { it.Working && !it.DeletedOnServer }.map(::WidgetEntry)
        }

    internal fun owns(id: Int, source: WidgetSource, station: DataRadioStation?): Boolean =
        station != null && owns(id, source, WidgetEntry(station), station.queue)

    private fun owns(id: Int, source: WidgetSource, entry: WidgetEntry, queue: StationSaveManager?): Boolean =
        when (source) {
            is WidgetSource.Item -> if (source.entry.id.isEmpty()) entry.url == source.entry.url else entry.id == source.entry.id
            else -> collection?.let { it.first == id && it.second === queue } == true
        }

    internal fun makeStation(context: Context, id: Int, source: WidgetSource, direction: Int): DataRadioStation? {
        if (source is WidgetSource.Item) return entries(context, source).first().station()
        val stations = entries(context, source).map(WidgetEntry::station)
        if (stations.isEmpty()) return null
        val selected = when (direction) {
            -1 -> stations.last()
            1 -> stations.getOrElse(1) { stations.first() }
            else -> stations.first()
        }
        val app = context.applicationContext as RadioDroidApp
        val queue = StationSaveManager.playbackSnapshot(app, stations,
            if (source == WidgetSource.Favorites) app.favouriteManager else null)
        collection = id to queue
        return selected.forQueue(queue)
    }

    internal fun update(context: Context, id: Int) {
        val manager = AppWidgetManager.getInstance(context)
        val provider = manager.getAppWidgetInfo(id)?.provider ?: return
        val defaultLayout = providers.entries.firstOrNull { ComponentName(context, it.key) == provider }?.value ?: return
        val source = WidgetSources.read(context, id)
        val display = display(context, id, source)
        val cover = artwork[id]?.takeIf { it.entry == display.entry }
        val views = if (Build.VERSION.SDK_INT >= 31) {
            RemoteViews(buildMap {
                put(compact, render(context, id, R.layout.widget_compact, display, cover))
                put(wideCompact, render(context, id, R.layout.widget_compact, display, cover, transport = true))
                put(medium, render(context, id, R.layout.widget_medium, display, cover))
                put(wideMedium, render(context, id, R.layout.widget_medium, display, cover))
                for ((size, artSize) in listOf(large to 72f, wide to 124f, tall to 160f)) {
                    put(size, render(context, id, R.layout.widget_large, display, cover, artSize))
                }
                put(portrait, render(context, id, R.layout.widget_large_portrait, display, cover))
            })
        } else {
            val options = manager.getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            val layout = when {
                width == 0 || height == 0 -> defaultLayout
                width >= portrait.width && height >= portrait.height -> R.layout.widget_large_portrait
                width >= large.width && height >= large.height -> R.layout.widget_large
                width >= medium.width && height >= medium.height -> R.layout.widget_medium
                else -> R.layout.widget_compact
            }
            render(context, id, layout, display, cover,
                transport = layout != R.layout.widget_compact || width >= wideCompact.width)
        }
        manager.updateAppWidget(id, views)
        if (artwork[id]?.entry == display.entry) return
        clearCover(id)
        display.entry?.let { loadCover(context.applicationContext, id, it) }
    }

    private fun display(context: Context, id: Int, source: WidgetSource?): Display {
        val configured = source != null
        val items = source?.let { entries(context, it) }.orEmpty()
        val active = playback.station?.takeIf { source != null && owns(id, source, it, playback.queue) }
        val entry = active ?: items.firstOrNull()
        val title = when (source) {
            is WidgetSource.Item -> entry?.name.orEmpty()
            is WidgetSource.Series -> source.show.title
            WidgetSource.Favorites -> context.getString(R.string.nav_item_starred)
            null -> context.getString(R.string.app_name)
        }
        val subtitle = when {
            !configured -> context.getString(R.string.widget_configure)
            items.isEmpty() -> context.getString(R.string.widget_empty_favorites)
            active != null && playback.state == PlayState.PrePlaying -> context.getString(R.string.widget_loading)
            source !is WidgetSource.Item -> entry?.name.orEmpty()
            active != null && playback.track.isNotEmpty() -> playback.track
            else -> entry?.subtitle.orEmpty()
        }
        val playing = active != null && (playback.state == PlayState.Playing || playback.state == PlayState.PrePlaying)
        val seek = source is WidgetSource.Item && active != null && playback.seekable
        return Display(title, subtitle, entry, playing, source !is WidgetSource.Item && items.size > 1, seek, configured)
    }

    private fun render(context: Context, id: Int, layout: Int, state: Display, cover: Cover?, artSize: Float = 0f,
                       transport: Boolean = layout != R.layout.widget_compact): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            val open = PendingIntent.getActivity(context, id, Intent(context, ActivityMain::class.java)
                .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
            setTextViewText(R.id.widget_title, state.title)
            setTextViewText(R.id.widget_subtitle, state.subtitle)
            val showSubtitle = state.subtitle.isNotEmpty() &&
                (layout != R.layout.widget_compact || context.resources.configuration.fontScale < 1.5f)
            setViewVisibility(R.id.widget_subtitle, when {
                showSubtitle -> View.VISIBLE
                layout == R.layout.widget_large -> View.INVISIBLE
                else -> View.GONE
            })
            setOnClickPendingIntent(R.id.widget_artwork, open)
            val art = cover?.bitmap
            if (art != null) setImageViewBitmap(R.id.widget_artwork, art)
            else setImageViewResource(R.id.widget_artwork, R.mipmap.ic_launcher)
            // Share the artwork across layouts and both image views in the RemoteViews bitmap cache.
            setImageViewBitmap(R.id.widget_backdrop, art)
            setOnClickPendingIntent(R.id.widget_backdrop, if (art != null) open else null)
            setViewVisibility(R.id.widget_art_shade, if (art != null) View.VISIBLE else View.GONE)
            val titleInk = if (art != null) R.color.textColorPrimaryDark else R.color.widget_ink
            val subtitleInk = if (art != null) R.color.widget_art_secondary else R.color.widget_secondary
            if (Build.VERSION.SDK_INT >= 31) {
                setColor(R.id.widget_title, "setTextColor", titleInk)
                setColor(R.id.widget_subtitle, "setTextColor", subtitleInk)
                setColorStateList(R.id.widget_previous, "setImageTintList", titleInk)
                setColorStateList(R.id.widget_next, "setImageTintList", titleInk)
            } else {
                setTextColor(R.id.widget_title, context.getColor(titleInk))
                setTextColor(R.id.widget_subtitle, context.getColor(subtitleInk))
                setInt(R.id.widget_previous, "setColorFilter", context.getColor(titleInk))
                setInt(R.id.widget_next, "setColorFilter", context.getColor(titleInk))
            }
            if (Build.VERSION.SDK_INT >= 31 && artSize > 0f) {
                setViewLayoutWidth(R.id.widget_artwork, artSize, TypedValue.COMPLEX_UNIT_DIP)
                setViewLayoutHeight(R.id.widget_artwork, artSize, TypedValue.COMPLEX_UNIT_DIP)
            }
            setImageViewResource(R.id.widget_toggle, if (state.playing) R.drawable.widget_pause else R.drawable.widget_play)
            setContentDescription(R.id.widget_toggle, context.getString(if (state.playing) R.string.detail_pause else R.string.detail_play))
            setOnClickPendingIntent(R.id.widget_toggle, when {
                !state.configured -> configureIntent(context, id)
                state.entry == null -> open
                else -> WidgetActions.pending(context, id, WidgetActions.TOGGLE)
            })
            if (layout != R.layout.widget_compact) setOnClickPendingIntent(R.id.widget_logo, open)
            val navigation = transport && (state.skip || state.seek)
            setViewVisibility(R.id.widget_previous, if (navigation) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_next, if (navigation) View.VISIBLE else View.GONE)
            if (navigation) {
                setImageViewResource(R.id.widget_previous, if (state.seek) R.drawable.widget_rewind else R.drawable.widget_previous)
                setImageViewResource(R.id.widget_next, if (state.seek) R.drawable.widget_forward else R.drawable.widget_next)
                setContentDescription(R.id.widget_previous, context.getString(if (state.seek) R.string.widget_rewind else R.string.widget_previous))
                setContentDescription(R.id.widget_next, context.getString(if (state.seek) R.string.widget_forward else R.string.widget_next))
                setOnClickPendingIntent(R.id.widget_previous, WidgetActions.pending(context, id, WidgetActions.PREVIOUS))
                setOnClickPendingIntent(R.id.widget_next, WidgetActions.pending(context, id, WidgetActions.NEXT))
            }
        }

    private fun configureIntent(context: Context, id: Int): PendingIntent =
        PendingIntent.getActivity(context, id, Intent(context, WidgetSetupActivity::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).setData(Uri.parse("antenna-widget://configure/$id"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_IMMUTABLE)

    private fun loadCover(context: Context, id: Int, entry: WidgetEntry) {
        val edge = (180 * context.resources.displayMetrics.density).roundToInt().coerceIn(180, 384)
        val target = object : Target {
            override fun onPrepareLoad(placeHolderDrawable: Drawable?) = Unit
            override fun onBitmapFailed(error: Exception, drawable: Drawable?) {
                drawable?.let { publish(it.toBitmap(edge, edge)) }
            }
            override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) = publish(bitmap)

            private fun publish(bitmap: Bitmap) {
                val latest = artwork[id]?.takeIf { it.target === this } ?: return
                latest.bitmap = bitmap
                update(context, id)
            }
        }
        artwork.put(id, Cover(entry, target))
        StationArtwork.loadWidget(context, entry.station(), edge, target)
    }
}
