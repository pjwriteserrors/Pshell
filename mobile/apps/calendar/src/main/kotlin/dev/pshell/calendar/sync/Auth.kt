package dev.pshell.calendar.sync

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder

/** The account of [PhoneCalendar.TYPE] has no password: the calls go out with the base app's device token. */
class Authenticator(context: Context) : AbstractAccountAuthenticator(context) {
	override fun editProperties(response: AccountAuthenticatorResponse?, accountType: String?): Bundle? = null

	override fun addAccount(response: AccountAuthenticatorResponse?, accountType: String?, authTokenType: String?, requiredFeatures: Array<out String>?, options: Bundle?): Bundle? = null

	override fun confirmCredentials(response: AccountAuthenticatorResponse?, account: Account?, options: Bundle?): Bundle? = null

	override fun getAuthToken(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle? = null

	override fun getAuthTokenLabel(authTokenType: String?): String? = null

	override fun updateCredentials(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle? = null

	override fun hasFeatures(response: AccountAuthenticatorResponse?, account: Account?, features: Array<out String>?): Bundle =
		Bundle().apply { putBoolean(android.accounts.AccountManager.KEY_BOOLEAN_RESULT, false) }
}

class AuthService : Service() {
	private lateinit var authenticator: Authenticator

	override fun onCreate() {
		authenticator = Authenticator(this)
	}

	override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder
}
