package org.photocleaner.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.photocleaner.app.core.Answers

/** Everything the filter bar can narrow the lists by. */
data class FilterState(
    val kind: String = "all",     // all | image | video | doc
    val minMb: Float = 0f,
    val days: Int = 0,            // 0 = any time
    val folder: String = "",      // "" = every folder
    val minQuality: Float = 0f
) {
    val active: Int
        get() = (if (kind != "all") 1 else 0) + (if (minMb > 0f) 1 else 0) +
            (if (days != 0) 1 else 0) + (if (folder.isNotEmpty()) 1 else 0) +
            (if (minQuality > 0f) 1 else 0)
}

fun FilterState.matches(item: ScanItem, now: Long): Boolean {
    if (kind != "all" && item.kind != kind) return false
    if (minMb > 0f && item.size < (minMb * 1024 * 1024).toLong()) return false
    if (days > 0 && item.modified < now - days * 24L * 3600 * 1000) return false
    if (folder.isNotEmpty() && item.folder != folder) return false
    if (item.kind == "image" && item.quality < minQuality) return false
    return true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(
    state: FilterState,
    folders: List<String>,
    onChange: (FilterState) -> Unit,
    onClose: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(16.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("فلاتر", fontSize = DsType.body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { onChange(FilterState()) }) { Text("مسح الكل") }
            }

            Text("النوع", fontSize = DsType.sm, color = Color.Gray)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("all" to "الكل", "image" to "صور", "video" to "فيديو", "doc" to "مستندات")) { p ->
                    Choice(p.second, state.kind == p.first) { onChange(state.copy(kind = p.first)) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("أقل حجم: ${state.minMb.toInt()} ميجا", fontSize = DsType.sm, color = Color.Gray)
            Slider(
                value = state.minMb, onValueChange = { onChange(state.copy(minMb = it)) },
                valueRange = 0f..100f, steps = 19
            )

            Text("تاريخ التعديل", fontSize = DsType.sm, color = Color.Gray)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(0 to "أي وقت", 7 to "آخر أسبوع", 30 to "آخر شهر", 365 to "آخر سنة")) { p ->
                    Choice(p.second, state.days == p.first) { onChange(state.copy(days = p.first)) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                if (state.minQuality > 0f) "أقل جودة: ${(state.minQuality * 100).toInt()}٪" else "أقل جودة: مش مفعّل",
                fontSize = DsType.sm, color = Color.Gray
            )
            Slider(
                value = state.minQuality, onValueChange = { onChange(state.copy(minQuality = it)) },
                valueRange = 0f..1f, steps = 9
            )

            if (folders.isNotEmpty()) {
                Text("المجلد", fontSize = DsType.sm, color = Color.Gray)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("" to "كل المجلدات") + folders.map { it to it }) { p ->
                        Choice(p.second, state.folder == p.first) { onChange(state.copy(folder = p.first)) }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.active == 0) "إغلاق" else "تطبيق (${state.active} فلتر)")
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Navy else DsColor.brandSoft)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, fontSize = DsType.xs, color = if (selected) Color.White else Navy)
    }
}

/** One line describing what the filter is currently hiding, so a short list never looks like a bug. */
fun filterSummary(state: FilterState, shown: Int, total: Int): String? {
    if (state.active == 0) return null
    val parts = ArrayList<String>()
    if (state.kind != "all") parts.add(
        when (state.kind) {
            "image" -> "صور"
            "video" -> "فيديو"
            else -> "مستندات"
        }
    )
    if (state.minMb > 0f) parts.add("أكبر من ${state.minMb.toInt()} ميجا")
    if (state.days > 0) parts.add("آخر ${state.days} يوم")
    if (state.folder.isNotEmpty()) parts.add("مجلد ${state.folder}")
    if (state.minQuality > 0f) parts.add("جودة ${(state.minQuality * 100).toInt()}٪+")
    return "فلتر: ${parts.joinToString(" • ")} — ظاهر $shown من $total"
}
