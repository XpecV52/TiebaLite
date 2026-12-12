package com.huanchengfly.tieba.post.ui.page.login

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.Result
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.journeyapps.barcodescanner.Decoder
import kotlin.math.roundToInt

/** 先按正常二维码解码，再处理贴着深色背景、缺少白色留边的登录码。 */
internal class LoginQrDecoder(hints: Map<DecodeHintType, *>) : Decoder(
    MultiFormatReader().apply {
        setHints(hints + mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        ))
    }
) {
    private var sums = IntArray(0)
    private val runs = IntArray(64)
    private var scaleIndex = 0
    // 透视和屏幕像素会影响码元宽度，逐帧尝试相邻尺度，避免一帧重复解码多次。
    private val scales = floatArrayOf(3.4f, 3.3f, 3f, 3.6f, 4f, 2f, 2.6f)

    override fun decode(source: LuminanceSource): Result? {
        super.decode(source)?.let { return it }
        val bitmap = BinaryBitmap(GlobalHistogramBinarizer(source))
        val matrix = try {
            bitmap.blackMatrix
        } catch (_: NotFoundException) {
            return null
        }
        val module = measureModules(matrix)
        if (module == 0) return null
        val radius = (module * scales[scaleIndex]).roundToInt()
        scaleIndex = (scaleIndex + 1) % scales.size
        clearDarkBackground(matrix, radius)
        return super.decode(bitmap)
    }

    // 统计白色连续像素的常见宽度，同时计算白像素积分图，供下方常数时间查询邻域亮度。
    private fun measureModules(matrix: BitMatrix): Int {
        val width = matrix.width
        val stride = width + 1
        val size = stride * (matrix.height + 1)
        if (sums.size != size) sums = IntArray(size)
        runs.fill(0)
        for (y in 0 until matrix.height) {
            var white = 0
            var run = 0
            val row = y * stride
            for (x in 0 until width) {
                if (matrix[x, y]) {
                    if (run in 2 until runs.size) runs[run]++
                    run = 0
                } else {
                    white++
                    run++
                }
                sums[row + stride + x + 1] = sums[row + x + 1] + white
            }
        }
        var best = 0
        var module = 0
        for (i in 2..minOf(width / 21, runs.size - 2)) {
            val score = runs[i - 1] + 2 * runs[i] + runs[i + 1]
            if (score > best) {
                best = score
                module = i
            }
        }
        return module
    }

    private fun clearDarkBackground(matrix: BitMatrix, radius: Int) {
        val width = matrix.width
        val stride = width + 1
        for (y in 0 until matrix.height) {
            val top = maxOf(0, y - radius)
            val bottom = minOf(matrix.height, y + radius + 1)
            val upper = top * stride
            val lower = bottom * stride
            for (x in 0 until width) {
                if (!matrix[x, y]) continue
                val left = maxOf(0, x - radius)
                val right = minOf(width, x + radius + 1)
                val white = sums[lower + right] - sums[upper + right] -
                        sums[lower + left] + sums[upper + left]
                // 大片连续深色背景的白色占比远低于二维码内部和三个定位图案。
                if (white * 100 < 17 * (right - left) * (bottom - top)) matrix.unset(x, y)
            }
        }
    }
}
