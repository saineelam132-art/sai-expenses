package com.expensetracker.app.backup

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope

/**
 * Google sign-in, for one purpose and one scope: writing this app's own backups into the user's
 * Drive App Data folder.
 *
 * **What this account is and is not.** It is a Google account, used to address a private folder
 * in that account's Drive. It is unrelated to any bank, UPI app or broker: the app has never held
 * a financial credential and still does not, and nothing in the backup path can reach one. The
 * only authority requested is [SCOPE] — `drive.appdata` — which grants access to this app's
 * hidden folder and to *nothing else in Drive*. Signing in does not let the app read the user's
 * documents, photos or any other file, and Google enforces that, not this code.
 *
 * [SCOPE] is requested on its own, with no `requestIdToken` and no `requestServerAuthCode`: there
 * is no server in this app to send an identity assertion to.
 */
object DriveAuth {

    /** The single OAuth scope this app ever asks for. Spelled out rather than taken from
     * `DriveScopes` so the Drive client library is not needed just for a string constant. */
    const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"

    /** [GoogleAuthUtil]'s scope format, which is the OAuth scope behind an "oauth2:" prefix. */
    private const val TOKEN_SCOPE = "oauth2:$SCOPE"

    private val signInOptions: GoogleSignInOptions by lazy {
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            // The address is shown in Settings so the user can see *which* account their backups
            // are going to, which matters on a phone with a personal and a work account on it.
            .requestEmail()
            .requestScopes(Scope(SCOPE))
            .build()
    }

    fun client(context: Context): GoogleSignInClient = GoogleSignIn.getClient(context, signInOptions)

    /** The intent to launch for the account picker. */
    fun signInIntent(context: Context): Intent = client(context).signInIntent

    /** Reads the result of the account picker. Returns null if the user backed out. */
    fun accountFromResult(data: Intent?): GoogleSignInAccount? =
        runCatching {
            GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
        }.getOrNull()

    /**
     * The account currently authorised for backups, or null.
     *
     * Checks the granted scope, not just that *an* account is signed in: the user can revoke this
     * app's Drive access from their Google account page at any time, which leaves the signed-in
     * account in place but the permission gone. Treating that as "configured" would mean retrying
     * uploads forever against an account that will keep refusing them.
     */
    fun authorisedAccount(context: Context): GoogleSignInAccount? {
        val account = GoogleSignIn.getLastSignedInAccount(context) ?: return null
        if (!GoogleSignIn.hasPermissions(account, Scope(SCOPE))) return null
        return account
    }

    /**
     * A fresh OAuth access token. **Blocking, and must not be called on the main thread** — it
     * may go to the network. Every caller is inside a WorkManager job or an IO coroutine.
     *
     * [UserRecoverableAuthException] is deliberately not caught here. It means Google needs the
     * user to approve something interactively, which a background backup cannot do, so it has to
     * surface as a failure the caller can report rather than be swallowed into a silent retry
     * loop that can never succeed.
     */
    @Throws(UserRecoverableAuthException::class)
    fun accessToken(context: Context, accountName: String): String =
        GoogleAuthUtil.getToken(context, accountName, TOKEN_SCOPE)

    /**
     * Discards a token Drive rejected, so the next [accessToken] call fetches a new one instead
     * of being handed the same dead token from the cache. Without this, one expired token would
     * make every subsequent backup fail until the process restarted.
     */
    fun invalidate(context: Context, token: String) {
        runCatching { GoogleAuthUtil.clearToken(context, token) }
    }
}
