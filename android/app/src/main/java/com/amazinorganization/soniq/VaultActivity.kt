package com.amazinorganization.soniq

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class VaultActivity : ComponentActivity() {
    private val vault by lazy { SoniqVault(this) }
    private var selectedEncrypted: File? = null
    private lateinit var status: TextView
    private lateinit var list: LinearLayout

    private val openMedia = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importToVault(uri)
    }

    private val deleteConsent = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        status.text = if (result.resultCode == Activity.RESULT_OK) {
            "Original removed after Android approval. Encrypted copy is in Vault."
        } else {
            "Encrypted copy saved. Original kept because deletion was not approved."
        }
        refreshVault()
    }

    private val createRestoreFile = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val encrypted = selectedEncrypted
        if (uri != null && encrypted != null) {
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { vault.decryptToUri(encrypted, uri) }
                }
                status.text = if (result.isSuccess) {
                    "File restored to selected location."
                } else {
                    "Restore failed: " + (result.exceptionOrNull()?.message ?: "Unknown error")
                }
            }
        }
        selectedEncrypted = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFF0B0D14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SONIQ PRIVATE VAULT"
            textSize = 22f
            setTextColor(0xFFE9E8FF.toInt())
            gravity = Gravity.CENTER_VERTICAL
        })
        root.addView(TextView(this).apply {
            text = "Files are encrypted inside app storage. Original deletion always depends on Android permission."
            textSize = 14f
            setTextColor(0xFFB8BED0.toInt())
            setPadding(0, 12, 0, 16)
        })
        root.addView(Button(this).apply {
            text = "Add audio / video to Vault"
            setOnClickListener { openMedia.launch(arrayOf("audio/*", "video/*")) }
        })
        status = TextView(this).apply {
            text = "Choose a media file to encrypt."
            textSize = 14f
            setTextColor(0xFFB8BED0.toInt())
            setPadding(0, 12, 0, 12)
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "Encrypted files"
            textSize = 18f
            setTextColor(0xFFE9E8FF.toInt())
            setPadding(0, 12, 0, 8)
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        root.addView(Button(this).apply {
            text = "Back"
            setOnClickListener { finish() }
        })
        setContentView(root)
        refreshVault()
    }

    private fun importToVault(uri: Uri) {
        val mime = contentResolver.getType(uri).orEmpty()
        if (!mime.startsWith("audio/") && !mime.startsWith("video/")) {
            status.text = "Please select an audio or video file."
            return
        }
        status.text = "Encrypting selected file…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = vault.displayName(uri)
                    vault.encryptUri(uri, name)
                }
            }
            val encrypted = result.getOrNull()
            if (encrypted == null) {
                status.text = "Vault import failed: " +
                    (result.exceptionOrNull()?.message ?: "Unknown error")
                return@launch
            }
            refreshVault()
            requestOriginalDeletion(uri)
        }
    }

    private fun requestOriginalDeletion(uri: Uri) {
        try {
            if (Build.VERSION.SDK_INT >= 30 && uri.authority == MediaStore.AUTHORITY) {
                val request = MediaStore.createDeleteRequest(contentResolver, listOf(uri))
                deleteConsent.launch(IntentSenderRequest.Builder(request.intentSender).build())
                status.text = "Encrypted. Approve Android's delete prompt to move the original."
            } else if (Build.VERSION.SDK_INT >= 29) {
                val deleted = runCatching {
                    DocumentsContract.deleteDocument(contentResolver, uri)
                }.getOrDefault(false)
                status.text = if (deleted) {
                    "Encrypted and original removed."
                } else {
                    "Encrypted copy saved. Original kept because Android did not grant delete access."
                }
            } else {
                val deleted = runCatching {
                    contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false)
                status.text = if (deleted) {
                    "Encrypted and original removed."
                } else {
                    "Encrypted copy saved. Original could not be removed."
                }
            }
        } catch (error: Exception) {
            status.text = "Encrypted copy saved; original kept. " +
                (error.message ?: "")
        }
        refreshVault()
    }

    private fun refreshVault() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val files = vault.files()
        if (files.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Vault is empty"
                setTextColor(0xFF9CA3B4.toInt())
            })
            return
        }
        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(0xFF171B2D.toInt())
            }
            row.addView(TextView(this).apply {
                text = file.name.removeSuffix(".soniqvault")
                textSize = 15f
                setTextColor(0xFFE9E8FF.toInt())
            })
            row.addView(Button(this).apply {
                text = "Restore to phone"
                setOnClickListener {
                    selectedEncrypted = file
                    createRestoreFile.launch(file.name.removeSuffix(".soniqvault"))
                }
            })
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
            list.addView(row, params)
        }
    }
}
