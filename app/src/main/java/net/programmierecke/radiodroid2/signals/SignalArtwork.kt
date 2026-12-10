package net.programmierecke.radiodroid2.signals

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64

internal object SignalArtwork {
    fun decode(data: String, maxEdge: Int): Bitmap? = runCatching {
        val bytes = Base64.decode(data, Base64.DEFAULT)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val edge = maxOf(options.outWidth, options.outHeight)
        if (edge <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (edge / options.inSampleSize > maxEdge) options.inSampleSize *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }.getOrNull()
}
