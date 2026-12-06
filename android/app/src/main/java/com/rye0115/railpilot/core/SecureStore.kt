package com.rye0115.railpilot.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject
import java.io.File

/**
 * Encrypted local state: Android Keystore + EncryptedSharedPreferences.
 * Stores the journey, the waitlist plan and one-shot submit claims
 * (anti-double-booking fingerprints). No password/ID/phone fields exist anywhere.
 */
class SecureStore(private val context: Context) {

    val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        @Suppress("DEPRECATION")
        EncryptedSharedPreferences.create(
            context,
            "railpilot_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun saveJourney(journey: Journey?) {
        prefs.edit().putString("journey", journey?.toJson()?.toString() ?: "").apply()
    }

    fun loadJourney(): Journey? {
        val raw = prefs.getString("journey", null) ?: return null
        if (raw.isBlank()) return null
        return try { Journey.fromJson(JSONObject(raw)) } catch (_: Exception) { null }
    }

    fun savePlan(plan: WaitlistPlan?) {
        prefs.edit().putString("plan", plan?.toJson()?.toString() ?: "").apply()
    }

    fun loadPlan(): WaitlistPlan? {
        val raw = prefs.getString("plan", null) ?: return null
        if (raw.isBlank()) return null
        return try { WaitlistPlan.fromJson(JSONObject(raw)) } catch (_: Exception) { null }
    }

    /** Records that one confirmed submission has been issued; prevents re-submission. */
    fun addSubmitClaim(fingerprint: String) {
        prefs.edit().putBoolean("claim:$fingerprint", true).commit()
    }

    fun hasSubmitClaim(fingerprint: String): Boolean = prefs.getBoolean("claim:$fingerprint", false)

    fun submitClaimCount(): Int = prefs.all.keys.count { it.startsWith("claim:") }

    fun clearSubmitClaims() {
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith("claim:") }.forEach { ed.remove(it) }
        ed.commit()
    }

    /** Round-trip + no-plaintext probe used by the self-check page. */
    fun probeEncryptedStore(): Triple<Boolean, Boolean, String> {
        val probe = "railpilot-doctor-${System.currentTimeMillis()}"
        prefs.edit().putString("doctor_probe", probe).commit()
        val roundtrip = prefs.getString("doctor_probe", null) == probe
        val file = File(context.getDataDir(), "shared_prefs/railpilot_secure.xml")
        val raw = if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
        val noPlaintext = !raw.contains(probe)
        prefs.edit().remove("doctor_probe").commit()
        return Triple(roundtrip, noPlaintext, if (file.exists()) "密文文件已生成" else "密文文件尚未生成")
    }
}
