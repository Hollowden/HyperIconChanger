package com.hypericon.changer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** 图标形状裁切模式 */
enum class IconShapeMode(val label: String) {
    HYPER_SQUIRCLE("HyperOS 圆角"),
    ORIGINAL("原图透明"),
    CIRCLE("纯圆"),
    ROUNDED_SQUARE("小圆角"),
}

/** 图标背景填充模式 */
enum class IconBgMode(val label: String, val color: Int) {
    TRANSPARENT("透明", Color.TRANSPARENT),
    WHITE("纯白", Color.WHITE),
    BLACK("纯黑", Color.BLACK),
    SOFT_GRAY("柔灰", Color.parseColor("#F2F3F7")),
    AUTO_EDGE("自动边缘色", Color.TRANSPARENT),
}

/** 单次图标编辑参数 */
data class IconEditConfig(
    val scale: Float = 1.0f,       // 0.55f ~ 1.60f
    val offsetX: Float = 0.0f,     // -0.35f ~ +0.35f（占画布宽度比例）
    val offsetY: Float = 0.0f,     // -0.35f ~ +0.35f（占画布高度比例）
    val shape: IconShapeMode = IconShapeMode.HYPER_SQUIRCLE,
    val bgMode: IconBgMode = IconBgMode.TRANSPARENT,
)

/**
 * 高质量图标解码与渲染引擎
 * 输出 256x256 标准 RGBA PNG（与 HyperOS 主题 res/drawable-xxhdpi 规范完全一致）
 */
object IconRenderer {
    const val OUTPUT_SIZE = 256

    /** 从相册 Uri 安全解码并限制最大边长，避免大图 OOM */
    fun decodeUri(context: Context, uri: Uri, maxDim: Int = 1024): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 将系统 Drawable 转为 Bitmap，用于列表或原图标预览 */
    fun drawableToBitmap(drawable: Drawable, size: Int = 192): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            return drawable.bitmap
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bmp
    }

    /** 根据编辑参数渲染最终标准图标 Bitmap */
    fun renderIcon(source: Bitmap, config: IconEditConfig, size: Int = OUTPUT_SIZE): Bitmap {
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // 先构造内容层
        val content = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val contentCanvas = Canvas(content)

        // 1. 背景填充
        val bgColor = when (config.bgMode) {
            IconBgMode.AUTO_EDGE -> sampleEdgeColor(source)
            else -> config.bgMode.color
        }
        if (bgColor != Color.TRANSPARENT) {
            contentCanvas.drawColor(bgColor)
        }

        // 2. 居中 cover 适配 + 用户缩放与偏移
        val srcW = source.width.toFloat().coerceAtLeast(1f)
        val srcH = source.height.toFloat().coerceAtLeast(1f)
        // 默认以短边铺满（对于正方形图刚好 1:1；对长方形图自动居中裁切不留黑边）
        val baseScale = max(size / srcW, size / srcH)
        val finalScale = baseScale * config.scale

        val dx = (size - srcW * finalScale) / 2f + config.offsetX * size
        val dy = (size - srcH * finalScale) / 2f + config.offsetY * size

        val matrix = Matrix().apply {
            postScale(finalScale, finalScale)
            postTranslate(dx, dy)
        }
        contentCanvas.drawBitmap(source, matrix, paint)

        // 3. 形状遮罩裁切
        if (config.shape == IconShapeMode.ORIGINAL) {
            canvas.drawBitmap(content, 0f, 0f, paint)
        } else {
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val maskPath = buildShapePath(config.shape, size.toFloat())
            val saveCount = canvas.saveLayer(0f, 0f, size.toFloat(), size.toFloat(), null)
            canvas.drawPath(maskPath, maskPaint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(content, 0f, 0f, paint)
            paint.xfermode = null
            canvas.restoreToCount(saveCount)
        }

        content.recycle()
        return output
    }

    /** 编码为无损 PNG 字节数组 */
    fun toPngBytes(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
        return baos.toByteArray()
    }

    /** 采样图片四角像素平均色作为自动背景色 */
    private fun sampleEdgeColor(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.WHITE
        val pts = listOf(
            0 to 0, (w - 1) to 0, 0 to (h - 1), (w - 1) to (h - 1),
            w / 2 to 0, w / 2 to (h - 1), 0 to h / 2, (w - 1) to h / 2
        )
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0
        for ((x, y) in pts) {
            val px = bitmap.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
            if (Color.alpha(px) > 128) {
                rSum += Color.red(px)
                gSum += Color.green(px)
                bSum += Color.blue(px)
                count++
            }
        }
        if (count == 0) return Color.WHITE
        return Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
    }

    /**
     * 构造 HyperOS 风格连续曲率超椭圆（Squircle）或圆形/小圆角 Path
     * 严格对齐 HyperOS transform_config.xml 的 ConfigIconMask 比例
     */
    private fun buildShapePath(mode: IconShapeMode, s: Float): Path {
        val path = Path()
        when (mode) {
            IconShapeMode.CIRCLE -> {
                path.addOval(RectF(0f, 0f, s, s), Path.Direction.CW)
            }
            IconShapeMode.ROUNDED_SQUARE -> {
                val r = s * 0.16f
                path.addRoundRect(RectF(0f, 0f, s, s), r, r, Path.Direction.CW)
            }
            IconShapeMode.HYPER_SQUIRCLE, IconShapeMode.ORIGINAL -> {
                // HyperOS 原生 transform_config.xml ConfigIconMask 100x100 精确坐标缩放
                val k = s / 100f
                path.moveTo(0f, 42.67f * k)
                path.cubicTo(0f, 27.73f * k, 0f, 20.26f * k, 2.91f * k, 14.56f * k)
                path.cubicTo(5.47f * k, 9.54f * k, 9.54f * k, 5.47f * k, 14.56f * k, 2.91f * k)
                path.cubicTo(20.26f * k, 0f, 27.74f * k, 0f, 42.67f * k, 0f)
                path.lineTo(57.33f * k, 0f)
                path.cubicTo(72.26f * k, 0f, 79.74f * k, 0f, 85.44f * k, 2.91f * k)
                path.cubicTo(90.46f * k, 5.47f * k, 94.53f * k, 9.54f * k, 97.09f * k, 14.56f * k)
                path.cubicTo(100f * k, 20.26f * k, 100f * k, 27.73f * k, 100f * k, 42.67f * k)
                path.lineTo(100f * k, 57.33f * k)
                path.cubicTo(100f * k, 72.27f * k, 100f * k, 79.74f * k, 97.09f * k, 85.44f * k)
                path.cubicTo(94.53f * k, 90.46f * k, 90.46f * k, 94.53f * k, 85.44f * k, 97.09f * k)
                path.cubicTo(79.74f * k, 100f * k, 72.26f * k, 100f * k, 57.33f * k, 100f * k)
                path.lineTo(42.67f * k, 100f * k)
                path.cubicTo(27.74f * k, 100f * k, 20.26f * k, 100f * k, 14.56f * k, 97.09f * k)
                path.cubicTo(9.54f * k, 94.53f * k, 5.47f * k, 90.46f * k, 2.91f * k, 85.44f * k)
                path.cubicTo(0f, 79.74f * k, 0f, 72.27f * k, 0f, 57.33f * k)
                path.close()
            }
        }
        return path
    }
}
