package net.programmierecke.radiodroid2.utils

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.*
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import java.io.IOException
import java.util.*
import java.util.concurrent.Executors
import net.programmierecke.radiodroid2.station.DataRadioStation

private const val INVALID_CONTENT_ID: Long = -1

@SuppressLint("RestrictedApi")
class TvChannelManager(val app: RadioDroidApp) : Observer {
    private val worker = Executors.newSingleThreadExecutor()
    private val helper by lazy { PreviewChannelHelper(app) }
    private var channelId = INVALID_CONTENT_ID

    init {
        scheduleUpdate()
    }

    private fun createDefaultChannel(): Long = try {
        val channel = with(PreviewChannel.Builder()) {
            setDisplayName(app.getString(R.string.app_name))
            setDescription(app.getString(R.string.app_name))
            setAppLinkIntent(Intent(app, ActivityMain::class.java))
            AppCompatResources.getDrawable(app, R.drawable.ic_launcher)?.toBitmap()?.also { logo ->
                setLogo(logo)
            }
            build()
        }
        helper.publishChannel(channel)
    } catch (e: IOException) {
        Log.e(TAG, "Failed to create a channel", e)
        INVALID_CONTENT_ID
    }

    @RequiresApi(26)
    private fun publishStarred(stations: List<DataRadioStation>) {
        if (channelId == INVALID_CONTENT_ID) {
            channelId = helper.allChannels.firstOrNull()?.id ?: createDefaultChannel()
            if (channelId == INVALID_CONTENT_ID) return
        }

        val programsUri = TvContractCompat.buildPreviewProgramsUriForChannel(channelId)
        val starredPrograms = mutableMapOf<String, PreviewProgram>()
        app.contentResolver.query(programsUri, PreviewProgram.PROJECTION, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val program = PreviewProgram.fromCursor(cursor)
                starredPrograms[program.contentId] = program
            }
        } ?: return

        for (station in stations) {
            val existingProgram = starredPrograms[station.StationUuid]
            val programBuilder = existingProgram?.let {
                PreviewProgram.Builder(it)
            } ?: PreviewProgram.Builder()

            val intent = Intent(
                    ActivityMain.ACTION_PLAY_STATION_BY_UUID,
                    null,
                    app,
                    ActivityMain::class.java
            ).putExtra(ActivityMain.EXTRA_STATION_UUID, station.StationUuid)

            val program = with(programBuilder) {
                setChannelId(channelId)
                setContentId(station.StationUuid)
                setType(TvContractCompat.PreviewPrograms.TYPE_STATION)
                setTitle(station.Name)
                station.IconUrl?.takeIf { it.isNotBlank() }?.toUri()?.let { art ->
                    setPosterArtUri(art)
                    setLogoUri(art)
                }
                setIntent(intent)
                setLive(true)
                build()
            }

            if (existingProgram == null) {
                Log.d(TAG, "Adding $station")
                helper.publishPreviewProgram(program)
            } else {
                Log.d(TAG, "Updating $station")
                helper.updatePreviewProgram(existingProgram.id, program)
                starredPrograms.remove(existingProgram.contentId)
            }
        }

        for (program in starredPrograms.values) {
            Log.d(TAG, "Deleting programme $program")
            helper.deletePreviewProgram(program.id)
        }
        if (stations.isNotEmpty()) {
            Log.d(TAG, "Requesting channel to be browseable")
            TvContractCompat.requestChannelBrowsable(app, channelId)
        }
    }

    override fun update(p0: Observable?, p1: Any?) {
        scheduleUpdate()
    }

    private fun scheduleUpdate() {
        if (Build.VERSION.SDK_INT < 26) return
        val stations = app.favouriteManager.list.toList()
        worker.execute {
            try {
                publishStarred(stations)
            } catch (error: RuntimeException) {
                Log.w(TAG, "TV provider could not update favorites", error)
            } catch (error: IOException) {
                Log.w(TAG, "Could not publish TV favorites", error)
            }
        }
    }

    companion object {
        private val TAG = TvChannelManager::class.java.simpleName
    }
}
