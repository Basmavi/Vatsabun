package com.vatsabun.app

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

/** GeckoView'in 2 MB'lık "data:" sınırının güvenli altı (base64 boyutu üçte bir büyütür). */
private const val DATA_LIMIT = 1_400_000

/** Firefox'un motoru (GeckoView). Uygulamada tek bir çalışma ortamı olabilir. */
object Gecko {
    private var runtime: GeckoRuntime? = null

    /** Motor yalnız 64 bit ARM telefonlar için pakete konur. */
    val supported: Boolean get() = Build.SUPPORTED_ABIS.contains("arm64-v8a")

    fun runtime(ctx: Context): GeckoRuntime = runtime ?: GeckoRuntime.create(ctx.applicationContext).also { runtime = it }
}

/**
 * Yerel bir sayfayı gösterir. full=false iken betik kapalıdır ve bağlantılar açılmaz.
 * Sayfa dosya yolu yerine veri olarak yüklenir; uygulamanın diğer dosyalarına erişemez.
 */
@Composable
fun GeckoPage(data: ByteArray, mime: String, full: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    key(data, full) {
        // küçük sayfalar doğrudan veri olarak, büyükler yerel sunucudan yüklenir
        val local = remember {
            if (data.size <= DATA_LIMIT) null else LocalPage(data, mime, if (full) null else FileKinds.POLICY)
        }
        DisposableEffect(local) { onDispose { local?.close() } }
        val gecko = remember {
            val s = GeckoSession(GeckoSessionSettings.Builder().allowJavascript(full).usePrivateMode(true).build())
            s.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLoadRequest(
                    session: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest,
                ): GeckoResult<AllowOrDeny>? {
                    val uri = request.uri
                    val own = local != null && (uri == local.url || uri.startsWith(local.url + "#"))
                    if (own || uri.startsWith("data:") || uri.startsWith("about:") || (full && uri.startsWith("http"))) return GeckoResult.allow()
                    if (uri.startsWith("http")) Repo.notice = "Bağlantıyı açmak için üstten Tam modu aç."
                    return GeckoResult.deny()
                }
            }
            s.open(Gecko.runtime(ctx))
            if (local == null) s.load(GeckoSession.Loader().data(data, mime))
            else s.load(GeckoSession.Loader().uri(local.url))
            s
        }
        AndroidView(
            factory = { GeckoView(it).also { view -> view.setSession(gecko) } },
            modifier = modifier,
            onRelease = {
                it.releaseSession()
                gecko.close()
            },
        )
    }
}
