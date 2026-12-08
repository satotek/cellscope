package dev.satotek.cellscope.data.map

import android.content.Context
import dev.satotek.cellscope.BuildConfig
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.TimeUnit

/**
 * Initializes MapLibre lazily on the main thread when a map view or offscreen snapshotter is first
 * needed, keeping background-only starts (HUD service, Quick Settings tiles) free of native GL
 * overhead. Also attaches an identifying User-Agent as requested by OpenFreeMap's terms.
 */
object MapLibreInit {
    private var configured = false

    fun ensure(context: Context) {
        val app = context.applicationContext
        // The instance must exist before the HTTP client is set: touching HttpRequestUtil loads
        // HttpRequestImpl, whose static initializer asks MapLibre for the application context.
        if (!MapLibre.hasInstance()) {
            MapLibre.getInstance(app)
        }
        if (!configured) {
            configured = true
            val ua = "CellScope/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})"
            val dispatcher = Dispatcher().apply { maxRequestsPerHost = 20 }
            val client = OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val req = chain.request().newBuilder()
                        .header("User-Agent", ua)
                        .build()
                    chain.proceed(req)
                }
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            HttpRequestUtil.setLogEnabled(false)
        }
    }
}
