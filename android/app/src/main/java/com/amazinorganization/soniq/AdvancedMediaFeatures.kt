package com.amazinorganization.soniq

import android.content.Context
import android.net.Uri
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

/** Timestamped lyric line parsed from a standard LRC file. */
data class SoniqLyricLine(val timeMs: Long, val text: String)

/** Offline LRC parser. Supports [mm:ss.xx] and multiple timestamps per line. */
object SoniqLyrics {
    private val stamp = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    fun parseLrc(source: String): List<SoniqLyricLine> = source.lineSequence().flatMap { line ->
        val matches = stamp.findAll(line).toList()
        val lyric = stamp.replace(line, "").trim()
        matches.asSequence().map { m ->
            val min = m.groupValues[1].toLong()
            val sec = m.groupValues[2].toLong()
            val raw = m.groupValues[3]
            val fraction = when (raw.length) { 1 -> raw.toLong() * 100L; 2 -> raw.toLong() * 10L; 3 -> raw.toLong(); else -> 0L }
            SoniqLyricLine((min * 60L + sec) * 1000L + fraction, lyric)
        }
    }.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }.toList()
}

/** Basic SRT parser preserving multi-line subtitle text and timestamps. */
data class SoniqSubtitleCue(val startMs: Long, val endMs: Long, val text: String)
object SoniqSubtitles {
    private val timing = Regex("(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})")
    private fun time(m: MatchResult, offset: Int): Long =
        (((m.groupValues[offset].toLong() * 60 + m.groupValues[offset + 1].toLong()) * 60 + m.groupValues[offset + 2].toLong()) * 1000) + m.groupValues[offset + 3].toLong()
    fun parseSrt(source: String): List<SoniqSubtitleCue> = timing.findAll(source).map { m ->
        val bodyStart = m.range.last + 1
        val next = timing.find(source, bodyStart)?.range?.first ?: source.length
        SoniqSubtitleCue(time(m, 1), time(m, 5), source.substring(bodyStart, next).trim().lines().filter { it.isNotBlank() && !it.trim().matches(Regex("\\d+")) }.joinToString("\n"))
    }.filter { it.endMs > it.startMs && it.text.isNotBlank() }.toList()
}

/** AES-256-GCM vault. Original is deleted only after encrypted output is flushed successfully. */
class SoniqVault(private val context: Context) {
    private val alias = "soniq_media_vault_key_v1"
    private val folder get() = File(context.filesDir, "private_vault").apply { mkdirs() }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(false).build())
        return generator.generateKey()
    }
    fun encryptFile(source: File): File {
        require(source.isFile && source.canRead()) { "Source file cannot be read" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val target = File(folder, source.nameWithoutExtension + "_" + System.currentTimeMillis() + ".soniqvault")
        FileInputStream(source).use { input -> FileOutputStream(target).use { output ->
            output.write(cipher.iv.size); output.write(cipher.iv)
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; cipher.update(buffer, 0, count)?.let { output.write(it) } }
            output.write(cipher.doFinal()); output.fd.sync()
        } }
        if (!target.isFile || target.length() <= 13L) { target.delete(); error("Vault encryption did not complete") }
        if (!source.delete()) { target.delete(); error("Encrypted safely, but original could not be removed") }
        return target
    }
    fun decryptToCache(encrypted: File, outputName: String): File {
        require(encrypted.parentFile?.canonicalFile == folder.canonicalFile) { "File is not in SONIQ Vault" }
        val output = File(context.cacheDir, outputName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        FileInputStream(encrypted).use { input ->
            val ivSize = input.read()
            require(ivSize in 12..16) { "Invalid vault file" }
            val iv = ByteArray(ivSize); require(input.read(iv) == ivSize) { "Invalid vault header" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            FileOutputStream(output).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; cipher.update(buffer, 0, count)?.let { out.write(it) } }
                out.write(cipher.doFinal())
            }
        }
        return output
    }
    fun files(): List<File> = folder.listFiles()?.filter { it.isFile && it.extension == "soniqvault" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}

/** Groups common episode filename patterns without requiring network metadata. */
object SoniqEpisodeGroups {
    private val episode = Regex("(?i)(.*?)(?:s(\\d{1,2})[ ._-]*e(\\d{1,3})|season[ ._-]*(\\d+)[ ._-]*episode[ ._-]*(\\d+))")
    fun groupName(filename: String): String? = episode.find(filename.substringBeforeLast('.', filename))?.groupValues?.get(1)?.trim()?.trimEnd('-', '_', '.', ' ').takeIf { !it.isNullOrBlank() }
    fun episodeNumber(filename: String): Int? = episode.find(filename)?.let { (it.groupValues[3].ifBlank { it.groupValues[5] }).toIntOrNull() }
}
