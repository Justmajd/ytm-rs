package rs.ytm.mobile

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import rs.ytm.mobile.api.InnerTube
import rs.ytm.mobile.api.Music
import rs.ytm.mobile.auth.Account
import rs.ytm.mobile.jam.JamController
import rs.ytm.mobile.playback.PlayerHub

class App : Application(), SingletonImageLoader.Factory {
    lateinit var account: Account
    lateinit var api: InnerTube
    lateinit var music: Music
    lateinit var hub: PlayerHub
    lateinit var jam: JamController
    lateinit var settings: Settings

    override fun onCreate() {
        super.onCreate()
        account = Account(this)
        api = InnerTube(this, account)
        music = Music(api, account)
        hub = PlayerHub(this, music)
        jam = JamController(hub, api.http)
        settings = Settings(this)
        hub.autoplay = settings.autoplay
        hub.normalize = settings.normalize
    }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { api.http })) }
        .crossfade(true)
        .build()
}

/** The few things the listener sets, kept between launches. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var autoplay: Boolean
        get() = p.getBoolean("autoplay", true)
        set(v) = p.edit().putBoolean("autoplay", v).apply()
    var normalize: Boolean
        get() = p.getBoolean("normalize", true)
        set(v) = p.edit().putBoolean("normalize", v).apply()
    var jamName: String
        get() = p.getString("jam_name", null) ?: ""
        set(v) = p.edit().putString("jam_name", v).apply()
    var hideExplicit: Boolean
        get() = p.getBoolean("hide_explicit", false)
        set(v) = p.edit().putBoolean("hide_explicit", v).apply()
    var recentSearches: List<String>
        get() = p.getString("recent", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = p.edit().putString("recent", v.take(12).joinToString("\n")).apply()
}
