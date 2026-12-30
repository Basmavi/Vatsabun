package com.vatsabun.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Logodaki yeşil -> turuncu geçişinden alınan marka renkleri
val BrandGreen = Color(0xFF18B764)
val BrandGreenDeep = Color(0xFF0E9A52)
val BrandOrange = Color(0xFFFF8A00)
val BrandBrush: Brush get() {
    val a = Repo.accentColor
    if (a == 0) return Brush.horizontalGradient(listOf(BrandGreen, BrandOrange))
    val c = Color(a)
    return Brush.horizontalGradient(listOf(c, Color(c.red * 0.7f, c.green * 0.7f, c.blue * 0.7f, 1f)))
}

val LocalDark = compositionLocalOf { false }

@Composable
fun VatsabunTheme(content: @Composable () -> Unit) {
    val dark = when (Repo.themeMode) {
        1 -> false
        2, 3 -> true
        else -> isSystemInDarkTheme()
    }
    val black = Repo.themeMode == 3
    val scheme = if (dark) {
        darkColorScheme(
            primary = BrandGreen, onPrimary = Color.White,
            secondary = BrandOrange, onSecondary = Color.Black,
            background = if (black) Color.Black else Color(0xFF0B141A), onBackground = Color(0xFFE9EDEF),
            surface = if (black) Color.Black else Color(0xFF111B21), onSurface = Color(0xFFE9EDEF),
            surfaceVariant = Color(0xFF202C33), onSurfaceVariant = Color(0xFF9FB0B8),
            primaryContainer = Color(0xFF005C4B), onPrimaryContainer = Color.White,
            error = Color(0xFFFF6B6B),
        )
    } else {
        lightColorScheme(
            primary = BrandGreenDeep, onPrimary = Color.White,
            secondary = BrandOrange, onSecondary = Color.White,
            background = Color(0xFFFFFFFF), onBackground = Color(0xFF111B21),
            surface = Color(0xFFFFFFFF), onSurface = Color(0xFF111B21),
            surfaceVariant = Color(0xFFF0F2F0), onSurfaceVariant = Color(0xFF5E6B66),
            primaryContainer = Color(0xFFD9FDD3), onPrimaryContainer = Color(0xFF111B21),
            error = Color(0xFFD32F2F),
        )
    }
    CompositionLocalProvider(LocalDark provides dark) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun bubbleOut(): Color = if (Repo.outColor != 0) Color(Repo.outColor) else if (LocalDark.current) Color(0xFF005C4B) else Color(0xFFD9FDD3)

@Composable
fun bubbleIn(): Color = if (Repo.inColor != 0) Color(Repo.inColor) else if (LocalDark.current) Color(0xFF202C33) else Color.White

@Composable
fun chatBackground(): Color =
    if (Repo.bgColor != 0) Color(Repo.bgColor)
    else if (Repo.themeMode == 3) Color.Black
    else if (LocalDark.current) Color(0xFF0B141A) else Color(0xFFEFE7DC)

/** Verilen zemin üzerinde okunur yazı rengi. */
fun readableOn(bg: Color): Color = if (bg.luminance() > 0.5f) Color(0xFF111B21) else Color.White

/** Üstte yeşil->turuncu geçişli, durum çubuğu boşluğu bırakan başlık alanı. */
@Composable
fun GradientBar(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .background(BrandBrush)
            .windowInsetsPadding(WindowInsets.statusBars)
    ) { content() }
}

private val avatarPalette = listOf(
    Color(0xFF18B764), Color(0xFFFF8A00), Color(0xFF3F8EFC), Color(0xFF8E5CF5),
    Color(0xFFE5484D), Color(0xFF12A5A5), Color(0xFFD6409F), Color(0xFF6B7A00),
)

@Composable
fun Avatar(name: String, size: Dp = 48.dp, group: Boolean = false, photo: String? = null) {
    val idx = (name.hashCode() and 0x7fffffff) % avatarPalette.size
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(avatarPalette[idx]),
        contentAlignment = Alignment.Center,
    ) {
        if (group) Ic(G.GROUP, (size.value * 0.5f).dp, Color.White)
        else Text(
            initial,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.44f).sp,
        )
        if (photo != null) PhotoImage(photo, Modifier.size(size))
    }
}

/** Resmi hesap rozeti (yeşil daire içinde onay işareti). */
@Composable
fun VerifiedBadge(size: Dp = 16.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(BrandGreen), contentAlignment = Alignment.Center) {
        Ic(G.CHECK, size * 0.7f, Color.White)
    }
}

/** Sohbet için resmi hesap var mı (birebirde karşı taraf, grupta herhangi bir üye değil: yalnız birebir). */
fun isOfficialChat(c: Chat): Boolean = !c.isGroup && (Repo.otherMember(c)?.official == true)

@Composable
fun BrandLogo(size: Dp) {
    Image(painter = painterResource(R.drawable.logo), contentDescription = "VatsaBun", modifier = Modifier.size(size))
}

@Composable
fun CountBadge(n: Int) {
    if (n <= 0) return
    Box(
        Modifier
            .clip(CircleShape)
            .background(BrandOrange)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (n > 99) "99+" else n.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
fun InfoRow(title: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 15.sp)
    }
}

@Composable
fun BarRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

// ---------- zaman biçimleri ----------
private val hm = SimpleDateFormat("HH:mm", Locale("tr"))
private val dmy = SimpleDateFormat("dd.MM.yyyy", Locale("tr"))

fun fmtTime(ms: Long): String = hm.format(Date(ms))

fun fmtListTime(ms: Long): String {
    val now = Calendar.getInstance()
    val t = Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = now.get(Calendar.YEAR) == t.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return hm.format(Date(ms))
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = now.get(Calendar.YEAR) == t.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
    return if (yesterday) "Dün" else dmy.format(Date(ms))
}

private val longDay = SimpleDateFormat("d MMMM yyyy", Locale("tr"))

fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}

fun fmtDay(ms: Long): String {
    val now = System.currentTimeMillis()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    return when {
        sameDay(ms, now) -> "Bugün"
        sameDay(ms, yesterday) -> "Dün"
        else -> longDay.format(Date(ms))
    }
}

fun fmtSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format(Locale("tr"), "%.1f KB", b / 1024.0)
    else -> String.format(Locale("tr"), "%.1f MB", b / 1024.0 / 1024.0)
}
