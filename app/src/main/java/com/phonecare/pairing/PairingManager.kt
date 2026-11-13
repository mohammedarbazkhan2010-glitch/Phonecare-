package com.phonecare.pairing

import android.util.Base64
import com.phonecare.crypto.E2EE
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.PublicKey
import org.json.JSONObject

/**
 * Pairing flow (owner device shows QR, controller scans):
 *  1. Owner: createOffer() -> QR with owner pubkey + one-time token (expires in 5 min).
 *  2. Controller: replies with its own pubkey + token.
 *  3. BOTH screens show safetyCode(); owner confirms they match (blocks MITM), then picks scopes.
 */
class PairingManager {
    data class Offer(val pairingId: ByteArray, val token: String, val expiresAt: Long, val qrPayload: String)

    private var openOffer: Offer? = null

    fun createOffer(): Offer {
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val token = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP)
        val exp = System.currentTimeMillis() + 5 * 60_000
        val pub = Base64.encodeToString(E2EE.identityPublicKey().encoded, Base64.NO_WRAP)
        val qr = JSONObject().put("v", 1).put("id", Base64.encodeToString(id, Base64.NO_WRAP))
            .put("tok", token).put("pub", pub).put("exp", exp).toString()
        return Offer(id, token, exp, qr).also { openOffer = it }
    }

    /** Single use: token is burned on first valid use. */
    fun acceptReply(token: String): Offer? {
        val o = openOffer ?: return null
        openOffer = null
        return if (o.token == token && System.currentTimeMillis() < o.expiresAt) o else null
    }

    /** 6-digit code derived from both public keys; compare visually on both devices. */
    fun safetyCode(a: PublicKey, b: PublicKey): String {
        val (x, y) = listOf(a.encoded, b.encoded).sortedWith { p, q -> Base64.encodeToString(p, 0).compareTo(Base64.encodeToString(q, 0)) }
        val h = MessageDigest.getInstance("SHA-256").digest(x + y)
        val n = ((h[0].toInt() and 0xff) shl 16 or (h[1].toInt() and 0xff shl 8) or (h[2].toInt() and 0xff)) % 1_000_000
        return "%06d".format(n)
    }
}
