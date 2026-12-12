package com.huanchengfly.tieba.post.api.passport

import java.net.URI
import java.net.URISyntaxException

/** 只接受百度电脑端登录二维码，扫码后由百度的网页完成授权确认。 */
object BaiduQrLogin {
    private const val QR_HOST = "wappass.baidu.com"
    private val allowedHosts = setOf(QR_HOST, "passport.baidu.com")
    val allowedOrigins = allowedHosts.map { "https://$it" }.toSet()
    private val allowedParameters = setOf(
        "t", "error", "sign", "cmd", "lp", "tpl", "adapter", "qrloginfrom", "local", "logPage"
    )
    private val parameterValue = Regex("[A-Za-z0-9._~+/=-]*")
    // 百度登录码会把中文地区名放在经过百分号编码的 local 参数中。
    private val location = Regex("""[\p{L}\p{N} ._~-]{0,64}""")
    // traceId 和 logPage 必须指向同一版本的电脑登录页。
    private val logPage = Regex("""traceId:pc_login(v[0-9]+)_[0-9]+,logPage:login\1""")

    fun parse(raw: String): String? {
        val uri = passportUri(raw) ?: return null
        if (!QR_HOST.equals(uri.host, ignoreCase = true) ||
            uri.rawPath != "/wp/" || uri.rawFragment != null
        ) return null

        val fields = uri.rawQuery?.split('&') ?: return null
        if (fields.first() != "qrlogin") return null

        // 参数名按原文匹配。拒绝编码后夹带的分隔符、跳转地址和重复字段。
        val decoded = uri.query?.split('&') ?: return null
        if (decoded.size != fields.size) return null
        val seen = mutableSetOf<String>()
        for (index in 1 until fields.size) {
            val field = fields[index]
            val name = field.substringBefore('=')
            if ('=' !in field || name !in allowedParameters || !seen.add(name)) return null
            val value = decoded[index].substringAfter('=')
            val pattern = when (name) {
                "local" -> location
                "logPage" -> logPage
                else -> parameterValue
            }
            if (!pattern.matches(value) || value.startsWith("//")) return null
            // 表单参数中未转义的加号表示空格。
            if (name == "sign" && field.substringAfter('=').trim('+').isBlank()) return null
        }

        // 保持原始参数顺序、转义和无等号的 qrlogin 标志。
        return raw.takeIf { "sign" in seen }
    }

    fun isAllowedNavigation(url: String): Boolean = passportUri(url) != null

    private fun passportUri(url: String): URI? {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!"https".equals(uri.scheme, ignoreCase = true)) return null
        // 匹配完整的原始 authority，排除用户信息、非标准端口和伪装域名。
        val authority = uri.rawAuthority?.lowercase() ?: return null
        return uri.takeIf { authority.removeSuffix(":443") in allowedHosts }
    }
}
