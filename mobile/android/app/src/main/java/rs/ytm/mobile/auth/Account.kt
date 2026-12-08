package rs.ytm.mobile.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Request
import java.security.MessageDigest

/**
 * The signed-in Google account: music.youtube.com's cookies, taken from the sign-in
 * WebView, as desktop ytm-rs keeps them (`webmusic.rs`). Requests are signed with
 * `SAPISIDHASH`, and the cookies Google rotates as they're used are kept.
 *
 * Stored in the app's private preferences, which only this app can read.
 */
class Account(context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    data class Profile(val name: String, val handle: String?, val photo: String?)

    class Session(val cookie: String, val visitorData: String?, val authUser: Int = 0) {
        fun get(name: String): String? = cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

        fun sign(b: Request.Builder, origin: String) {
            val ts = System.currentTimeMillis() / 1000
            val parts = listOf("SAPISIDHASH" to "SAPISID", "SAPISID1PHASH" to "__Secure-1PAPISID", "SAPISID3PHASH" to "__Secure-3PAPISID").mapNotNull { (scheme, name) ->
                val sid = get(name) ?: return@mapNotNull null
                "$scheme ${ts}_${sha1("$ts $sid $origin")}"
            }
            b.header("Cookie", cookie)
            if (parts.isNotEmpty()) b.header("Authorization", parts.joinToString(" "))
            b.header("X-Goog-AuthUser", authUser.toString())
        }
    }

    private val _session = MutableStateFlow(load())
    val signedIn: StateFlow<Session?> = _session

    private val _profile = MutableStateFlow(prefs.getString("name", null)?.let { Profile(it, prefs.getString("handle", null), prefs.getString("photo", null)) })
    val profile: StateFlow<Profile?> = _profile

    fun session(): Session? = _session.value

    private fun load(): Session? {
        val c = prefs.getString("cookie", null) ?: return null
        if (!c.contains("SAPISID=") && !c.contains("__Secure-3PAPISID=")) return null
        return Session(c, prefs.getString("visitor", null))
    }

    /** From the sign-in WebView's cookie jar. False when it holds no signed-in session. */
    fun signIn(cookie: String): Boolean {
        val s = Session(cookie, null)
        if (s.get("SAPISID") == null && s.get("__Secure-3PAPISID") == null) return false
        prefs.edit().putString("cookie", cookie).remove("visitor").apply()
        _session.value = s
        return true
    }

    fun setProfile(p: Profile?) {
        _profile.value = p
        prefs.edit().putString("name", p?.name).putString("handle", p?.handle).putString("photo", p?.photo).apply()
    }

    fun signOut() {
        prefs.edit().clear().apply()
        _session.value = null
        _profile.value = null
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
    }

    /** Google replaces session cookies as they're used; a copy that never takes the new ones looks stolen. */
    @Synchronized
    fun keep(setCookies: List<String>) {
        val cur = _session.value ?: return
        if (setCookies.isEmpty()) return
        val jar = LinkedHashMap<String, String>()
        cur.cookie.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { jar[it.substringBefore('=')] = it.substringAfter('=') }
        var changed = false
        for (line in setCookies) {
            val parts = line.split(';').map { it.trim() }
            val kv = parts.firstOrNull() ?: continue
            if (!kv.contains('=')) continue
            val domain = parts.firstOrNull { it.startsWith("Domain=", ignoreCase = true) }?.substringAfter('=')?.trimStart('.')
            if (domain != null && domain != "youtube.com") continue
            val expired = parts.any { it.startsWith("Expires=", true) && it.contains("1970") } || parts.any { it.equals("Max-Age=0", true) }
            if (expired) continue
            val (k, v) = kv.substringBefore('=') to kv.substringAfter('=')
            if (v.isEmpty() || jar[k] == v) continue
            jar[k] = v
            changed = true
        }
        if (!changed) return
        val cookie = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
        prefs.edit().putString("cookie", cookie).apply()
        _session.value = Session(cookie, cur.visitorData, cur.authUser)
    }
}

private fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
