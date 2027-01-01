package com.amazinorganization.soniq

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SoniqLyricLine(val timeMs: Long, val text: String)

object SoniqLyrics {
    private val stamp = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    fun parseLrc(source: String): List<SoniqLyricLine> =
        source.lineSequence().flatMap { line ->
            val matches = stamp.findAll(line).toList()
            val lyric = stamp.replace(line, "").trim()
            matches.asSequence().map { m ->
                val raw = m.groupValues[3]
                val fraction = when (raw.length) {
                    1 -> raw.toLong() * 100L
                    2 -> raw.toLong() * 10L
                    3 -> raw.toLong()
                    else -> 0L
                }
                SoniqLyricLine(
                    (m.groupValues[1].toLong() * 60L + m.groupValues[2].toLong()) * 1000L + fraction,
                    lyric
                )
            }
        }.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }.toList()
}

data class SoniqSubtitleCue(val startMs: Long, val endMs: Long, val text: String)

object SoniqSubtitles {
    private val timing = Regex(
        "(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*" +
        "(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})"
    )
    private fun time(m: MatchResult, o: Int): Long =
        (((m.groupValues[o].toLong() * 60 + m.groupValues[o + 1].toLong()) * 60 +
        m.groupValues[o + 2].toLong()) * 1000) + m.groupValues[o + 3].toLong()

    fun parseSrt(source: String): List<SoniqSubtitleCue> =
        timing.findAll(source).map { m ->
            val bodyStart = m.range.last + 1
            val next = timing.find(source, bodyStart)?.range?.first ?: source.length
            val body = source.substring(bodyStart, next).trim().lines()
                .filter { it.isNotBlank() && !it.trim().matches(Regex("\\d+")) }
                .joinToString("\n")
            SoniqSubtitleCue(time(m, 1), time(m, 5), body)
        }.filter { it.endMs > it.startMs && it.text.isNotBlank() }.toList()
}

/** Streaming AES-GCM vault. Original URI is never deleted by this class. */
class SoniqVault(private val context: Context) {
    private val alias = "soniq_media_vault_key_v2"
    private val folder: File
        get() = File(context.filesDir, "private_vault").apply { mkdirs() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) it.getString(index)?.let { name -> return name }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "media_file"
    }

    fun encryptUri(uri: Uri, originalName: String = displayName(uri)): File {
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "media_file" }
        val target = File(folder, "$safeName.soniqvault")
        val temp = File(folder, "$safeName.soniqvault.tmp")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Cannot read selected media")
            input.use { source ->
                FileOutputStream(temp).use { output ->
                    output.write(cipher.iv.size)
                    output.write(cipher.iv)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        cipher.update(buffer, 0, count)?.let { output.write(it) }
                    }
                    output.write(cipher.doFinal())
                    output.fd.sync()
                }
            }
            require(temp.length() > 13L) { "Encrypted file is empty or incomplete" }
            if (target.exists()) {
                val unique = File(folder, "\${System.currentTimeMillis()}_$safeName.soniqvault")
                check(temp.renameTo(unique)) { "Could not finalize vault file" }
                return unique
            }
            check(temp.renameTo(target)) { "Could not finalize vault file" }
            return target
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    fun decryptToUri(encrypted: File, outputUri: Uri) {
        require(encrypted.canonicalFile.parentFile == folder.canonicalFile) { "Not a SONIQ Vault file" }
        FileInputStream(encrypted).use { input ->
            val ivSize = input.read()
            require(ivSize in 12..16) { "Invalid vault header" }
            val iv = ByteArray(ivSize)
            require(input.read(iv) == ivSize) { "Invalid vault header" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val output = context.contentResolver.openOutputStream(outputUri, "w")
                ?: error("Could not create destination")
            output.use { destination ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    cipher.update(buffer, 0, count)?.let { destination.write(it) }
                }
                destination.write(cipher.doFinal())
                destination.flush()
            }
        }
    }

    fun decryptToFile(encrypted: File, cacheDir: File): File {
        require(encrypted.canonicalFile.parentFile == folder.canonicalFile) { "Not a SONIQ Vault file" }
        val safeName = encrypted.name.removeSuffix(".soniqvault").replace(Regex("[^A-Za-z0-9._-]"), "_")
        val output = File(cacheDir, "soniq_vault_play_" + System.currentTimeMillis() + "_" + safeName)
        try {
            FileInputStream(encrypted).use { input ->
                val ivSize = input.read()
                require(ivSize in 12..16) { "Invalid vault header" }
                val iv = ByteArray(ivSize)
                require(input.read(iv) == ivSize) { "Invalid vault header" }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                FileOutputStream(output).use { destination ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        cipher.update(buffer, 0, count)?.let { destination.write(it) }
                    }
                    destination.write(cipher.doFinal())
                    destination.fd.sync()
                }
            }
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    fun files(): List<File> =
        folder.listFiles()?.filter { it.isFile && it.extension == "soniqvault" }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
}

object SoniqEpisodeGroups {
    private val episode = Regex(
        "(?i)(.*?)(?:s(\\d{1,2})[ ._-]*e(\\d{1,3})|season[ ._-]*(\\d+)[ ._-]*episode[ ._-]*(\\d+))"
    )
    fun groupName(filename: String): String? =
        episode.find(filename.substringBeforeLast('.', filename))?.groupValues?.get(1)
            ?.trim()?.trimEnd('-', '_', '.', ' ')?.takeIf { it.isNotBlank() }
    fun episodeNumber(filename: String): Int? =
        episode.find(filename)?.let { (it.groupValues[3].ifBlank { it.groupValues[5] }).toIntOrNull() }
}
