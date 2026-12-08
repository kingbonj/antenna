package net.programmierecke.radiodroid2

import androidx.fragment.app.Fragment

internal class YouTubeLibraryAccess(fragment: Fragment) {
    fun observe(fragment: Fragment, changed: (String?) -> Unit) = changed(null)
    fun token(email: String): String = throw LibraryFailure(R.string.youtube_library_grant)
    fun invalidate(token: String) = Unit
}
