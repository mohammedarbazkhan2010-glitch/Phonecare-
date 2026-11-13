package com.phonecare.consent

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

enum class Scope { BATTERY, CHARGING, HEALTH, NETWORK, LOCATION, CAMERA_LIVE, MIC_LIVE }

data class Grant(val pairingId: String, val controllerName: String, val scope: Scope, val expiresAt: Long)

/**
 * Owner-side consent registry. Every grant is created on THIS device by the owner,
 * is scoped and expiring, and can be revoked at any time.
 * TODO: back with EncryptedFile/Keystore AES key (see README); prefs used here for clarity.
 */
class ConsentStore(ctx: Context) {
    private companion object { const val MAX_LIVE_DAYS = 30 }

    private val prefs: SharedPreferences = ctx.getSharedPreferences("consent", Context.MODE_PRIVATE)

    /** Standing camera/mic access: owner approves ONCE, no per-session tap afterwards. */
    fun grantLive(pairingId: String, controllerName: String, scopes: Set<Scope>, days: Int) {
        require(scopes.all { it == Scope.CAMERA_LIVE || it == Scope.MIC_LIVE })
        require(days in 1..MAX_LIVE_DAYS) { "Live access must expire within $MAX_LIVE_DAYS days" }
        val exp = System.currentTimeMillis() + days * 86_400_000L
        scopes.forEach { s ->
            save(load().filterNot { it.pairingId == pairingId && it.scope == s } + Grant(pairingId, controllerName, s, exp))
        }
        audit("LIVE ACCESS ON $scopes for $controllerName, $days days")
    }

    /** True while a standing live grant is active. Revoke or expiry turns it off immediately. */
    fun isLiveAllowed(pairingId: String, scope: Scope) = isAllowed(pairingId, scope)

    fun grant(g: Grant) {
        require(g.scope !in setOf(Scope.CAMERA_LIVE, Scope.MIC_LIVE)) {
            "Use grantLive() for camera/mic so the owner sees the explicit warning"
        }
        val all = load().filterNot { it.pairingId == g.pairingId && it.scope == g.scope } + g
        save(all); audit("GRANT ${g.scope} to ${g.controllerName}")
    }

    fun isAllowed(pairingId: String, scope: Scope, now: Long = System.currentTimeMillis()) =
        load().any { it.pairingId == pairingId && it.scope == scope && it.expiresAt > now }

    fun activeAccess(now: Long = System.currentTimeMillis()) = load().filter { it.expiresAt > now }

    fun revoke(pairingId: String, scope: Scope? = null) {
        save(load().filterNot { it.pairingId == pairingId && (scope == null || it.scope == scope) })
        audit("REVOKE ${scope ?: "ALL"} for $pairingId")
    }

    /** Disconnect: remove all grants for this controller. Caller also deletes the session key. */
    fun disconnect(pairingId: String) { revoke(pairingId); audit("DISCONNECT $pairingId") }

    // ---- Optional one-shot approval (owner picks this instead of standing Live access) ----
    private val pending = HashMap<String, Pair<Scope, Long>>()

    fun requestMedia(pairingId: String, scope: Scope) {
        require(scope == Scope.CAMERA_LIVE || scope == Scope.MIC_LIVE)
        pending[pairingId] = scope to System.currentTimeMillis() + 60_000
        audit("MEDIA REQUEST $scope from $pairingId")
    }

    /** Called ONLY from an owner tap on an in-app Approve button. Returns session end time. */
    fun approveMedia(pairingId: String, scope: Scope, durationMs: Long = 5 * 60_000): Long? {
        val p = pending.remove(pairingId) ?: return null
        if (p.first != scope || p.second < System.currentTimeMillis()) return null
        audit("MEDIA APPROVED $scope for ${durationMs / 1000}s")
        return System.currentTimeMillis() + durationMs
    }

    fun denyMedia(pairingId: String) { pending.remove(pairingId); audit("MEDIA DENIED $pairingId") }

    // ---- Audit log, readable by the owner ----
    fun audit(msg: String) {
        val arr = JSONArray(prefs.getString("audit", "[]"))
        arr.put(JSONObject().put("t", System.currentTimeMillis()).put("m", msg))
        prefs.edit().putString("audit", arr.toString()).apply()
    }

    fun auditLog(): List<Pair<Long, String>> {
        val arr = JSONArray(prefs.getString("audit", "[]"))
        return (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getLong("t") to o.getString("m") } }
    }

    private fun load(): List<Grant> {
        val arr = JSONArray(prefs.getString("grants", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Grant(o.getString("p"), o.getString("n"), Scope.valueOf(o.getString("s")), o.getLong("e"))
        }
    }

    private fun save(list: List<Grant>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("p", it.pairingId).put("n", it.controllerName).put("s", it.scope.name).put("e", it.expiresAt)) }
        prefs.edit().putString("grants", arr.toString()).apply()
    }
}
