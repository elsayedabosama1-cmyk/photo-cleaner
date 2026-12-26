package org.photocleaner.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.Explain
import org.photocleaner.app.core.Group
import org.photocleaner.app.core.GroupKind

data class UiGroup(val kind: GroupKind, val members: List<ScanItem>, val bestId: Long, val newestId: Long) {
    val bytes: Long get() = members.sumOf { it.size }
    /** The core rule, not a copy of it: the group card, "select all" and the delete path agree. */
    val protectedIds: Set<Long> get() = core.protectedIds
    val core: Group get() = Group(kind, members.map { it.toCore() }, bestId, newestId)
    /** Stable identity of the group while the scan stays the same. */
    val key: String get() = "${kind.name}:$bestId"
}

@Composable
fun GroupCard(
    g: UiGroup,
    selected: Set<Long>,
    excluded: Set<Long>,
    onToggle: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
    onPreview: () -> Unit,
    onOpen: (ScanItem) -> Unit
) {
    val ctx = LocalContext.current
    val title = if (g.kind == GroupKind.DUPLICATE) "نسخة مطابقة بالبايت" else "نسخ من نفس الصورة"
    val tint = if (g.kind == GroupKind.DUPLICATE) Danger else Gold
    val chosen = g.members.count { it.id in selected && it.id !in excluded }
    Card(
        Modifier.fillMaxWidth().padding(6.dp, 5.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = CardBg)
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(title, tint)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (excluded.isEmpty()) "${g.members.size} صور" else "${g.members.size} صور • مستبعد ${excluded.size}",
                    fontSize = 12.sp, color = Color.Gray, modifier = Modifier.weight(1f)
                )
                Text(bytes(ctx, g.bytes), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (m in g.members) {
                    PhotoTile(
                        m = m,
                        sel = m.id in selected && m.id !in excluded,
                        isBest = m.id == g.bestId && g.kind == GroupKind.VERSION,
                        isNewest = m.id == g.newestId,
                        isExcluded = m.id in excluded,
                        // A protected member is not a choice the user can make here. The delete
                        // path refuses it as well; this only stops the box from looking selectable.
                        isProtected = m.id in g.protectedIds,
                        onToggle = { onToggle(m.id) },
                        onOpen = { onOpen(m) }
                    )
                }
            }
            if (g.kind == GroupKind.VERSION) {
                Spacer(Modifier.height(6.dp))
                Text(Explain.whyBest(g.core), fontSize = 11.sp, color = Good)
                Text(
                    "بنحتفظ بالأفضل جودة، وبنحمي كمان الأحدث تعديلًا لو المجموعة فيها ٣ نسخ أو أكتر. الفرق بين النسخ ظاهر تحت كل صورة.",
                    fontSize = 11.sp, color = Color.Gray
                )
            }
            if (g.kind == GroupKind.DUPLICATE) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "دي نفس الملف بالبايت. بنحتفظ بنسخة واحدة (الأحدث) والباقي بيتحذف.",
                    fontSize = 11.sp, color = Good
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSelectAll) { Text("تحديد الكل") }
                TextButton(onClick = onClear) { Text("إلغاء") }
                Spacer(Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPreview, modifier = Modifier.weight(1f)) {
                    Text("معاينة جنب لجنب", fontSize = 12.sp)
                }
                Button(
                    onClick = onDelete,
                    enabled = chosen > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                    modifier = Modifier.weight(1f)
                ) { Text("احذف المحدد ($chosen)", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun PhotoTile(
    m: ScanItem,
    sel: Boolean,
    isBest: Boolean,
    isNewest: Boolean,
    isExcluded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    isProtected: Boolean = false
) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(360, 360), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Column(Modifier.width(136.dp)) {
        Box(
            Modifier
                .height(136.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFFE7ECF5))
                .clickable { onOpen() }
        ) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (isExcluded) Box(Modifier.fillMaxSize().background(Color(0x99FFFFFF)))
            if (sel) Box(Modifier.fillMaxSize().background(Color(0x660E2147)))
            if (!isExcluded && !isProtected) {
                Checkbox(checked = sel, onCheckedChange = { onToggle() }, modifier = Modifier.align(Alignment.TopStart).size(30.dp))
            }
            if (isProtected) {
                Box(Modifier.align(Alignment.TopStart).padding(3.dp)) { Chip("محمي", Good, Color(0xDD000000)) }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(3.dp)) {
                if (isNewest) Chip("آخر تعديل", Gold, Color(0xDD000000))
                if (isBest) Chip("الأفضل", Good, Color(0xDD000000))
                if (isExcluded) Chip("مستبعد", Danger, Color(0xDD000000))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)}", fontSize = 10.sp, color = Navy)
        Text(dayTime(m.modified), fontSize = 9.sp, color = Muted, maxLines = 1)
    }
}

/** Full screen comparison: pinch to zoom, pan, and the exact metadata of the file. */
@Composable
fun CompareDialog(m: ScanItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var scale by remember { mutableStateOf(1f) }
    var offX by remember { mutableStateOf(0f) }
    var offY by remember { mutableStateOf(0f) }
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(1200, 1200), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Dialog(onDismissRequest = onClose) {
        Card {
            Column(Modifier.padding(10.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                if (scale > 1f) {
                                    offX += pan.x
                                    offY += pan.y
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    bmp?.let {
                        Image(
                            it.asImageBitmap(), null,
                            Modifier.fillMaxSize().graphicsLayer(
                                scaleX = scale, scaleY = scale, translationX = offX, translationY = offY
                            ),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(m.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2)
                Text("الأبعاد: ${dimsText(m.w, m.h)}", fontSize = 12.sp)
                Text("الحجم: ${bytes(ctx, m.size)}", fontSize = 12.sp)
                Text("آخر تعديل: ${dayTime(m.modified)}", fontSize = 12.sp)
                Text("تاريخ التصوير: ${dayTime(m.takenAt)}", fontSize = 12.sp)
                Text("الجودة: ${(m.quality * 100).toInt()}٪ (حدّة ${(m.qSharp * 100).toInt()} • إضاءة ${(m.qExposure * 100).toInt()} • دقة ${(m.qResolution * 100).toInt()} • نظافة ${(m.qNoise * 100).toInt()})", fontSize = 11.sp, color = Navy)
                if (m.fileHash != null) Text("SHA-256: ${m.fileHash.take(16)}…", fontSize = 10.sp, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        try {
                            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(m.uri), "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            ctx.startActivity(i)
                        } catch (e: Exception) {
                        }
                    }) { Text("افتح الأصل") }
                    OutlinedButton(onClick = onClose) { Text("إغلاق") }
                }
            }
        }
    }
}

/**
 * The side-by-side view of one group: every member in a box of the same size, its quality score and
 * what makes the chosen one better, and a switch to drop any member from the group before approving.
 */
@Composable
fun SideBySideDialog(
    g: UiGroup,
    excluded: Set<Long>,
    onToggleExclude: (Long) -> Unit,
    onDelete: (List<ScanItem>) -> Unit,
    onOpen: (ScanItem) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val best = g.members.firstOrNull { it.id == g.bestId }
    val deletable = g.members.filter { it.id !in excluded && it.id !in g.protectedIds }
    Dialog(onDismissRequest = onClose) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip(
                        if (g.kind == GroupKind.DUPLICATE) "نسخة مطابقة بالبايت" else "نسخ من نفس الصورة",
                        if (g.kind == GroupKind.DUPLICATE) Danger else Gold
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("${g.members.size} صور", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                    Text(bytes(ctx, g.bytes), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Text(Explain.whyBest(g.core), fontSize = 11.sp, color = Good)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (m in g.members) {
                        SideBySideTile(
                            m = m,
                            best = best,
                            g = g,
                            isExcluded = m.id in excluded,
                            onToggleExclude = { onToggleExclude(m.id) },
                            onOpen = { onOpen(m) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "المستبعد: ${excluded.size} • هيتحذف: ${deletable.size} من ${g.members.size}",
                    fontSize = 11.sp, color = Color.DarkGray
                )
                Text(
                    "بنحتفظ بنسخة واحدة على الأقل من كل مجموعة. أي صورة تستبعدها مش هتتحذف ومش هتدخل الحساب.",
                    fontSize = 10.sp, color = Color.Gray
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("إلغاء") }
                    Button(
                        onClick = { onDelete(deletable) },
                        enabled = deletable.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = Danger),
                        modifier = Modifier.weight(1f)
                    ) { Text("وافق واحذف (${deletable.size})") }
                }
            }
        }
    }
}

@Composable
private fun SideBySideTile(
    m: ScanItem,
    best: ScanItem?,
    g: UiGroup,
    isExcluded: Boolean,
    onToggleExclude: () -> Unit,
    onOpen: () -> Unit
) {
    val ctx = LocalContext.current
    val isBest = m.id == g.bestId
    val isNewest = m.id == g.newestId
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(400, 400), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Column(Modifier.width(160.dp)) {
        Box(
            Modifier
                .height(160.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFE7ECF5))
                .border(if (isBest) 2.dp else 1.dp, if (isBest) Good else Color(0xFFD5DCE8), RoundedCornerShape(8.dp))
                .clickable { onOpen() },
            contentAlignment = Alignment.Center
        ) {
            bmp?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(2.dp), contentScale = ContentScale.Fit)
            }
            if (isExcluded) Box(Modifier.fillMaxSize().background(Color(0x99FFFFFF)))
            Column(Modifier.align(Alignment.TopStart).padding(3.dp)) {
                if (isBest) Chip("الأفضل", Good, Color(0xDD000000))
                if (isNewest && !isBest) Chip("آخر تعديل", Gold, Color(0xDD000000))
                if (isExcluded) Chip("مستبعد", Danger, Color(0xDD000000))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("جودة ${(m.quality * 100).toInt()}٪", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy)
        Text("حدّة ${(m.qSharp * 100).toInt()} • إضاءة ${(m.qExposure * 100).toInt()}", fontSize = 9.sp, color = Color.DarkGray)
        Text("دقة ${(m.qResolution * 100).toInt()} • نظافة ${(m.qNoise * 100).toInt()}", fontSize = 9.sp, color = Color.DarkGray)
        Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)}", fontSize = 9.sp, color = Color.Gray)
        Text("تصوير ${dayTime(m.takenAt)}", fontSize = 9.sp, color = Color.Gray, maxLines = 1)
        Text(
            if (isBest) Explain.versionNote(g.kind, isNewest, true)
            else if (best != null) "أقل ${((best.quality - m.quality) * 100).toInt().coerceAtLeast(0)}٪ جودة من الأفضل"
            else Explain.versionNote(g.kind, isNewest, false),
            fontSize = 9.sp, color = if (isBest) Good else Color.DarkGray
        )
        TextButton(onClick = onToggleExclude, contentPadding = PaddingValues(2.dp)) {
            Text(if (isExcluded) "رجّعه للمجموعة" else "استبعده", fontSize = 10.sp)
        }
    }
}
package org.photocleaner.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.Explain
import org.photocleaner.app.core.Group
import org.photocleaner.app.core.GroupKind

data class UiGroup(val kind: GroupKind, val members: List<ScanItem>, val bestId: Long, val newestId: Long) {
    val bytes: Long get() = members.sumOf { it.size }
    val protectedIds: Set<Long> get() = setOf(bestId, newestId)
    val core: Group get() = Group(kind, members.map { it.toCore() }, bestId, newestId)
    /** Stable identity of the group while the scan stays the same. */
    val key: String get() = "${kind.name}:$bestId"
}

@Composable
fun GroupCard(
    g: UiGroup,
    selected: Set<Long>,
    excluded: Set<Long>,
    onToggle: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
    onPreview: () -> Unit,
    onOpen: (ScanItem) -> Unit
) {
    val ctx = LocalContext.current
    val title = if (g.kind == GroupKind.DUPLICATE) "نسخة مطابقة بالبايت" else "نسخ من نفس الصورة"
    val tint = if (g.kind == GroupKind.DUPLICATE) Danger else Gold
    val chosen = g.members.count { it.id in selected && it.id !in excluded }
    Card(Modifier.fillMaxWidth().padding(10.dp, 6.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(title, tint)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (excluded.isEmpty()) "${g.members.size} صور" else "${g.members.size} صور • مستبعد ${excluded.size}",
                    fontSize = 12.sp, color = Color.Gray, modifier = Modifier.weight(1f)
                )
                Text(bytes(ctx, g.bytes), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (m in g.members) {
                    PhotoTile(
                        m = m,
                        sel = m.id in selected && m.id !in excluded,
                        isBest = m.id == g.bestId,
                        isNewest = m.id == g.newestId,
                        isExcluded = m.id in excluded,
                        // A protected member is not a choice the user can make here. The delete
                        // path refuses it as well; this only stops the box from looking selectable.
                        isProtected = m.id in g.protectedIds,
                        onToggle = { onToggle(m.id) },
                        onOpen = { onOpen(m) }
                    )
                }
            }
            if (g.kind == GroupKind.VERSION) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "الأحدث تعديلًا محمي ومش بيتحدد. الفرق بين النسخ ظاهر تحت كل صورة.",
                    fontSize = 11.sp, color = Color.Gray
                )
            }
            if (g.kind == GroupKind.DUPLICATE) {
                Spacer(Modifier.height(6.dp))
                Text(Explain.whyBest(g.core), fontSize = 11.sp, color = Good)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSelectAll) { Text("تحديد الكل") }
                TextButton(onClick = onClear) { Text("إلغاء") }
                Spacer(Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPreview, modifier = Modifier.weight(1f)) {
                    Text("معاينة جنب لجنب", fontSize = 12.sp)
                }
                Button(
                    onClick = onDelete,
                    enabled = chosen > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                    modifier = Modifier.weight(1f)
                ) { Text("احذف المحدد ($chosen)", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun PhotoTile(
    m: ScanItem,
    sel: Boolean,
    isBest: Boolean,
    isNewest: Boolean,
    isExcluded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    isProtected: Boolean = false
) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(360, 360), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Column(Modifier.width(132.dp)) {
        Box(
            Modifier
                .height(132.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFE7ECF5))
                .clickable { onOpen() }
        ) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (isExcluded) Box(Modifier.fillMaxSize().background(Color(0x99FFFFFF)))
            if (sel) Box(Modifier.fillMaxSize().background(Color(0x660E2147)))
            if (!isExcluded && !isProtected) {
                Checkbox(checked = sel, onCheckedChange = { onToggle() }, modifier = Modifier.align(Alignment.TopStart).size(30.dp))
            }
            if (isProtected) {
                Box(Modifier.align(Alignment.TopStart).padding(3.dp)) { Chip("محمي", Good, Color(0xDD000000)) }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(3.dp)) {
                if (isNewest) Chip("آخر تعديل", Gold, Color(0xDD000000))
                if (isBest) Chip("الأفضل", Good, Color(0xDD000000))
                if (isExcluded) Chip("مستبعد", Danger, Color(0xDD000000))
            }
        }
        Spacer(Modifier.height(3.dp))
        Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)}", fontSize = 10.sp, color = Color.DarkGray)
        Text("جودة ${(m.quality * 100).toInt()}٪", fontSize = 10.sp, color = Navy)
        Text(dayTime(m.modified), fontSize = 9.sp, color = Color.Gray, maxLines = 1)
    }
}

/** Full screen comparison: pinch to zoom, pan, and the exact metadata of the file. */
@Composable
fun CompareDialog(m: ScanItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var scale by remember { mutableStateOf(1f) }
    var offX by remember { mutableStateOf(0f) }
    var offY by remember { mutableStateOf(0f) }
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(1200, 1200), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Dialog(onDismissRequest = onClose) {
        Card {
            Column(Modifier.padding(10.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                if (scale > 1f) {
                                    offX += pan.x
                                    offY += pan.y
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    bmp?.let {
                        Image(
                            it.asImageBitmap(), null,
                            Modifier.fillMaxSize().graphicsLayer(
                                scaleX = scale, scaleY = scale, translationX = offX, translationY = offY
                            ),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(m.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2)
                Text("الأبعاد: ${dimsText(m.w, m.h)}", fontSize = 12.sp)
                Text("الحجم: ${bytes(ctx, m.size)}", fontSize = 12.sp)
                Text("آخر تعديل: ${dayTime(m.modified)}", fontSize = 12.sp)
                Text("تاريخ التصوير: ${dayTime(m.takenAt)}", fontSize = 12.sp)
                Text("الجودة: ${(m.quality * 100).toInt()}٪ (حدّة ${(m.qSharp * 100).toInt()} • إضاءة ${(m.qExposure * 100).toInt()} • دقة ${(m.qResolution * 100).toInt()} • نظافة ${(m.qNoise * 100).toInt()})", fontSize = 11.sp, color = Navy)
                if (m.fileHash != null) Text("SHA-256: ${m.fileHash.take(16)}…", fontSize = 10.sp, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        try {
                            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(m.uri), "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            ctx.startActivity(i)
                        } catch (e: Exception) {
                        }
                    }) { Text("افتح الأصل") }
                    OutlinedButton(onClick = onClose) { Text("إغلاق") }
                }
            }
        }
    }
}

/**
 * The side-by-side view of one group: every member in a box of the same size, its quality score and
 * what makes the chosen one better, and a switch to drop any member from the group before approving.
 */
@Composable
fun SideBySideDialog(
    g: UiGroup,
    excluded: Set<Long>,
    onToggleExclude: (Long) -> Unit,
    onDelete: (List<ScanItem>) -> Unit,
    onOpen: (ScanItem) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val best = g.members.firstOrNull { it.id == g.bestId }
    val deletable = g.members.filter { it.id !in excluded && it.id !in g.protectedIds }
    Dialog(onDismissRequest = onClose) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip(
                        if (g.kind == GroupKind.DUPLICATE) "نسخة مطابقة بالبايت" else "نسخ من نفس الصورة",
                        if (g.kind == GroupKind.DUPLICATE) Danger else Gold
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("${g.members.size} صور", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                    Text(bytes(ctx, g.bytes), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Text(Explain.whyBest(g.core), fontSize = 11.sp, color = Good)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (m in g.members) {
                        SideBySideTile(
                            m = m,
                            best = best,
                            g = g,
                            isExcluded = m.id in excluded,
                            onToggleExclude = { onToggleExclude(m.id) },
                            onOpen = { onOpen(m) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "المستبعد: ${excluded.size} • هيتحذف: ${deletable.size} من ${g.members.size}",
                    fontSize = 11.sp, color = Color.DarkGray
                )
                Text(
                    "الأفضل وآخر تعديل محميين. أي صورة تستبعدها مش هتتحذف ومش هتدخل الحساب.",
                    fontSize = 10.sp, color = Color.Gray
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("إلغاء") }
                    Button(
                        onClick = { onDelete(deletable) },
                        enabled = deletable.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = Danger),
                        modifier = Modifier.weight(1f)
                    ) { Text("وافق واحذف (${deletable.size})") }
                }
            }
        }
    }
}

@Composable
private fun SideBySideTile(
    m: ScanItem,
    best: ScanItem?,
    g: UiGroup,
    isExcluded: Boolean,
    onToggleExclude: () -> Unit,
    onOpen: () -> Unit
) {
    val ctx = LocalContext.current
    val isBest = m.id == g.bestId
    val isNewest = m.id == g.newestId
    val bmp by produceState<Bitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(Uri.parse(m.uri), Size(400, 400), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Column(Modifier.width(160.dp)) {
        Box(
            Modifier
                .height(160.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFE7ECF5))
                .border(if (isBest) 2.dp else 1.dp, if (isBest) Good else Color(0xFFD5DCE8), RoundedCornerShape(8.dp))
                .clickable { onOpen() },
            contentAlignment = Alignment.Center
        ) {
            bmp?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(2.dp), contentScale = ContentScale.Fit)
            }
            if (isExcluded) Box(Modifier.fillMaxSize().background(Color(0x99FFFFFF)))
            Column(Modifier.align(Alignment.TopStart).padding(3.dp)) {
                if (isBest) Chip("الأفضل", Good, Color(0xDD000000))
                if (isNewest && !isBest) Chip("آخر تعديل", Gold, Color(0xDD000000))
                if (isExcluded) Chip("مستبعد", Danger, Color(0xDD000000))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("جودة ${(m.quality * 100).toInt()}٪", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Navy)
        Text("حدّة ${(m.qSharp * 100).toInt()} • إضاءة ${(m.qExposure * 100).toInt()}", fontSize = 9.sp, color = Color.DarkGray)
        Text("دقة ${(m.qResolution * 100).toInt()} • نظافة ${(m.qNoise * 100).toInt()}", fontSize = 9.sp, color = Color.DarkGray)
        Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)}", fontSize = 9.sp, color = Color.Gray)
        Text("تصوير ${dayTime(m.takenAt)}", fontSize = 9.sp, color = Color.Gray, maxLines = 1)
        Text(
            if (isBest) Explain.versionNote(g.kind, isNewest, true)
            else if (best != null) "أقل ${((best.quality - m.quality) * 100).toInt().coerceAtLeast(0)}٪ جودة من الأفضل"
            else Explain.versionNote(g.kind, isNewest, false),
            fontSize = 9.sp, color = if (isBest) Good else Color.DarkGray
        )
        TextButton(onClick = onToggleExclude, contentPadding = PaddingValues(2.dp)) {
            Text(if (isExcluded) "رجّعه للمجموعة" else "استبعده", fontSize = 10.sp)
        }
    }
}
