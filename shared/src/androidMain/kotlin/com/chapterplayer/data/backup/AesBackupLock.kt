package com.chapterplayer.data.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** PBKDF2-HMAC-SHA256 then AES-256-GCM; the salt, nonce and round count travel in the file's plain header. */
class AesBackupLock(private val rounds: Int = 600_000) : BackupLock {
    @Serializable
    private data class Sealed(val format: String, val version: Int, val rounds: Int, val salt: String, val nonce: String, val data: String)

    override fun lock(text: String, password: String): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val sealed = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce, rounds).doFinal(text.encodeToByteArray())
        return Json.encodeToString(
            Sealed.serializer(),
            Sealed(FORMAT, 2, rounds, Base64.encode(salt), Base64.encode(nonce), Base64.encode(sealed))
        )
    }

    override fun unlock(file: String, password: String): String? = try {
        val s = Json.decodeFromString(Sealed.serializer(), file)
        // The round count comes from the file: a huge one would hang the phone.
        if (s.format != FORMAT || s.rounds !in MIN_ROUNDS..MAX_ROUNDS) {
            null
        } else {
            cipher(Cipher.DECRYPT_MODE, password, Base64.decode(s.salt), Base64.decode(s.nonce), s.rounds)
                .doFinal(Base64.decode(s.data))
                .decodeToString()
        }
    } catch (_: Exception) {
        null
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, nonce: ByteArray, rounds: Int): Cipher {
        val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)) }
    }

    private companion object {
        const val FORMAT = "chapterplayer-backup-locked"
        const val MIN_ROUNDS = 100_000
        const val MAX_ROUNDS = 5_000_000
    }
}
