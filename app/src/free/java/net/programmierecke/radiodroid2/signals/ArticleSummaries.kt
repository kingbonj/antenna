package net.programmierecke.radiodroid2.signals

import android.content.Context

internal object ArticleSummaries {
    suspend fun available(context: Context): Boolean = false
    suspend fun summarize(context: Context, article: String): String? = null
}
