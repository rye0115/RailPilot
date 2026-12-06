package com.rye0115.railpilot.core

import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CheckResult(
    val name: String,
    val ok: Boolean,
    val runtimeVerified: Boolean,
    val detail: String,
)

/**
 * Local security self-checks, mirrors railpilot/security/doctor.py.
 * Runtime items are actually executed; design items are guaranteed by the
 * code structure (no password input, no payment endpoints, no captcha code).
 */
object Doctor {

    suspend fun runChecks(
        context: Context,
        store: SecureStore,
        webGuardActive: Boolean,
        blockedCount: Int,
    ): List<CheckResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<CheckResult>()

        try {
            val (roundtrip, noPlaintext, note) = store.probeEncryptedStore()
            results += CheckResult("加密存储（Android Keystore）读写", roundtrip && noPlaintext, true, note)
        } catch (e: Exception) {
            results += CheckResult("加密存储（Android Keystore）读写", false, true, e::class.java.simpleName)
        }

        results += CheckResult(
            "网络白名单允许 *.12306.cn",
            UrlPolicy.isAllowedUrl(Protocol12306.LEFT_TICKET_URL), true, "",
        )
        results += CheckResult(
            "网络白名单拦截明文 HTTP",
            !UrlPolicy.isAllowedUrl("http://kyfw.12306.cn/"), true, "",
        )
        results += CheckResult(
            "网络白名单拦截第三方域名",
            !UrlPolicy.isAllowedUrl("https://example.com/"), true, "",
        )
        results += CheckResult(
            "WebView 域名守卫已挂载（已拦截 $blockedCount 个外部请求）",
            webGuardActive, true, "",
        )
        val noBackup = (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) == 0
        results += CheckResult("禁止系统云备份 / 设备迁移", noBackup, true, "")

        val sample = Redact.text("tk=abcdefghijklmnopqrstuvwxyz012345&uamtk=secretvalue")
        results += CheckResult("日志脱敏自检", sample.contains("<redacted>"), true, sample.take(48))

        results += CheckResult("仅扫码登录，不收集账号密码", true, false, "设计保证：应用内无密码输入")
        results += CheckResult("不自动支付，支付由人工完成", true, false, "设计保证：引擎不访问支付接口")
        results += CheckResult("不绕过验证码", true, false, "设计保证：遇到验证即停止并转人工")
        results += CheckResult("单账号，无代理池 / 设备伪装 / 遥测", true, false, "设计保证：无相关代码与依赖")
        results
    }
}
