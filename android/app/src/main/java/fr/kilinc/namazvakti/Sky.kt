package fr.kilinc.namazvakti

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation

/** Dessins des widgets : ciel avec la mosquée, et bloc du compte à rebours avec son contour. Couleurs et tracés de hero.js et style.css. */
object Sky {
    const val HALO = 4f    // dp autour du bloc, pour le halo rouge

    val COLORS = mapOf(Level.NORMAL to Color.WHITE, Level.SOON to 0xFFFFB547.toInt(), Level.URGENT to 0xFFFF6B6B.toInt())

    private class Stop(val sun: Double, val top: Int, val bottom: Int)

    private val STOPS = listOf(
        Stop(-1.0, 0xFF081227.toInt(), 0xFF16244A.toInt()), Stop(-0.3, 0xFF0D1A3A.toInt(), 0xFF1F2F5C.toInt()),
        Stop(-0.08, 0xFF2B2A5E.toInt(), 0xFF9B5470.toInt()), Stop(0.05, 0xFF3D5D9C.toInt(), 0xFFF0A46A.toInt()),
        Stop(0.25, 0xFF2F6CB0.toInt(), 0xFF7DB8E4.toInt()), Stop(1.0, 0xFF2A66AD.toInt(), 0xFF6CB0E2.toInt()))

    private fun mix(a: Int, b: Int, t: Double): Int {
        fun c(shift: Int) = ((a shr shift and 255) + ((b shr shift and 255) - (a shr shift and 255)) * t).toInt()
        return Color.rgb(c(16), c(8), c(0))
    }

    fun colors(sun: Double): Pair<Int, Int> {
        val i = STOPS.indexOfFirst { sun <= it.sun }.coerceAtLeast(1)
        val a = STOPS[i - 1]
        val b = STOPS[i]
        val t = ((sun - a.sun) / (b.sun - a.sun)).coerceIn(0.0, 1.0)
        return mix(a.top, b.top, t) to mix(a.bottom, b.bottom, t)
    }

    /** w, h, mosque… en dp ; density : pixels par dp. mosqueX : bord gauche de la mosquée, mosqueY : son pied. */
    fun background(sun: Double, w: Float, h: Float, density: Float, mosqueX: Float, mosqueY: Float, mosqueW: Float): Bitmap {
        val bitmap = createBitmap((w * density).toInt().coerceAtLeast(1), (h * density).toInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        canvas.scale(density, density)
        val (top, bottom) = colors(sun)
        canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP); isDither = true })
        val night = ((-sun - 0.05) / 0.25).coerceIn(0.0, 1.0)
        if (night > 0) {
            var seed = 7L
            fun random() = ((seed * 16807 % 2147483647).also { seed = it }) / 2147483647f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = (night * 170).toInt() }
            repeat((w * h / 1400).toInt()) { canvas.drawCircle(random() * w, random() * h * .7f, if (random() < .15f) 1.1f else .6f, paint) }
        }
        val scale = mosqueW / 118f
        canvas.withTranslation(mosqueX + 59 * scale, mosqueY) {
            scale(scale, scale)
            drawPath(MOSQUE, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mix(top, 0xFF060D20.toInt(), .55); alpha = 160 })
        }
        return bitmap
    }

    private val MOSQUE = Path().apply {
        addRect(-48f, -20f, 48f, 0f, Path.Direction.CW)
        moveTo(-26f, -20f); arcTo(RectF(-26f, -46f, 26f, 6f), 180f, 180f); close()
        addRect(-1.5f, -58f, 1.5f, -46f, Path.Direction.CW)
        for (x in listOf(-54f, 54f)) {
            addRect(x - 4, -62f, x + 4, 0f, Path.Direction.CW)
            moveTo(x - 5, -62f); lineTo(x, -74f); lineTo(x + 5, -62f); close()
        }
        addCircle(0f, -62f, 3.5f, Path.Direction.CW)
    }

    /** Bloc de w × h dp, avec HALO dp de marge autour. Le contour part du haut, au milieu, et avance dans le sens horaire. */
    fun box(state: Now, w: Float, h: Float, density: Float): Bitmap {
        val bitmap = createBitmap(((w + 2 * HALO) * density).toInt().coerceAtLeast(1), ((h + 2 * HALO) * density).toInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        canvas.scale(density, density)
        canvas.translate(HALO, HALO)
        val twilight = state.sun > -.25 && state.sun < .25   // bas du ciel orange : bloc plus sombre pour rester lisible
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.argb(if (twilight) 153 else 107, 6, 14, 34)
        canvas.drawRoundRect(0f, 0f, w, h, 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.argb(36, 255, 255, 255)
        paint.strokeWidth = 1f
        canvas.drawRoundRect(.5f, .5f, w - .5f, h - .5f, 13.5f, 13.5f, paint)

        val i = 1.5f
        val r = 12.5f
        val d = 2 * r
        val path = Path().apply {
            moveTo(w / 2, i)
            lineTo(w - i - r, i); arcTo(RectF(w - i - d, i, w - i, i + d), 270f, 90f)
            lineTo(w - i, h - i - r); arcTo(RectF(w - i - d, h - i - d, w - i, h - i), 0f, 90f)
            lineTo(i + r, h - i); arcTo(RectF(i, h - i - d, i + d, h - i), 90f, 90f)
            lineTo(i, i + r); arcTo(RectF(i, i, i + d, i + d), 180f, 90f)
            close()
        }
        if (state.progress < .005f) return bitmap
        val measure = PathMeasure(path, false)
        val done = Path().also { measure.getSegment(0f, measure.length * state.progress, it, true) }
        paint.strokeWidth = 3f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = COLORS.getValue(state.level)
        if (state.level == Level.URGENT) {
            paint.maskFilter = BlurMaskFilter(3f * density / 2, BlurMaskFilter.Blur.NORMAL)
            paint.alpha = 204
            canvas.drawPath(done, paint)
            paint.maskFilter = null
        }
        paint.alpha = if (state.level == Level.NORMAL) 235 else 255
        canvas.drawPath(done, paint)
        return bitmap
    }
}
