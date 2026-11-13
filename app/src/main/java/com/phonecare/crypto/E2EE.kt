package com.phonecare.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** minSdk 31 (Keystore PURPOSE_AGREE_KEY). */
object E2EE {
    private const val ALIAS = "phonecare_identity"
    private const val KS = "AndroidKeyStore"

    fun identityPublicKey(): PublicKey {
        val ks = KeyStore.getInstance(KS).apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KS).apply {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .build()
                )
            }.generateKeyPair()
        }
        return ks.getCertificate(ALIAS).publicKey
    }

    private fun identityPrivateKey(): PrivateKey {
        val ks = KeyStore.getInstance(KS).apply { load(null) }
        return ks.getKey(ALIAS, null) as PrivateKey
    }

    fun decodePublicKey(bytes: ByteArray): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))

    /** Derive a 256-bit session key for one pairing. */
    fun deriveSessionKey(peer: PublicKey, pairingId: ByteArray): SecretKeySpec {
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(identityPrivateKey()); doPhase(peer, true); generateSecret()
        }
        return SecretKeySpec(hkdf(shared, pairingId, "phonecare-v1".toByteArray(), 32), "AES")
    }

    fun encrypt(key: SecretKeySpec, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        c.updateAAD(aad)
        return iv + c.doFinal(plaintext)
    }

    fun decrypt(key: SecretKeySpec, blob: ByteArray, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        c.updateAAD(aad)
        return c.doFinal(blob, 12, blob.size - 12)
    }

    /** AAD binds ciphertext to pairing, scope and a monotonically increasing counter (replay defense). */
    fun aad(pairingId: ByteArray, scope: String, counter: Long): ByteArray =
        pairingId + scope.toByteArray() + ByteBuffer.allocate(8).putLong(counter).array()

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        var t = ByteArray(0); val out = ArrayList<Byte>(); var i: Byte = 1
        while (out.size < len) {
            mac.update(t); mac.update(info); mac.update(i)
            t = mac.doFinal(); out.addAll(t.toList()); i++
        }
        return out.take(len).toByteArray()
    }
}
