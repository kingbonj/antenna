package net.programmierecke.radiodroid2.station

import androidx.annotation.DrawableRes
import net.programmierecke.radiodroid2.R

/** The Android discovery shelf uses operator streams independently of the search directory. */
object SuggestedStations {
    private const val PREFIX = DataRadioStation.LOCAL_STATION_PREFIX + "suggested:"

    private data class Station(val key: String, val name: String, val stream: String, val website: String,
                               val genre: String, @DrawableRes val cover: Int, val rainwaveChannel: Int? = null) {
        val id get() = PREFIX + key

        fun toRadioStation() = DataRadioStation().apply {
            StationUuid = id
            Name = name
            StreamUrl = stream
            HomePageUrl = website
            TagsAll = genre
        }
    }

    private val stations = listOf(
        rainwave(5, "all", "All", "video game music,remixes and covers", R.drawable.suggested_rainwave_all),
        rainwave(1, "game", "Game", "video game soundtracks", R.drawable.suggested_rainwave_game),
        rainwave(2, "ocremix", "OC ReMix", "OverClocked ReMix", R.drawable.suggested_rainwave_ocremix),
        rainwave(3, "covers", "Covers", "video game covers and arrangements", R.drawable.suggested_rainwave_covers),
        rainwave(4, "chiptune", "Chiptunes", "chiptunes", R.drawable.suggested_rainwave_chiptune),
        rainwave(6, "chill", "Chill", "relaxing video game music", R.drawable.suggested_rainwave_chill),
        nightride("nightride", "Nightride FM", "synthwave,retrowave,outrun", R.drawable.suggested_nightride),
        nightride("chillsynth", "Chillsynth FM", "chillsynth,chillwave", R.drawable.suggested_nightride_chillsynth),
        nightride("datawave", "Datawave FM", "glitchy synthwave,IDM", R.drawable.suggested_nightride_datawave),
        nightride("spacesynth", "Spacesynth FM", "spacesynth,space disco", R.drawable.suggested_nightride_spacesynth),
        nightride("darksynth", "Darksynth", "darksynth,cyberpunk,synthmetal", R.drawable.suggested_nightride_darksynth),
        nightride("horrorsynth", "Horrorsynth", "horrorsynth,witch house", R.drawable.suggested_nightride_horrorsynth),
        nightride("ebsm", "EBSM", "EBSM,industrial", R.drawable.suggested_nightride_ebsm),
        liquid("dos", "Liquid DOS", "MS-DOS game music", R.drawable.suggested_liquid_dos),
        liquid("doom", "Liquid Doom", "Doom game music", R.drawable.suggested_liquid_doom),
    )

    private val byId = stations.associateBy { it.id }

    @JvmStatic
    fun list(): List<DataRadioStation> = stations.map(Station::toRadioStation)

    @DrawableRes
    internal fun cover(stationId: String?): Int? = byId[stationId]?.cover

    @JvmStatic
    fun rainwaveChannel(stationId: String?): Int? = byId[stationId]?.rainwaveChannel

    private fun rainwave(channel: Int, mount: String, name: String, genre: String, @DrawableRes cover: Int) =
        Station("rainwave_$mount", "Rainwave $name", "https://relay.rainwave.cc/$mount.mp3",
            "https://rainwave.cc/$mount/", genre, cover, channel)

    private fun nightride(mount: String, name: String, genre: String, @DrawableRes cover: Int) =
        Station("nightride_$mount", name, "https://stream.nightride.fm/$mount.mp3",
            "https://nightride.fm/?station=$mount", genre, cover)

    private fun liquid(mount: String, name: String, genre: String, @DrawableRes cover: Int) =
        Station("liquid_$mount", name, "http://liquiddoom.net:8000/$mount", "http://liquiddoom.net/", genre, cover)
}
