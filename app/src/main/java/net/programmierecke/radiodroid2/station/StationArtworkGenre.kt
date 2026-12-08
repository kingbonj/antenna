package net.programmierecke.radiodroid2.station

import androidx.annotation.DrawableRes
import net.programmierecke.radiodroid2.R
import java.text.Normalizer
import java.util.Locale

internal enum class StationArtworkGenre(@param:DrawableRes val cover: Int, vararg aliases: String) {
    HIP_HOP(R.drawable.artwork_hiphop, "hip hop", "hiphop", "rap", "trap", "grime"),
    CLASSICAL(R.drawable.artwork_classical, "classical", "opera", "baroque", "orchestral", "symphonic"),
    JAZZ(R.drawable.artwork_jazz, "jazz", "smoothjazz", "bebop", "big band", "swing"),
    SOUL(R.drawable.artwork_soul, "soul", "r b", "r and b", "rnb", "rhythm and blues", "motown", "funk", "gospel"),
    BLUES(R.drawable.artwork_blues, "blues", "delta blues"),
    REGGAE(R.drawable.artwork_reggae, "reggae", "roots reggae", "dub", "ska", "dancehall"),
    LATIN(R.drawable.artwork_latin, "latin", "latino", "salsa", "bachata", "merengue", "cumbia",
        "reggaeton", "samba", "bossa nova", "tango", "banda"),
    COUNTRY(R.drawable.artwork_country, "country", "americana", "bluegrass", "honky tonk"),
    FOLK(R.drawable.artwork_folk, "folk", "acoustic", "singer songwriter", "celtic"),
    AMBIENT(R.drawable.artwork_ambient, "ambient", "chill", "chillout", "downtempo", "lo fi",
        "lofi", "relaxation", "meditation", "new age"),
    ELECTRONIC(R.drawable.artwork_electronic, "electronic", "electronica", "edm", "dance", "house",
        "trance", "techno", "dubstep", "drum and bass", "breakbeat", "synthwave"),
    ROCK(R.drawable.artwork_rock, "rock", "metal", "punk", "grunge", "hardcore", "alternative", "emo"),
    TALK(R.drawable.artwork_talk, "news", "talk", "spoken word", "sports", "sport", "podcast",
        "public radio", "community news"),
    WORLD(R.drawable.artwork_world, "world music", "world", "afrobeats", "afrobeat", "bollywood",
        "traditional", "ethnic"),
    POP(R.drawable.artwork_pop, "pop", "top 40", "top40", "chart", "charts", "adult contemporary", "disco");

    private val words = aliases.map { " $it " }

    companion object {
        private val marks = Regex("\\p{M}+")
        private val separators = Regex("[^\\p{L}\\p{N}]+")

        fun fromTags(tags: String?): StationArtworkGenre? {
            for (tag in tags.orEmpty().split(',', ';', '/')) {
                val words = Normalizer.normalize(tag.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                    .replace(marks, "").replace(separators, " ").trim()
                if (words.isEmpty()) continue
                val phrase = " $words "
                entries.firstOrNull { genre -> genre.words.any(phrase::contains) }?.let { return it }
            }
            return null
        }
    }
}
