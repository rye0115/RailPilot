package com.rye0115.railpilot.ui

import android.app.Activity
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.rye0115.railpilot.core.AppLog
import com.rye0115.railpilot.core.RailEngine
import com.rye0115.railpilot.core.SecureStore
import com.rye0115.railpilot.web.RailWebView

/**
 * Activity-scoped container: created once in onCreate, torn down only on a
 * real finish (rotation etc. never recreates the activity thanks to
 * configChanges in the manifest), so the WebView and its cookies survive.
 */
class AppScope(private val activity: Activity) {

    val context: Context get() = activity

    val log = AppLog(activity)
    val store = SecureStore(activity)
    val web = RailWebView(activity) { level, msg -> log.log(level, msg) }
    val engine = RailEngine(activity, store, log, web)

    fun shutdown() {
        engine.shutdown()
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
        WebStorage.getInstance().deleteAllData()
        web.webView.clearCache(true)
        web.destroy()
        log.log("INFO", "已退出并清除登录态（登录态默认不落盘）。")
        log.close()
    }
}
