package com.amazinorganization.soniq

import android.app.Activity
import android.app.AlertDialog
import android.app.RecoverableSecurityException
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private data class VaultSource(val uri: Uri, val name: String)

class VaultActivity : FragmentActivity() {
    private val vault by lazy { SoniqVault(this) }
    private val prefs by lazy { getSharedPreferences("soniq_vault_security", MODE_PRIVATE) }
    private lateinit var status: TextView
    private lateinit var vaultList: LinearLayout
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private var unlocked = false
    private var pendingDeleteUri: Uri? = null

    private val deleteConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val uri = pendingDeleteUri
        pendingDeleteUri = null
        if (result.resultCode == Activity.RESULT_OK && uri != null) cleanSoniqReferences(uri)
        status.text = if (result.resultCode == Activity.RESULT_OK) "Added to Vault; original removed." else "Encrypted in Vault; original remains."
        refreshVault()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 22, 18, 18)
            setBackgroundColor(0xFF0B0D14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SONIQ PRIVATE VAULT"; textSize = 22f
            setTextColor(0xFFE9E8FF.toInt()); gravity = Gravity.CENTER_VERTICAL
        })
        status = TextView(this).apply {
            text = "Locked"; textSize = 14f; setTextColor(0xFFB8BED0.toInt())
            setPadding(0, 10, 0, 12)
        }
        root.addView(status)
        playerView = PlayerView(this).apply {
            useController = true
            visibility = android.view.View.GONE
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, 230))
        root.addView(TextView(this).apply {
            text = "PRIVATE MEDIA"; textSize = 16f
            setTextColor(0xFFC6B8FF.toInt()); setPadding(0, 16, 0, 8)
        })
        vaultList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(vaultList)
        root.addView(Button(this).apply { text = "Lock & Close"; setOnClickListener { lockAndClose() } })
        setContentView(ScrollView(this).apply { addView(root) })
        beginSecurityFlow()
    }

    private fun beginSecurityFlow() {
        if (!prefs.getBoolean("privacy_accepted", false)) {
            AlertDialog.Builder(this).setTitle("SONIQ Vault · Privacy")
                .setMessage("Vault encrypts selected SONIQ media on this phone and hides it from the SONIQ library. Keep your password safe: forgotten passwords may make encrypted media unrecoverable. Android may ask permission to remove the original.")
                .setCancelable(false)
                .setPositiveButton("Continue") { _, _ -> showPasswordDialog(true) }
                .setNegativeButton("Exit") { _, _ -> finish() }.show()
        } else showPasswordDialog(false)
    }

    private fun showPasswordDialog(create: Boolean) {
        val field = EditText(this).apply {
            hint = if (create) "Create password (8+ characters)" else "Enter Vault password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle(if (create) "Create Vault password" else "Verify Vault password")
            .setView(field).setCancelable(false)
            .setPositiveButton(if (create) "Save password" else "Unlock") { _, _ ->
                val password = field.text.toString()
                if (create && password.length >= 8) {
                    savePassword(password)
                    prefs.edit().putBoolean("privacy_accepted", true).apply()
                    authenticateFingerprint()
                } else if (!create && verifyPassword(password)) authenticateFingerprint()
                else {
                    status.text = if (create) "Use at least 8 characters." else "Wrong password."
                    showPasswordDialog(create)
                }
            }.setNegativeButton("Cancel") { _, _ -> finish() }.show()
    }

    private fun savePassword(password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("hash", Base64.encodeToString(passwordHash(password, salt), Base64.NO_WRAP)).apply()
    }

    private fun verifyPassword(password: String): Boolean = try {
        val salt = Base64.decode(prefs.getString("salt", "") ?: "", Base64.NO_WRAP)
        val expected = Base64.decode(prefs.getString("hash", "") ?: "", Base64.NO_WRAP)
        MessageDigest.isEqual(expected, passwordHash(password, salt))
    } catch (_: Exception) { false }

    private fun passwordHash(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun authenticateFingerprint() {
        val auth = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            status.text = "Set up fingerprint in Android Settings to use Vault."
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                    status.text = "Vault unlocked."
                    refreshVault()
                    val raw = intent.getStringExtra("vault_add_uri")
                    if (raw != null) {
                        val name = intent.getStringExtra("vault_add_name") ?: "media_file"
                        intent.removeExtra("vault_add_uri")
                        addToVault(VaultSource(Uri.parse(raw), name))
                    }
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    status.text = "Fingerprint verification cancelled or failed."
                    finish()
                }
                override fun onAuthenticationFailed() { status.text = "Fingerprint not recognized." }
            })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock SONIQ Vault")
            .setSubtitle("Password verified · Confirm fingerprint")
            .setAllowedAuthenticators(auth).build())
    }

    private fun addToVault(source: VaultSource) {
        status.text = "Encrypting " + source.name + "…"
        lifecycleScope.launch {
            val encrypted = withContext(Dispatchers.IO) { runCatching { vault.encryptUri(source.uri, source.name) }.getOrNull() }
            if (encrypted == null) {
                status.text = "Encryption failed. Original was not touched."
                return@launch
            }
            refreshVault()
            requestOriginalDeletion(source.uri)
        }
    }

    private fun requestOriginalDeletion(uri: Uri) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && uri.authority == MediaStore.AUTHORITY) {
                pendingDeleteUri = uri
                val request = MediaStore.createDeleteRequest(contentResolver, listOf(uri))
                deleteConsent.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                val deleted = try { contentResolver.delete(uri, null, null) > 0 }
                catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                        pendingDeleteUri = uri
                        deleteConsent.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
                        return
                    }
                    false
                }
                if (deleted) cleanSoniqReferences(uri)
                status.text = if (deleted) "Added to Vault; original removed." else "Encrypted in Vault; original remains."
            }
        } catch (_: Exception) { status.text = "Encrypted in Vault; Android kept the original." }
        refreshVault()
    }

    private fun cleanSoniqReferences(uri: Uri) {
        val key = uri.toString()
        val library = getSharedPreferences("soniq_library", MODE_PRIVATE)
        val favorites = library.getStringSet("favorites", emptySet()) ?: emptySet()
        library.edit().putStringSet("favorites", favorites - key).apply()
        getSharedPreferences("soniq_playback", MODE_PRIVATE).edit().remove(key).apply()
        val playlists = getSharedPreferences("soniq_playlists", MODE_PRIVATE)
        playlists.all.forEach { (name, value) ->
            val updated = (value as? Set<*>)?.filterIsInstance<String>()?.filterNot { it == key }?.toSet()
            if (updated != null) playlists.edit().putStringSet(name, updated).apply()
        }
    }

    private fun refreshVault() {
        if (!unlocked) return
        vaultList.removeAllViews()
        val files = vault.files()
        if (files.isEmpty()) vaultList.addView(label("Vault is empty. Use ⋮ on a song or video and choose Add to Vault."))
        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(12, 10, 12, 10)
                setBackgroundColor(0xFF171B2D.toInt())
            }
            row.addView(label(file.name.removeSuffix(".soniqvault"), 0xFFE9E8FF.toInt()))
            row.addView(Button(this).apply { text = "▶ Play inside Vault"; setOnClickListener { playEncrypted(file) } })
            vaultList.addView(row)
        }
    }

    private fun playEncrypted(file: File) {
        lifecycleScope.launch {
            status.text = "Preparing secure playback…"
            val clear = withContext(Dispatchers.IO) { runCatching { vault.decryptToFile(file, cacheDir) }.getOrNull() }
            if (clear == null) { status.text = "Could not decrypt this Vault item."; return@launch }
            player?.release()
            player = ExoPlayer.Builder(this@VaultActivity).build().also {
                playerView.player = it
                playerView.visibility = android.view.View.VISIBLE
                it.setMediaItem(MediaItem.fromUri(Uri.fromFile(clear)))
                it.prepare(); it.playWhenReady = true
            }
            status.text = "Playing privately. Temporary playback file is deleted when Vault closes."
        }
    }

    private fun label(value: String, color: Int = 0xFF9CA3B4.toInt()) =
        TextView(this).apply { text = value; textSize = 14f; setTextColor(color); setPadding(2, 7, 2, 7) }

    private fun lockAndClose() {
        player?.release(); player = null
        cacheDir.listFiles()?.filter { it.name.startsWith("soniq_vault_play_") }?.forEach { it.delete() }
        finish()
    }

    override fun onDestroy() {
        player?.release(); player = null
        cacheDir.listFiles()?.filter { it.name.startsWith("soniq_vault_play_") }?.forEach { it.delete() }
        super.onDestroy()
    }
}
