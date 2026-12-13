package com.pixel.intelligentsearch.core.backup

import android.app.Activity
import android.os.Build
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A passkey's PRF (the WebAuthn "prf" extension, hmac-secret underneath): a 32-byte secret the passkey gives back for
 * a given input, the same on every phone the passkey syncs to and impossible to get without the passkey and the
 * user's screen lock. Encrypted backups wrap their key with it ([BackupKeySlots.passkeyKek]).
 */
interface PasskeyPrf {
    /** Creates a passkey for [userId] and returns its id with the PRF output for [prfSalt]. */
    suspend fun create(activity: Activity, userId: ByteArray, prfSalt: ByteArray): PasskeyPrfResult
    /**
     * Asks the user for one of [credentialIds] (or any discoverable passkey for [BackupPasskey.RP_ID] when
     * [credentialIds] is empty) and returns the PRF output for [prfSalt].
     */
    suspend fun evaluate(activity: Activity, credentialIds: List<String>, prfSalt: ByteArray): PasskeyPrfResult
}

/** A passkey's id (base64url) and its PRF output for the salt asked about. */
class PasskeyPrfResult(val credentialId: String, val prfOutput: ByteArray)

/** Why a passkey couldn't be used, worded for the user. */
class PasskeyException(message: String, val cancelled: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

/** [PasskeyPrf] through Android's Credential Manager (Android 14+), with the passkey in the user's password manager. */
class CredentialManagerPasskeyPrf : PasskeyPrf {

    override suspend fun create(activity: Activity, userId: ByteArray, prfSalt: ByteArray): PasskeyPrfResult {
        val response = try {
            CredentialManager.create(activity).createCredential(activity, CreatePublicKeyCredentialRequest(PasskeyRequests.creation(userId, prfSalt)))
        } catch (e: CreateCredentialCancellationException) {
            throw PasskeyException("Passkey setup was canceled.", cancelled = true, cause = e)
        } catch (e: CreateCredentialException) {
            throw PasskeyException("Couldn't create a passkey: ${e.errorMessage ?: e.type}", cause = e)
        }
        val json = (response as? CreatePublicKeyCredentialResponse)?.registrationResponseJson
            ?: throw PasskeyException("Your password manager didn't return a passkey.")
        val created = try {
            PasskeyRequests.parseRegistration(json)
        } catch (e: JSONException) {
            throw PasskeyException("Your password manager returned an unreadable passkey response.", cause = e)
        } catch (e: IllegalArgumentException) {
            throw PasskeyException("Your password manager returned an unreadable passkey response.", cause = e)
        }
        if (!created.prfEnabled) {
            throw PasskeyException(
                "Your password manager can't encrypt with passkeys. Create it in Google Password Manager instead. You can delete the passkey it just saved."
            )
        }
        // Some password managers give the PRF output only when the passkey is used, not when it's made.
        return created.prfOutput?.let { PasskeyPrfResult(created.credentialId, it) }
            ?: evaluate(activity, listOf(created.credentialId), prfSalt)
    }

    override suspend fun evaluate(activity: Activity, credentialIds: List<String>, prfSalt: ByteArray): PasskeyPrfResult {
        val request = GetCredentialRequest(listOf(GetPublicKeyCredentialOption(PasskeyRequests.assertion(credentialIds, prfSalt))))
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (e: GetCredentialCancellationException) {
            throw PasskeyException("Passkey check was canceled.", cancelled = true, cause = e)
        } catch (e: NoCredentialException) {
            val message = if (credentialIds.isEmpty()) {
                "No existing backup passkey was found on this phone. Sign in to the password manager that holds it, or create a new passkey."
            } else {
                "This backup's passkey isn't on this phone. Sign in to the password manager that holds it, or use the passphrase."
            }
            throw PasskeyException(message, cause = e)
        } catch (e: GetCredentialException) {
            throw PasskeyException("Couldn't use the passkey: ${e.errorMessage ?: e.type}", cause = e)
        }
        val json = (credential as? PublicKeyCredential)?.authenticationResponseJson
            ?: throw PasskeyException("Your password manager didn't return a passkey.")
        return try {
            PasskeyRequests.parseAssertion(json)
        } catch (e: JSONException) {
            throw PasskeyException("Your password manager returned an unreadable passkey response.", cause = e)
        } catch (e: IllegalArgumentException) {
            throw PasskeyException("Your password manager returned an unreadable passkey response.", cause = e)
        } ?: throw PasskeyException("Your password manager can't encrypt with passkeys. Use Google Password Manager.")
    }

    companion object {
        /** Credential Manager's passkeys need Android 14 here: older versions would need the Play services library. */
        val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    }
}

/** The WebAuthn JSON sent to and read back from Credential Manager. Pure, so it is unit tested. */
internal object PasskeyRequests {

    private val random = SecureRandom()

    /** Account name kept stable for password manager compatibility. */
    const val USER_NAME = "Intelligent Search Encrypted Backup"

    private const val DISPLAY_NAME_PREFIX = "Intelligent Search Backup"
    private const val MAX_DISPLAY_NAME_BYTES = 64
    private val MONTH_YEAR_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

    class Registration(val credentialId: String, val prfEnabled: Boolean, val prfOutput: ByteArray?)

    /**
     * Builds a readable, device- and month-tagged WebAuthn `user.displayName` capped to CTAP2's 64-byte limit so
     * users can tell passkeys apart in Google Password Manager instead of seeing identical entries.
     */
    fun buildDisplayName(
        nowMs: Long = System.currentTimeMillis(),
        deviceModel: String? = Build.MODEL,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val monthYear = MONTH_YEAR_FORMAT.format(Instant.ofEpochMilli(nowMs).atZone(zoneId))
        val dateSuffix = " ($monthYear)"
        val cleanModel = deviceModel
            ?.trim()
            ?.filter { !it.isISOControl() }
            ?.replace(Regex("\\s+"), " ")
            ?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        val base = "$DISPLAY_NAME_PREFIX$dateSuffix"
        if (cleanModel == null) return truncateUtf8(base, MAX_DISPLAY_NAME_BYTES)
        val separator = " · "
        val fixedBytes = (DISPLAY_NAME_PREFIX + separator + dateSuffix).toByteArray(Charsets.UTF_8).size
        val modelBudget = MAX_DISPLAY_NAME_BYTES - fixedBytes
        if (modelBudget < 4) return truncateUtf8(base, MAX_DISPLAY_NAME_BYTES)
        val fittedModel = truncateUtf8(cleanModel, modelBudget).trimEnd()
        if (fittedModel.isEmpty()) return truncateUtf8(base, MAX_DISPLAY_NAME_BYTES)
        return "$DISPLAY_NAME_PREFIX$separator$fittedModel$dateSuffix"
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        val sb = StringBuilder(text.length)
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val piece = text.substring(i, i + charCount)
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            if (used + pieceBytes > maxBytes) break
            sb.append(piece)
            used += pieceBytes
            i += charCount
        }
        return sb.toString()
    }

    fun creation(
        userId: ByteArray,
        prfSalt: ByteArray,
        displayName: String = buildDisplayName()
    ): String = JSONObject().apply {
        put("challenge", b64url(challenge()))
        put("rp", JSONObject().put("id", BackupPasskey.RP_ID).put("name", "Intelligent Search"))
        put("user", JSONObject().put("id", b64url(userId)).put("name", USER_NAME).put("displayName", displayName))
        put("pubKeyCredParams", JSONArray().put(JSONObject().put("type", "public-key").put("alg", -7))
            .put(JSONObject().put("type", "public-key").put("alg", -257)))
        put("timeout", 180_000)
        put("attestation", "none")
        // A discoverable passkey that needs the screen lock each time, synced by the password manager.
        put("authenticatorSelection", JSONObject().put("residentKey", "required").put("requireResidentKey", true)
            .put("userVerification", "required"))
        put("extensions", prfExtension(prfSalt))
    }.toString()

    fun assertion(credentialIds: List<String>, prfSalt: ByteArray): String = JSONObject().apply {
        put("challenge", b64url(challenge()))
        put("rpId", BackupPasskey.RP_ID)
        put("timeout", 180_000)
        put("userVerification", "required")
        // Empty credentialIds requests a discoverable passkey chooser for rpId (used to link an existing passkey).
        if (credentialIds.isNotEmpty()) {
            put("allowCredentials", JSONArray().apply {
                credentialIds.forEach { put(JSONObject().put("type", "public-key").put("id", it)) }
            })
        }
        put("extensions", prfExtension(prfSalt))
    }.toString()

    fun parseRegistration(json: String): Registration {
        val root = JSONObject(json)
        val prf = root.optJSONObject("clientExtensionResults")?.optJSONObject("prf")
        val output = prf?.optJSONObject("results")?.takeIf { !it.isNull("first") }?.optString("first")
            ?.takeIf { it.isNotBlank() }?.let(::fromB64url)
        return Registration(
            credentialId = root.getString("id"),
            // A password manager that returned an output plainly supports PRF, even if it left "enabled" out.
            prfEnabled = prf?.optBoolean("enabled", false) == true || output != null,
            prfOutput = output
        )
    }

    /** The passkey used and its PRF output, or null when the password manager gave no PRF output. */
    fun parseAssertion(json: String): PasskeyPrfResult? {
        val root = JSONObject(json)
        val first = root.optJSONObject("clientExtensionResults")?.optJSONObject("prf")?.optJSONObject("results")
            ?.takeIf { !it.isNull("first") }?.optString("first")?.takeIf { it.isNotBlank() } ?: return null
        return PasskeyPrfResult(root.getString("id"), fromB64url(first))
    }

    private fun prfExtension(prfSalt: ByteArray) =
        JSONObject().put("prf", JSONObject().put("eval", JSONObject().put("first", b64url(prfSalt))))

    // Nothing checks the signature (there is no server); the PRF output is what matters, and only the passkey can make it.
    private fun challenge(): ByteArray = ByteArray(32).also(random::nextBytes)

    fun b64url(bytes: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun fromB64url(text: String): ByteArray = java.util.Base64.getUrlDecoder().decode(text.trim().trimEnd('='))
}
