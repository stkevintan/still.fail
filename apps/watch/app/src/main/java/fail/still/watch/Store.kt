package fail.still.watch

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

private val random = SecureRandom()

fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

fun randomHex(n: Int): String = randomBytes(n).joinToString("") { "%02x".format(it) }

fun base64Url(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

/** What the app keeps on the watch: the device key, the account's tokens, the workspace's credential, what was noticed. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("stillfail", Context.MODE_PRIVATE)

    /** The device's iroh key (32 bytes), made once. */
    val deviceKey: ByteArray
        get() {
            prefs.getString("device", null)?.let { return Base64.decode(it, Base64.NO_WRAP) }
            val key = randomBytes(32)
            prefs.edit().putString("device", Base64.encodeToString(key, Base64.NO_WRAP)).apply()
            return key
        }

    var refreshToken: String? by string("refresh")
    var accessToken: String? by string("access")
    var accessExpires: Long by long("accessExpires")
    var email: String? by string("email")
    var workspace: String? by string("workspace")
    var workspaceName: String? by string("workspaceName")
    var credential: String? by string("credential")
    var credentialAt: Long by long("credentialAt")
    /** still.fail cloud's relays, as the credential's answer gave them: `{"relays": […], "entries": […]}`. */
    var relays: String? by string("relays")
    /** The stations, `[{id, name}]` JSON. */
    var stations: String? by string("stations")
    var stationsAt: Long by long("stationsAt")
    /** What was noticed already, `<station>/<thread>` → the seq noticed, JSON. */
    var noticed: String? by string("noticed")

    val signedIn: Boolean get() = refreshToken != null

    fun signOut() {
        val device = prefs.getString("device", null)
        prefs.edit().clear().apply()
        if (device != null) prefs.edit().putString("device", device).apply()
    }

    private fun string(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getString(key, null)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String?) {
            prefs.edit().putString(key, value).apply()
        }
    }

    private fun long(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, Long> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getLong(key, 0)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Long) {
            prefs.edit().putLong(key, value).apply()
        }
    }
}
