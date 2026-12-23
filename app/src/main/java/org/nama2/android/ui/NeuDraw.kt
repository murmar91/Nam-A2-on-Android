package org.nama2.android.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/*
 * Ombre neumorfiche: due passate di Paint.setShadowLayer (scura in basso a destra, chiara in alto
 * a sinistra). Con minSdk 29 setShadowLayer funziona su qualsiasi disegno accelerato.
 * La sfumatura CSS (blur) è circa 0.8 volte il raggio di Android.
 */

private const val BLUR_SCALE = 0.8f

private fun shadowPaint(fill: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = fill.copy(alpha = 1f).toArgb()
}

/** Ombra "in rilievo" disegnata dietro l'elemento. [fill] dev'essere opaco (colore del corpo). */
@Composable
fun Modifier.neuRaised(radius: Dp, small: Boolean = false, fill: Color = LocalNeu.current.surface): Modifier {
    val t = LocalNeu.current
    val phone = LocalWide.current?.phone == true // telefono in orizzontale: tutto più vicino, ombre più corte
    val off = if (small) (if (phone) 2.dp else 3.dp) else (if (phone) 3.dp else 5.dp)
    val blur = if (small) (if (phone) 5.dp else 7.dp) else (if (phone) 8.dp else 12.dp)
    return this.drawWithCache {
        val offPx = off.toPx()
        val blurPx = blur.toPx() * BLUR_SCALE
        val r = min(radius.toPx(), min(size.width, size.height) / 2f)
        val rect = RectF(0f, 0f, size.width, size.height)
        val paint = shadowPaint(fill)
        val dark = t.raisedDark.toArgb()
        val light = t.raisedLight.toArgb()
        onDrawBehind {
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                paint.setShadowLayer(blurPx, offPx, offPx, dark)
                nc.drawRoundRect(rect, r, r, paint)
                paint.setShadowLayer(blurPx, -offPx, -offPx, light)
                nc.drawRoundRect(rect, r, r, paint)
            }
        }
    }
}

/** Ombra "incavata" (inset) disegnata sopra il contenuto, ritagliata nella forma. */
@Composable
fun Modifier.neuSunken(radius: Dp, small: Boolean = false): Modifier {
    val t = LocalNeu.current
    val off = if (small) 2.dp else 3.dp
    val blur = if (small) 4.dp else 5.dp
    return this.drawWithCache {
        val offPx = off.toPx()
        val blurPx = blur.toPx() * BLUR_SCALE
        val r = min(radius.toPx(), min(size.width, size.height) / 2f)
        val rect = RectF(0f, 0f, size.width, size.height)
        val hole = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        val frame = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            val m = 64f * density
            addRect(-m, -m, size.width + m, size.height + m, Path.Direction.CW)
            addRoundRect(rect, r, r, Path.Direction.CW)
        }
        val paint = shadowPaint(Color.Black)
        val dark = t.sunkenDark.toArgb()
        val light = t.sunkenLight.toArgb()
        onDrawWithContent {
            drawContent()
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                nc.save()
                nc.clipPath(hole)
                paint.setShadowLayer(blurPx, offPx, offPx, dark)
                nc.drawPath(frame, paint)
                paint.setShadowLayer(blurPx, -offPx, -offPx, light)
                nc.drawPath(frame, paint)
                nc.restore()
            }
        }
    }
}

/** Pannello/pulsante in rilievo: ombra + corpo (piatto o con la sfumatura "pad") + bordo luminoso opzionale. */
@Composable
fun Modifier.neuSurface(
    radius: Dp,
    small: Boolean = false,
    pad: Boolean = false,
    border: Boolean = false,
    color: Color? = null,
): Modifier {
    val t = LocalNeu.current
    val shape = RoundedCornerShape(radius)
    val base = color ?: t.surface
    var m = this.neuRaised(radius, small, fill = if (pad) t.padBottom else base)
    m = if (pad) m.background(Brush.linearGradient(listOf(t.padTop, t.padBottom)), shape)
    else m.background(base, shape)
    if (border) m = m.border(1.dp, t.edge, shape)
    return m
}

/** Alone luminoso (LED acceso). */
fun android.graphics.Canvas.glowCircle(cx: Float, cy: Float, r: Float, color: Int, glow: Int, blur: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = color
    p.setShadowLayer(blur, 0f, 0f, glow)
    drawCircle(cx, cy, r, p)
}

/**
 * Trama di fondo delle skin classiche, disegnata una volta in una piastrella e ripetuta:
 * Classic M = grana fine del tolex nero, Classic F = tela a griglia con fili argentati.
 * Nelle altre skin non fa nulla.
 */
@Composable
fun Modifier.skinTexture(): Modifier {
    val skin = LocalNeu.current.skin
    if (!skin.classic) return this
    return this.drawWithCache {
        val d = density
        val tile = ((if (skin == Skin.CLASSIC_M) 4f else 3f) * d).toInt().coerceAtLeast(3)
        val bmp = android.graphics.Bitmap.createBitmap(tile, tile, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val px = d.coerceAtLeast(1f)
        if (skin == Skin.CLASSIC_M) {
            p.color = android.graphics.Color.argb(14, 255, 255, 255)
            c.drawRect(0f, 0f, px, px, p)
            p.color = android.graphics.Color.argb(110, 0, 0, 0)
            c.drawRect(tile / 2f, tile / 2f, tile / 2f + px, tile / 2f + px, p)
        } else {
            p.color = android.graphics.Color.argb(34, 205, 208, 210)
            c.drawRect(0f, 0f, tile.toFloat(), px, p)
            c.drawRect(0f, 0f, px, tile.toFloat(), p)
        }
        val paint = Paint().apply {
            shader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
        }
        onDrawBehind {
            drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint) }
        }
    }
}
