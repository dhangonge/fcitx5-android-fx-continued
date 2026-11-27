/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Called off the UI thread. Each endpoint, its consent and its key are a single sealed record. */
object VoiceCloudStore {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private fun alias(s: CloudService) = "fcitx.voice.v1." + s.name
    private fun file(c: Context, s: CloudService) = AtomicFile(File(c.noBackupFilesDir, alias(s)))
    private fun keys() = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    private fun key(s: CloudService, create: Boolean): SecretKey {
        (keys().getKey(alias(s), null) as? SecretKey)?.let { return it }
        if (!create) throw IOException("Voice configuration key unavailable")
        val spec = KeyGenParameterSpec.Builder(alias(s), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    @Synchronized fun read(context: Context, service: CloudService): CloudEndpoint? {
        val input = try { file(context, service).openRead() } catch (_: FileNotFoundException) { return null }
        val sealed = input.use {
            val length = it.channel.size()
            if (length !in 30L..32768L) throw IOException("Invalid voice configuration")
            ByteArray(length.toInt()).also { data -> DataInputStream(it).readFully(data) }
        }
        if (sealed[0] != 1.toByte()) throw IOException("Unsupported voice configuration")
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key(service, false), GCMParameterSpec(128, sealed, 1, 12))
            updateAAD(alias(service).toByteArray(Charsets.UTF_8))
        }
        val plain = cipher.doFinal(sealed, 13, sealed.size - 13)
        return try {
            DataInputStream(ByteArrayInputStream(plain)).use {
                CloudEndpoint(it.readUTF(), it.readUTF(), it.readUTF(), it.readBoolean()).also { e -> e.checkedBase() }
            }
        } finally { plain.fill(0) }
    }

    @Synchronized fun save(context: Context, service: CloudService, endpoint: CloudEndpoint) {
        endpoint.checkedBase()
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.ENCRYPT_MODE, key(service, true))
            updateAAD(alias(service).toByteArray(Charsets.UTF_8))
        }
        val iv = cipher.iv
        check(iv.size == 12)
        val plain = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { out ->
                out.writeUTF(endpoint.baseUrl); out.writeUTF(endpoint.model); out.writeUTF(endpoint.apiKey); out.writeBoolean(endpoint.enabled)
            }
        }.toByteArray()
        val payload = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val target = file(context, service)
        val out = target.startWrite()
        try {
            out.write(1); out.write(iv); out.write(payload); target.finishWrite(out)
        } catch (e: Exception) { target.failWrite(out); throw e }
    }

    @Synchronized fun clear(context: Context, service: CloudService) {
        file(context, service).delete()
        keys().apply { if (containsAlias(alias(service))) deleteEntry(alias(service)) }
    }
}
