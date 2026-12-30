package com.vatsabun.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Uygulamanın tek renkli kontur ikonları (açık temada siyah, koyu temada beyaz; renk dışarıdan verilebilir). */
enum class G {
    CLOSE, CHECK, CHECK2, CLOCK, PIN, LOCK, EDIT, REPLY, TRASH, CLIP, MIC, IMAGE, VIDEO, MUSIC, DOC,
    COPY, BLOCK, PLAY, PAUSE, WARN, CHAT, GROUP, INFO, UP, REC, PHONE, PHONE_OFF, CAMERA, CAMERA_OFF,
    SPEAKER, EAR, BLUETOOTH, HEADSET, SCREEN, MIC_OFF, FLIP, STATUS, COMMUNITY, PLUS, POLL, STAR, STAR_ON, QR, LOC, DOWNLOAD,
}

@Composable
fun Ic(ic: G, size: Dp = 22.dp, tint: Color = LocalContentColor.current, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawIc(ic, tint) }
}

private fun DrawScope.drawIc(ic: G, c: Color) {
    val s = size.width / 24f
    val stroke = Stroke(width = 1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * s, y * s)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(c, o(x1, y1), o(x2, y2), strokeWidth = 1.8f * s, cap = StrokeCap.Round)
    fun poly(vararg v: Float, close: Boolean = false, fill: Boolean = false) {
        val p = Path()
        p.moveTo(v[0] * s, v[1] * s)
        var i = 2
        while (i < v.size) { p.lineTo(v[i] * s, v[i + 1] * s); i += 2 }
        if (close) p.close()
        drawPath(p, c, style = if (fill) Fill else stroke)
    }
    fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) =
        drawCircle(c, r * s, o(cx, cy), style = if (fill) Fill else stroke)
    fun rrect(l: Float, t: Float, w: Float, h: Float, r: Float, fill: Boolean = false) {
        val p = Path()
        p.addRoundRect(RoundRect(Rect(Offset(l * s, t * s), Size(w * s, h * s)), CornerRadius(r * s, r * s)))
        drawPath(p, c, style = if (fill) Fill else stroke)
    }
    fun path(fill: Boolean = false, build: Path.(Float) -> Unit) {
        val p = Path(); p.build(s)
        drawPath(p, c, style = if (fill) Fill else stroke)
    }

    when (ic) {
        G.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        G.CHECK -> poly(5f, 12.5f, 10f, 17.5f, 19f, 7f)
        G.CHECK2 -> { poly(2.5f, 12.5f, 7f, 17f, 15.5f, 7.5f); poly(11f, 14f, 13f, 16.5f, 21.5f, 7.5f) }
        G.CLOCK -> { circle(12f, 12f, 8.5f); poly(12f, 7f, 12f, 12f, 15.5f, 14f) }
        G.PIN -> { poly(8f, 3f, 16f, 3f, 14.5f, 10f, 18f, 13f, 6f, 13f, 9.5f, 10f, close = true); line(12f, 13f, 12f, 21f) }
        G.LOCK -> {
            rrect(5f, 11f, 14f, 10f, 2f)
            path { k -> moveTo(8f * k, 11f * k); lineTo(8f * k, 8f * k); arcTo(Rect(8f * k, 4f * k, 16f * k, 12f * k), 180f, 180f, false); lineTo(16f * k, 11f * k) }
        }
        G.EDIT -> { poly(4f, 20f, 4f, 16f, 15f, 5f, 19f, 9f, 8f, 20f, close = true); line(13f, 7f, 17f, 11f) }
        G.REPLY -> {
            poly(10f, 6f, 4f, 12f, 10f, 18f)
            path { k -> moveTo(4f * k, 12f * k); lineTo(14f * k, 12f * k); cubicTo(19f * k, 12f * k, 20f * k, 15f * k, 20f * k, 19f * k) }
        }
        G.TRASH -> {
            line(4f, 7f, 20f, 7f)
            poly(6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
            poly(9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
            line(10f, 11f, 10f, 16f); line(14f, 11f, 14f, 16f)
        }
        G.CLIP -> path { k ->
            moveTo(17f * k, 10f * k); lineTo(10.5f * k, 16.5f * k)
            cubicTo(8.5f * k, 18.5f * k, 5.5f * k, 15.5f * k, 7.5f * k, 13.5f * k)
            lineTo(14.5f * k, 6.5f * k)
            cubicTo(17f * k, 4f * k, 20.5f * k, 7.5f * k, 18f * k, 10f * k)
            lineTo(11.5f * k, 16.5f * k)
        }
        G.MIC -> {
            rrect(9f, 3f, 6f, 11f, 3f)
            path { k -> moveTo(5f * k, 11f * k); cubicTo(5f * k, 18f * k, 19f * k, 18f * k, 19f * k, 11f * k) }
            line(12f, 17.5f, 12f, 21f); line(9f, 21f, 15f, 21f)
        }
        G.MIC_OFF -> {
            rrect(9f, 3f, 6f, 11f, 3f)
            path { k -> moveTo(5f * k, 11f * k); cubicTo(5f * k, 18f * k, 19f * k, 18f * k, 19f * k, 11f * k) }
            line(12f, 17.5f, 12f, 21f); line(4f, 4f, 20f, 20f)
        }
        G.IMAGE -> { rrect(3f, 4f, 18f, 16f, 2f); circle(8.5f, 9.5f, 1.5f); poly(3.5f, 18f, 9f, 13f, 13f, 17f, 16f, 14f, 20.5f, 18f) }
        G.VIDEO -> { rrect(3f, 6f, 13f, 12f, 2f); poly(16f, 10f, 21f, 7f, 21f, 17f, 16f, 14f, close = true) }
        G.MUSIC -> { poly(9f, 18f, 9f, 5f, 19f, 3f, 19f, 16f); circle(6.5f, 18f, 2.5f); circle(16.5f, 16f, 2.5f) }
        G.DOC -> { poly(6f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 6f, 21f, close = true); poly(14f, 3f, 14f, 8f, 19f, 8f); line(9f, 13f, 16f, 13f); line(9f, 17f, 16f, 17f) }
        G.COPY -> { rrect(9f, 9f, 11f, 12f, 2f); poly(15f, 9f, 15f, 4f, 4f, 4f, 4f, 15f, 9f, 15f) }
        G.BLOCK -> { circle(12f, 12f, 8.5f); line(6f, 6f, 18f, 18f) }
        G.PLAY -> poly(8f, 5f, 19f, 12f, 8f, 19f, close = true, fill = true)
        G.PAUSE -> { rrect(6.5f, 5f, 3.5f, 14f, 1f, fill = true); rrect(14f, 5f, 3.5f, 14f, 1f, fill = true) }
        G.WARN -> { poly(12f, 3f, 22f, 20f, 2f, 20f, close = true); line(12f, 9f, 12f, 14f); circle(12f, 17f, 0.6f, fill = true) }
        G.CHAT -> { rrect(3f, 4f, 18f, 13f, 3.5f); poly(8f, 17f, 8f, 21f, 12.5f, 17f) }
        G.GROUP -> {
            circle(9f, 8f, 3f)
            path { k -> moveTo(3f * k, 20f * k); cubicTo(3f * k, 12.5f * k, 15f * k, 12.5f * k, 15f * k, 20f * k) }
            circle(17f, 9f, 2.5f)
            path { k -> moveTo(17f * k, 14f * k); cubicTo(21f * k, 14f * k, 22f * k, 17f * k, 22f * k, 19f * k) }
        }
        G.INFO -> { circle(12f, 12f, 9f); circle(12f, 7.8f, 0.6f, fill = true); line(12f, 11f, 12f, 17f) }
        G.DOWNLOAD -> { line(12f, 4f, 12f, 15f); poly(6.5f, 10f, 12f, 15.5f, 17.5f, 10f); line(5f, 20f, 19f, 20f) }
        G.UP -> { line(12f, 19f, 12f, 5f); poly(6f, 11f, 12f, 5f, 18f, 11f) }
        G.REC -> circle(12f, 12f, 6f, fill = true)
        G.STATUS -> { circle(12f, 12f, 9f); circle(12f, 12f, 4.5f, fill = true) }
        G.POLL -> { line(5f, 6f, 17f, 6f); line(5f, 12f, 20f, 12f); line(5f, 18f, 11f, 18f) }
        G.STAR -> poly(12f, 3f, 14.8f, 9f, 21f, 9.6f, 16.3f, 13.8f, 17.8f, 20f, 12f, 16.8f, 6.2f, 20f, 7.7f, 13.8f, 3f, 9.6f, 9.2f, 9f, close = true)
        G.STAR_ON -> poly(12f, 3f, 14.8f, 9f, 21f, 9.6f, 16.3f, 13.8f, 17.8f, 20f, 12f, 16.8f, 6.2f, 20f, 7.7f, 13.8f, 3f, 9.6f, 9.2f, 9f, close = true, fill = true)
        G.QR -> { rrect(4f, 4f, 6f, 6f, 1f); rrect(14f, 4f, 6f, 6f, 1f); rrect(4f, 14f, 6f, 6f, 1f); rrect(14f, 14f, 2.5f, 2.5f, 0.5f, fill = true); rrect(17.5f, 17.5f, 2.5f, 2.5f, 0.5f, fill = true) }
        G.LOC -> { poly(12f, 21f, 5.5f, 12f, 7f, 6f, 12f, 3f, 17f, 6f, 18.5f, 12f, close = true); circle(12f, 10f, 2.5f) }
        G.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
        G.COMMUNITY -> {
            circle(12f, 7f, 2.6f); circle(5.5f, 10f, 2.2f); circle(18.5f, 10f, 2.2f)
            path { k -> moveTo(7f * k, 20f * k); cubicTo(7f * k, 13f * k, 17f * k, 13f * k, 17f * k, 20f * k) }
            path { k -> moveTo(2f * k, 18f * k); cubicTo(2f * k, 14f * k, 5f * k, 13.5f * k, 6.5f * k, 14f * k) }
            path { k -> moveTo(22f * k, 18f * k); cubicTo(22f * k, 14f * k, 19f * k, 13.5f * k, 17.5f * k, 14f * k) }
        }
        G.PHONE -> path { k ->
            moveTo(6.5f * k, 3.5f * k); lineTo(9.5f * k, 3.5f * k); lineTo(11f * k, 8f * k); lineTo(9f * k, 9.5f * k)
            cubicTo(10f * k, 12f * k, 12f * k, 14f * k, 14.5f * k, 15f * k); lineTo(16f * k, 13f * k)
            lineTo(20.5f * k, 14.5f * k); lineTo(20.5f * k, 17.5f * k)
            cubicTo(20.5f * k, 19f * k, 19f * k, 20.5f * k, 17.5f * k, 20.5f * k)
            cubicTo(10f * k, 20f * k, 4f * k, 14f * k, 3.5f * k, 6.5f * k)
            cubicTo(3.5f * k, 5f * k, 5f * k, 3.5f * k, 6.5f * k, 3.5f * k)
        }
        G.PHONE_OFF -> {
            path { k ->
                moveTo(2f * k, 14f * k); cubicTo(8f * k, 9f * k, 16f * k, 9f * k, 22f * k, 14f * k)
                lineTo(21f * k, 17.5f * k); lineTo(17f * k, 16.5f * k); lineTo(16.5f * k, 13.5f * k)
                cubicTo(14f * k, 12.5f * k, 10f * k, 12.5f * k, 7.5f * k, 13.5f * k); lineTo(7f * k, 16.5f * k)
                lineTo(3f * k, 17.5f * k); close()
            }
        }
        G.CAMERA -> { rrect(3f, 6f, 13f, 12f, 2f); poly(16f, 10f, 21f, 7f, 21f, 17f, 16f, 14f, close = true) }
        G.CAMERA_OFF -> { rrect(3f, 6f, 13f, 12f, 2f); poly(16f, 10f, 21f, 7f, 21f, 17f, 16f, 14f, close = true); line(3f, 3f, 21f, 21f) }
        G.SPEAKER -> {
            poly(4f, 9.5f, 8f, 9.5f, 13f, 5f, 13f, 19f, 8f, 14.5f, 4f, 14.5f, close = true)
            path { k -> moveTo(16f * k, 9f * k); cubicTo(18f * k, 11f * k, 18f * k, 13f * k, 16f * k, 15f * k) }
            path { k -> moveTo(18.5f * k, 6.5f * k); cubicTo(22f * k, 10f * k, 22f * k, 14f * k, 18.5f * k, 17.5f * k) }
        }
        G.EAR -> { rrect(8f, 2.5f, 8f, 19f, 3.5f); line(10.5f, 5.5f, 13.5f, 5.5f); circle(12f, 18.5f, 0.6f, fill = true) }
        G.BLUETOOTH -> poly(7f, 8f, 17f, 16f, 12f, 20f, 12f, 4f, 17f, 8f, 7f, 16f)
        G.HEADSET -> {
            path { k -> moveTo(4f * k, 15f * k); lineTo(4f * k, 12f * k); cubicTo(4f * k, 2f * k, 20f * k, 2f * k, 20f * k, 12f * k); lineTo(20f * k, 15f * k) }
            rrect(3f, 13f, 4f, 7f, 1.5f); rrect(17f, 13f, 4f, 7f, 1.5f)
        }
        G.SCREEN -> { rrect(3f, 4f, 18f, 12f, 2f); line(8f, 20f, 16f, 20f); line(12f, 16f, 12f, 20f); poly(9f, 11f, 12f, 8f, 15f, 11f) }
        G.FLIP -> {
            path { k -> moveTo(4f * k, 12f * k); cubicTo(4f * k, 7f * k, 8f * k, 4f * k, 13f * k, 4f * k); lineTo(18f * k, 4f * k) }
            poly(15f, 1.5f, 18f, 4f, 15f, 6.5f)
            path { k -> moveTo(20f * k, 12f * k); cubicTo(20f * k, 17f * k, 16f * k, 20f * k, 11f * k, 20f * k); lineTo(6f * k, 20f * k) }
            poly(9f, 17.5f, 6f, 20f, 9f, 22.5f)
        }
    }
}
