package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.max
import kotlin.math.roundToInt

internal object ImageEditRenderer {
    fun render(source: Bitmap, input: ImageEdit, previewMaxEdge: Int? = null): Bitmap {
        require(source.width in 16..2048 && source.height in 16..2048)
        val spec = input.valid()
        val geometry = ImageGeometry.calculate(source.width, source.height, spec, previewMaxEdge)
        val w = geometry.width
        val h = geometry.height
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(result)
            canvas.drawColor(Color.BLACK)
            canvas.save()
            canvas.translate(geometry.translateX, geometry.translateY)
            canvas.scale(if (spec.mirror) -geometry.scale else geometry.scale, geometry.scale)
            canvas.rotate(spec.turns * 90f)
            val color = ColorMatrix().apply { setSaturation(spec.saturation) }
            val c = spec.contrast
            val offset = (1 - c) * 127.5f + spec.brightness * 255f
            color.postConcat(ColorMatrix(floatArrayOf(
                c,0f,0f,0f,offset, 0f,c,0f,0f,offset, 0f,0f,c,0f,offset, 0f,0f,0f,1f,0f
            )))
            canvas.drawBitmap(source, -source.width / 2f, -source.height / 2f,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(color) })
            canvas.restore()
            for (cap in spec.captions) if (cap.text.isNotBlank()) caption(canvas, w, h, cap)
            return result
        } catch (e: Exception) {
            result.recycle()
            throw e
        }
    }

    private fun caption(canvas: Canvas, w: Int, h: Int, cap: ImageCaption) {
        val unit = min(w, h).toFloat()
        val margin = max(2f, unit * .04f)
        val pad = max(1f, unit * .022f)
        val allowed = max(1, (w - 2 * (margin + pad)).roundToInt())
        val text = cap.text.replace("\r\n", "\n").replace('\r', '\n')
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = unit * cap.size
            typeface = Typeface.create(cap.font.family, Typeface.BOLD)
            color = cap.color.argb
            if (!cap.background) {
                val shadow = if (cap.color == CaptionColor.BLACK) Color.WHITE else Color.BLACK
                setShadowLayer(max(1f, unit * .009f), 0f, max(1f, unit * .004f), shadow)
            }
        }
        fun layout(): StaticLayout {
            val lineWidth = text.lineSequence().maxOf { paint.measureText(it) }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint,
                ceil(lineWidth.toDouble()).toInt().coerceIn(1, allowed))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true).build()
        }
        var layout = layout()
        // Keep explicit line breaks; reduce size rather than ellipsize text that does not fit.
        while (layout.height > h - 2 * (margin + pad) && paint.textSize > 1f) {
            paint.textSize = (paint.textSize * .85f).coerceAtLeast(.75f)
            layout = layout()
        }
        require(layout.height <= h - 2 * (margin + pad)) { "Napis nie mieści się na obrazie. Wpisz mniej wierszy." }
        val boxedW = layout.width + 2 * pad
        val boxedH = layout.height + 2 * pad
        val left = (cap.x * w - boxedW / 2).coerceIn(margin, max(margin, w - boxedW - margin))
        val top = (cap.y * h - boxedH / 2).coerceIn(margin, max(margin, h - boxedH - margin))
        if (cap.background) {
            val tint = if (cap.color == CaptionColor.BLACK) 0xe9ffffff.toInt() else 0xc8000000.toInt()
            canvas.drawRoundRect(left, top, left + boxedW, top + boxedH, pad, pad,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint })
        }
        canvas.save()
        canvas.translate(left + pad, top + pad)
        layout.draw(canvas)
        canvas.restore()
    }
}
