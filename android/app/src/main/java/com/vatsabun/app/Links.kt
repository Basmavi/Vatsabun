package com.vatsabun.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit

/** Metindeki linkleri bulur. Aynı kural iOS tarafında da var (Links.swift). */
object Links {
    data class Link(val start: Int, val end: Int, val url: String)

    private val RX = Regex(
        """(?<![@\p{L}\p{N}_.\-/])(?:(?:https?://|www\.)[^\s<>"']+|(?:[a-z0-9-]+\.)+(?:com|net|org|io|app|dev|co|me|tr|edu|gov|info|xyz|gg|tv|ai)(?![@\p{L}\p{N}_\-])(?:[/?#:][^\s<>"']*)?)""",
        RegexOption.IGNORE_CASE,
    )

    fun find(text: String): List<Link> = RX.findAll(text).mapNotNull { m ->
        var s = m.value
        // cümle sonundaki noktalama linke dahil değil
        while (s.isNotEmpty()) {
            val c = s.last()
            val extra = c in ".,;:!?…*" ||
                (c == ')' && s.count { it == '(' } < s.count { it == ')' }) ||
                (c == ']' && s.count { it == '[' } < s.count { it == ']' })
            if (!extra) break
            s = s.dropLast(1)
        }
        if (s.isEmpty() || s.endsWith("://") || s.equals("www", true)) return@mapNotNull null
        val url = if (s.startsWith("http://", true) || s.startsWith("https://", true)) s else "https://$s"
        Link(m.range.first, m.range.first + s.length, url)
    }.toList()

    fun open(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Repo.notice = "Link açılamadı."
        }
    }
}

/** Linkleri altı çizili ve dokunulabilir gösteren metin; uzun basma balon menüsünü açar. */
@Composable
fun LinkText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    onLong: (() -> Unit)? = null,
) {
    val links = remember(text) { Links.find(text) }
    if (links.isEmpty()) {
        Text(text, modifier = modifier, color = color, fontSize = fontSize)
        return
    }
    val ctx = LocalContext.current
    val long by rememberUpdatedState(onLong)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val shown = remember(text) {
        buildAnnotatedString {
            append(text)
            for (l in links) addStyle(SpanStyle(textDecoration = TextDecoration.Underline), l.start, l.end)
        }
    }
    Text(
        shown,
        color = color,
        fontSize = fontSize,
        onTextLayout = { layout = it },
        modifier = modifier.pointerInput(text) {
            detectTapGestures(
                onLongPress = { long?.invoke() },
                onTap = { p ->
                    val r = layout ?: return@detectTapGestures
                    val i = r.getOffsetForPosition(p)
                    val hit = links.firstOrNull { l ->
                        (i - 1..i).any { it >= l.start && it < l.end && r.getBoundingBox(it).contains(p) }
                    }
                    if (hit != null) Links.open(ctx, hit.url)
                },
            )
        },
    )
}
