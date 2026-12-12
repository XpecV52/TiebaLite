package com.huanchengfly.tieba.post.api.passport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduQrLoginTest {
    private val base = "https://wappass.baidu.com/wp/?"

    @Test
    fun keepsOriginalQueryAndEscapes() {
        val full = base + "qrlogin&t=123&error=0&sign=Test%2bA%2FB%3D&cmd=login" +
                "&lp=pc&tpl=tb&adapter=1&qrloginfrom=pc&local=%E5%8C%97%E4%BA%AC"
        val minimal = "https://WAPPASS.baidu.com:443/wp/?qrlogin&sign=x"
        assertEquals(full, BaiduQrLogin.parse(full))
        assertEquals(minimal, BaiduQrLogin.parse(minimal))
    }

    @Test
    fun acceptsPcLoginTraceWithoutChangingItsEncoding() {
        val prefix = base + "qrlogin&sign=x&local=%E5%8C%97%E4%BA%AC&logPage="
        val plain = prefix + "traceId:pc_loginv5_1234567890,logPage:loginv5"
        val encoded = prefix + "traceId%3Apc_loginv4_1234567890%2ClogPage%3Aloginv4"
        assertEquals(plain, BaiduQrLogin.parse(plain))
        assertEquals(encoded, BaiduQrLogin.parse(encoded))
    }

    @Test
    fun rejectsUnexpectedOrInjectedLoginTrace() {
        val prefix = base + "qrlogin&sign=x&logPage="
        val trace = "traceId:pc_loginv4_1234567890,logPage:loginv4"
        listOf(
            "https%3A%2F%2Foutside.invalid",
            "traceId:pc_loginv5_1234567890,logPage:loginv4",
            "traceId:pc_loginv4_outside.invalid,logPage:loginv4",
            "traceId:pc_loginv4_1234567890,logPage://outside.invalid",
            "$trace%26u%3Doutside.invalid",
            "$trace%0D%0Ainjected",
            "$trace&logPage=$trace",
        ).forEach { assertNull(it, BaiduQrLogin.parse(prefix + it)) }
    }

    @Test
    fun requiresExactEntryPathAndFirstFlag() {
        listOf(
            "https://passport.baidu.com/wp/?qrlogin&sign=x",
            "https://wappass.baidu.com/wp?qrlogin&sign=x",
            "https://wappass.baidu.com/other/../wp/?qrlogin&sign=x",
            "https://wappass.baidu.com/%77p/?qrlogin&sign=x",
            base + "sign=x&qrlogin",
            base + "qrlogin=&sign=x",
            base + "qrlogin&sign=x#fragment",
            base + "qrlogin&qrlogin&sign=x",
        ).forEach { assertNull(it, BaiduQrLogin.parse(it)) }
    }

    @Test
    fun requiresOneNonBlankSignature() {
        listOf(
            "qrlogin", "qrlogin&t=1", "qrlogin&sign", "qrlogin&sign=",
            "qrlogin&sign=%20", "qrlogin&sign=+", "qrlogin&sign=x&sign=y",
            "qrlogin&sign=x&%73ign=y", "qrlogin&sign=x%26sign=y",
        ).forEach { assertNull(it, BaiduQrLogin.parse(base + it)) }
    }

    @Test
    fun rejectsInjectedLinksAndExtraParameters() {
        listOf(
            "&u=https://outside.invalid/",
            "&redirect_uri=https%3A%2F%2Foutside.invalid",
            "&cmd=%2F%2Foutside.invalid",
            "&tpl=https%3A%2F%2Foutside.invalid",
            "&local=https%3A%2F%2Foutside.invalid",
            "&t=1%26u%3Doutside.invalid",
            "&t=1%2526u%253Doutside.invalid",
            ";url=outside.invalid",
            "%0D%0Ainjected",
            "&unknown=1",
        ).forEach { assertNull(it, BaiduQrLogin.parse(base + "qrlogin&sign=x" + it)) }
    }

    @Test
    fun rejectsUnsafeOriginsOnScanAndNavigation() {
        listOf(
            "http://wappass.baidu.com",
            "https://wappass.baidu.com:8080",
            "https://wappass.baidu.com:",
            "https://wappass.baidu.com.outside.invalid",
            "https://other.wappass.baidu.com",
            "https://wappass.baidu.com@outside.invalid",
            "https://user:pass@wappass.baidu.com",
            "https://@wappass.baidu.com",
            "https://outside.invalid\\@wappass.baidu.com",
            "https://%77appass.baidu.com",
            "//wappass.baidu.com",
            "javascript:alert(1)",
            "intent://wappass.baidu.com",
            "not a URL",
        ).forEach { origin ->
            val url = "$origin/wp/?qrlogin&sign=x"
            assertNull(url, BaiduQrLogin.parse(url))
            assertFalse(url, BaiduQrLogin.isAllowedNavigation(url))
        }
    }

    @Test
    fun permitsOnlyBaiduPassportOriginsForFurtherNavigation() {
        assertTrue(BaiduQrLogin.isAllowedNavigation("https://wappass.baidu.com/wp/confirm"))
        assertTrue(BaiduQrLogin.isAllowedNavigation("https://passport.baidu.com:443/verify"))
        assertFalse(BaiduQrLogin.isAllowedNavigation("https://tieba.baidu.com/"))
        assertFalse(BaiduQrLogin.isAllowedNavigation("https://passport.baidu.com.outside.invalid/"))
        assertFalse(BaiduQrLogin.isAllowedNavigation("http://passport.baidu.com/"))
    }
}
