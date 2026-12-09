package net.programmierecke.radiodroid2

import android.accounts.Account
import android.content.Context
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit

internal class YouTubeLibraryAccess(fragment: Fragment) {
    private val model = ViewModelProvider(fragment.requireActivity())[YouTubeAccountViewModel::class.java]
    private val tokens = YouTubeAccountTokens(fragment.requireContext())

    fun observe(fragment: Fragment, changed: (String?) -> Unit) {
        model.state.observe(fragment.viewLifecycleOwner) { changed(it.account) }
    }

    fun token(email: String) = tokens.token(email)
    fun invalidate(token: String) = tokens.invalidate(token)
}

internal class YouTubeAccountTokens(context: Context) {
    private val app = context.applicationContext
    private val client = Identity.getAuthorizationClient(app)

    fun linkedAccount(): String? = YouTubeAccountViewModel.readLinkedAccount(app)

    // These calls run on the library IO dispatcher. Consent is only launched from Settings.
    fun token(email: String): String {
        val scope = YouTubeAccountViewModel.YOUTUBE_READ_ONLY
        val request = AuthorizationRequest.builder().setAccount(Account(email, "com.google"))
            .setRequestedScopes(listOf(Scope(scope))).build()
        val grant = Tasks.await(client.authorize(request), 20, TimeUnit.SECONDS)
        return grant.accessToken?.takeIf { !grant.hasResolution() && scope in grant.grantedScopes.orEmpty() }
            ?: throw LibraryFailure(R.string.youtube_library_grant)
    }

    fun invalidate(token: String) {
        Tasks.await(client.clearToken(ClearTokenRequest.builder().setToken(token).build()), 20, TimeUnit.SECONDS)
    }
}
