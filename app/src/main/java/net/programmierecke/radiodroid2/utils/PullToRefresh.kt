package net.programmierecke.radiodroid2.utils

import android.graphics.Color
import android.view.View
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.Job
import net.programmierecke.radiodroid2.Utils

internal fun SwipeRefreshLayout.refreshAtTopOf(list: View, refresh: () -> Job?) {
    setOnChildScrollUpCallback { _, _ -> list.canScrollVertically(-1) }
    setColorSchemeColors(Utils.getAccentColor(context))
    setProgressBackgroundColorSchemeColor(
        Utils.themeAttributeToColor(com.google.android.material.R.attr.colorSurface, context, Color.WHITE)
    )
    setOnRefreshListener {
        val job = refresh()
        if (job == null) isRefreshing = false
        else job.invokeOnCompletion { post { isRefreshing = false } }
    }
}
