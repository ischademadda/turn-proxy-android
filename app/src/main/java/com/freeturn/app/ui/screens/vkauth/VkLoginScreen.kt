@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.freeturn.app.ui.screens.vkauth

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.freeturn.app.R
import com.freeturn.app.data.VkAccountStore
import com.freeturn.app.ui.components.BusyProgressIndicator
import com.freeturn.app.ui.components.SettingsBackButton
import com.freeturn.app.ui.theme.Spacing
import java.util.Locale

private const val VK_START_URL = "https://vk.ru/"
private const val POLL_MS = 1_200L

/** Хосты, на которые WebView входа может уйти верхним уровнем (VK ID и его провайдеры). */
private val ALLOWED_HOST_SUFFIXES = listOf(
    "vk.ru", "vk.com", "vk.me", "vkontakte.ru", "userapi.com", "vkuser.net",
    "ok.ru", "mail.ru",
)

internal fun isAllowedVkLoginUrl(url: String): Boolean = runCatching {
    val uri = android.net.Uri.parse(url)
    val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching false
    uri.scheme?.lowercase(Locale.ROOT) == "https" &&
        ALLOWED_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}.getOrDefault(false)

/**
 * Вход в аккаунт VK во встроенном WebView. Пользователь логинится сам (2FA, капча и
 * подтверждения VK работают как в браузере), а экран ждёт, пока в CookieManager
 * появится пара кук сессии: remixsid (vk.ru) и p (login.vk.ru). Они HttpOnly, поэтому
 * берутся из CookieManager, а не через JS. После захвата WebView-куки стираются:
 * сессия живёт только в [VkAccountStore].
 */
@Composable
fun VkLoginScreen(
    onLoggedIn: (cookieHeader: String) -> Unit,
    onBack: () -> Unit,
) {
    val currentOnLoggedIn by rememberUpdatedState(onLoggedIn)
    var progress by remember { mutableFloatStateOf(0f) }
    val harvester = remember { CookieHarvester { header -> currentOnLoggedIn(header) } }

    DisposableEffect(Unit) {
        onDispose { harvester.stop() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            stringResource(R.string.vk_login_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            stringResource(R.string.vk_login_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = { SettingsBackButton(onBack) }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    createVkLoginWebView(ctx, harvester).apply {
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress = newProgress / 100f
                            }
                        }
                        // Чистый старт: без чужих кук прошлых входов и капчи.
                        CookieManager.getInstance().removeAllCookies {
                            loadUrl(VK_START_URL)
                            harvester.start()
                        }
                    }
                },
                onRelease = {
                    harvester.stop()
                    it.stopLoading()
                    it.destroy()
                    clearWebViewSession()
                }
            )
            if (progress < 1f) {
                BusyProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = Spacing.lg)
                )
            }
        }
    }
}

/** Опрашивает CookieManager, пока не появится пара кук сессии; отдаёт её один раз. */
private class CookieHarvester(private val onHarvested: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private var done = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            check()
            if (running) main.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running || done) return
        running = true
        main.postDelayed(tick, POLL_MS)
    }

    fun stop() {
        running = false
        main.removeCallbacks(tick)
    }

    fun check() {
        if (done) return
        val cm = CookieManager.getInstance()
        // vk.ru - основной домен; vk.com - если VK оставил сессию на старом.
        val header = VkAccountStore.buildCookieHeader(
            cm.getCookie("https://vk.ru/"), cm.getCookie("https://login.vk.ru/")
        ) ?: VkAccountStore.buildCookieHeader(
            cm.getCookie("https://vk.com/"), cm.getCookie("https://login.vk.com/")
        ) ?: return
        done = true
        stop()
        onHarvested(header)
    }
}

private fun clearWebViewSession() {
    CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
    WebStorage.getInstance().deleteAllData()
}

@SuppressLint("SetJavaScriptEnabled")
private fun createVkLoginWebView(context: android.content.Context, harvester: CookieHarvester) =
    WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowContentAccess = false
        settings.allowFileAccess = false
        // Без маркера WebView VK показывает обычную мобильную страницу входа.
        settings.userAgentString = settings.userAgentString.replace("; wv)", ")")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !isAllowedVkLoginUrl(request.url.toString())

            override fun onPageFinished(view: WebView, url: String) {
                harvester.check()
            }
        }
    }
