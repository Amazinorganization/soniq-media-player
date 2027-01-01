package com.amazinorganization.soniq

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class VaultSource(val uri: Uri, val name: String, val kind: String)

class VaultActivity : FragmentActivity() {
    private val vault by lazy { SoniqVault(this) }
    private var selectedEncrypted: File? = null
    private var pendingDeleteUri: Uri? = null
    private lateinit var status: TextView
    private lateinit var sourceList: LinearLayout
    private lateinit var vaultList: LinearLayout
    private lateinit var prompt: BiometricPrompt
    private var unlocked = false

    private val deleteConsent = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = pendingDeleteUri
        pendingDeleteUri = null
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            cleanSoniqReferences(uri)
            status.text = "Moved successfully. Original removed from phone library and SONIQ."
        } else {
            status.text = "Encrypted copy is safe in Vault. Original was kept because deletion was not approved."
        }
        loadSources()
        refreshVault()
    }

    private val restorePicker = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val encrypted = selectedEncrypted
        if (uri != null && encrypted != null) {
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { vault.decryptToUri(encrypted, uri) }
                }
                status.text = if (result.isSuccess) "Restored to the location you selected."
                else "Restore failed: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
            }
        }
        selectedEncrypted = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setupBiometric()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 20)
            setBackgroundColor(0xFF0B0D14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SONIQ PRIVATE VAULT"
            textSize = 22f
            setTextColor(0xFFE9E8FF.toInt())
            gravity = Gravity.CENTER_VERTICAL
        })
        root.addView(TextView(this).apply {
            text = "Unlock with fingerprint / device screen lock. Choose media already detected by SONIQ, then Move to Vault."
            textSize = 14f
            setTextColor(0xFFB8BED0.toInt())
            setPadding(0, 10, 0, 12)
        })
        status = TextView(this).apply {
            text = "Vault is locked."
            textSize = 14f
            setTextColor(0xFFB8BED0.toInt())
            setPadding(0, 8, 0, 12)
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "SONIQ LIBRARY · AUDIO & VIDEO"
            textSize = 16f
            setTextColor(0xFFC6B8FF.toInt())
            setPadding(0, 10, 0, 8)
        })
        sourceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(sourceList)
        root.addView(TextView(this).apply {
            text = "ENCRYPTED VAULT"
            textSize = 16f
            setTextColor(0xFFC6B8FF.toInt())
            setPadding(0, 18, 0, 8)
        })
        vaultList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(vaultList)
        root.addView(Button(this).apply {
            text = "Lock & Close"
            setOnClickListener { finish() }
        })
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun setupBiometric() {
        val authenticators = if (Build.VERSION.SDK_INT >= 30)
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        else BiometricManager.Authenticators.BIOMETRIC_STRONG
        val manager = BiometricManager.from(this)
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            status.text = "Set up a fingerprint or secure screen lock on this phone to use Vault."
            sourceList.removeAllViews()
            vaultList.removeAllViews()
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                unlocked = true
                status.text = "Vault unlocked."
                loadSources()
                refreshVault()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                status.text = "Authentication cancelled or failed: $errString"
                if (!unlocked) finish()
            }
            override fun onAuthenticationFailed() {
                status.text = "Fingerprint not recognized. Try again."
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock SONIQ Vault")
            .setSubtitle("Verify your fingerprint or device screen lock")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    private fun loadSources() {
        if (!unlocked) return
        sourceList.removeAllViews()
        val sources = mutableListOf<VaultSource>()
        val collections = listOf(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "AUDIO",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "VIDEO"
        )
        collections.forEach { (collection, kind) ->
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE
            )
            contentResolver.query(collection, projection, null, null,
                MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "media_$id"
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                    if (mime.startsWith("audio/") || mime.startsWith("video/")) {
                        sources.add(VaultSource(
                            android.content.ContentUris.withAppendedId(collection, id), name, kind
                        ))
                    }
                }
            }
        }
        if (sources.isEmpty()) {
            sourceList.addView(label("No audio or video found in SONIQ library."))
            return
        }
        sources.forEach { source ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(0xFF171B2D.toInt())
            }
            row.addView(label("${source.kind} · ${source.name}", 0xFFE9E8FF.toInt()))
            row.addView(Button(this).apply {
                text = "Encrypt & Move to Vault"
                setOnClickListener { moveToVault(source) }
            })
            sourceList.addView(row)
        }
    }

    private fun moveToVault(source: VaultSource) {
        if (!unlocked) return
        status.text = "Encrypting ${source.name}…"
        lifecycleScope.launch {
            val encrypted = withContext(Dispatchers.IO) {
                runCatching { vault.encryptUri(source.uri, source.name) }
            }.getOrNull()
            if (encrypted == null) {
                status.text = "Encryption failed. Original file has not been touched."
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
                status.text = "Encrypted. Confirm Android's removal prompt to complete the move."
            } else {
                val deleted = try {
                    contentResolver.delete(uri, null, null) > 0
                } catch (security: SecurityException) {
                    if (Build.VERSION.SDK_INT == 29 && security is RecoverableSecurityException) {
                        pendingDeleteUri = uri
                        deleteConsent.launch(
                            IntentSenderRequest.Builder(security.userAction.actionIntent.intentSender).build()
                        )
                        status.text = "Approve Android's prompt to remove the original."
                        return
                    }
                    false
                }
                if (deleted) {
                    cleanSoniqReferences(uri)
                    status.text = "Moved. Original removed from the SONIQ media library."
                } else {
                    status.text = "Encrypted copy saved. Android did not allow removing the original."
                }
                loadSources()
            }
        } catch (error: Exception) {
            status.text = "Encrypted copy saved; original kept. ${error.message ?: ""}"
        }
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
        if (!unlocked || !::vaultList.isInitialized) return
        vaultList.removeAllViews()
        val files = vault.files()
        if (files.isEmpty()) {
            vaultList.addView(label("Vault is empty."))
            return
        }
        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(0xFF171B2D.toInt())
            }
            row.addView(label(file.name.removeSuffix(".soniqvault"), 0xFFE9E8FF.toInt()))
            row.addView(Button(this).apply {
                text = "Restore to phone"
                setOnClickListener {
                    selectedEncrypted = file
                    restorePicker.launch(file.name.removeSuffix(".soniqvault"))
                }
            })
            vaultList.addView(row)
        }
    }

    private fun label(value: String, color: Int = 0xFF9CA3B4.toInt()) =
        TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(color)
            setPadding(2, 7, 2, 7)
        }
}
