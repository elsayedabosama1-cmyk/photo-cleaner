package org.photocleaner.app

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* أسماء قديمة مستخدمة في الشاشات — كلها بتشاور على توكنز DesignSystem.kt */
val Navy = DsColor.brand
val Gold = DsColor.gold
val Danger = DsColor.danger
val Good = DsColor.success

/** Neutral surfaces and one accent. The navy/gold brand stays; the background stops shouting. */
val Bg = DsColor.bg
val CardBg = DsColor.surface
val Muted = DsColor.textMuted
val Line = DsColor.border

/** Rounded, quiet cards instead of bordered boxes. */
val CardShape = RoundedCornerShape(DsRadius.lg)

/** One segment of a small segmented control (صور / فيديو / مستندات). */
@Composable
fun SegChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Navy else DsColor.brandSoft)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) { Text(label, fontSize = DsType.sm, color = if (selected) Color.White else Navy) }
}

fun bytes(ctx: Context, n: Long): String = Formatter.formatShortFileSize(ctx, n)

fun dayTime(ms: Long): String =
    if (ms <= 0) "—" else SimpleDateFormat("d MMM yyyy، h:mm a", Locale("ar")).format(Date(ms))

@Composable
fun Chip(text: String, color: Color, bg: Color = color.copy(alpha = 0.14f)) {
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)
    ) { Text(text, color = color, fontSize = DsType.xs, fontWeight = FontWeight.Bold) }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, accent: Color = Navy) {
    Column(modifier.padding(6.dp)) {
        Text(value, color = accent, fontSize = DsType.body, fontWeight = FontWeight.Bold)
        Text(label, fontSize = DsType.xs, color = Color.Gray)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, fontSize = DsType.body, fontWeight = FontWeight.Bold, modifier = Modifier.padding(14.dp, 10.dp, 14.dp, 4.dp))
}

fun dimsText(w: Int, h: Int) = "${w}×${h}"

fun sizeDiffText(a: Long, b: Long): String {
    if (b <= 0) return "—"
    val pct = ((a - b).toDouble() / b * 100).toInt()
    return if (pct == 0) "نفس الحجم" else if (pct > 0) "+$pct٪" else "$pct٪"
}
