package com.huanchengfly.tieba.post.ui.page.login

import com.google.zxing.BarcodeFormat
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import com.huanchengfly.tieba.post.api.passport.BaiduQrLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginQrDecoderTest {
    private val url = "https://wappass.baidu.com/wp/?qrlogin&t=1234567890&error=0" +
            "&sign=0123456789abcdef0123456789abcdef&cmd=login&lp=pc&tpl=tb&adapter=3" +
            "&logPage=traceId:pc_loginv5_1234567890,logPage:loginv5&qrloginfrom=pc&local=zh-CN"

    private fun frame(background: Int, scale: Int): RGBLuminanceSource {
        // 模拟贴吧网页版将二维码直接铺在深色卡片上，四周没有白色留边。
        val code = QRCodeWriter().encode(
            url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)
        )
        val size = code.width * scale
        val side = size + 168
        val pixels = IntArray(side * side) { background }
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[(y + 64) * side + x + 104] =
                    if (code[x / scale, y / scale]) 0 else 0xffffff
            }
        }
        return RGBLuminanceSource(side, side, pixels)
    }

    @Test
    fun detectsLoginCodeWithoutWhiteMarginAtDifferentDistances() {
        for (scale in listOf(4, 7, 10)) {
            val decoder = LoginQrDecoder(emptyMap<DecodeHintType, Any>())
            val source = frame(0x161616, scale)
            val text = (1..7).firstNotNullOfOrNull { decoder.decode(source)?.text }
            assertEquals("module width $scale", url, text?.let(BaiduQrLogin::parse))
        }
    }

    @Test
    fun readsNormalCodeImmediatelyAndIgnoresEmptyPreview() {
        val decoder = LoginQrDecoder(emptyMap<DecodeHintType, Any>())
        assertNull(decoder.decode(RGBLuminanceSource(160, 160, IntArray(160 * 160))))
        assertEquals(url, decoder.decode(frame(0xffffff, 5))?.text)
    }
}
