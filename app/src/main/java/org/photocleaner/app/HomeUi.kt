package org.photocleaner.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The first screen: what is on the device, and the way into every section.
 * No welcome screen and no gate — the dashboard is the app.
 */
@Composable
fun HomeScreen(
    items: List<ScanItem>,
    groups: List<UiGroup>,
    trash: List<TrashRow>,
    scanning: Boolean,
    prog: Float,
    trashedTotal: Long,
    purgedTotal: Long,
    quick: QuickStats?,
    partialAccess: Boolean,
    onScanImages: () -> Unit,
    onScanVideo: () -> Unit,
    onPickDocs: () -> Unit,
    onOpen: (String) -> Unit
) {
    val ctx = LocalContext.current
    val images = items.filter { it.kind == "image" }
    val videos = items.filter { it.kind == "video" }
    val docs = items.filter { it.kind == "doc" }
    val dupGroups = groups.filter { it.kind == org.photocleaner.app.core.GroupKind.DUPLICATE }
    val verGroups = groups.filter { it.kind == org.photocleaner.app.core.GroupKind.VERSION }
    val trashActive = trash.filter { !it.restored }
    // What a review of every group would actually free: everything except each group's keeper.
    val savings = groups.sumOf { g -> g.members.filter { it.id !in g.protectedIds }.sumOf { it.size } }

    LazyColumn(Modifier.fillMaxSize().background(Bg).padding(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Navy)) {
                Column(Modifier.padding(14.dp)) {
                    Text("تقدر توفر", fontSize = 12.sp, color = Color(0xFFBFD0EA))
                    Text(
                        Answers2.size(ctx, savings),
                        fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Gold, maxLines = 1
                    )
                    Text(
                        if (groups.isEmpty())
                            "لسه مفيش فحص — ابدأ «فحص الصور» والرقم ده هو اللي هتقدر توفره"
                        else "من ${groups.size} مجموعة مكرر ونسخ، من غير ما تلمس النسخة اللي بنحتفظ بيها",
                        fontSize = 11.sp, color = Color(0xFFBFD0EA)
                    )
                    if (purgedTotal > 0 || trashedTotal > 0) {
                        Spacer(Modifier.height(8.dp))
                        if (purgedTotal > 0) Text(
                            "فضّيت نهائي: ${Answers2.size(ctx, purgedTotal)}",
                            fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold
                        )
                        if (trashedTotal > 0) Text(
                            "في سلة المعرض (لسه على الجهاز لحد ما تفضّيها): ${Answers2.size(ctx, trashedTotal)}",
                            fontSize = 11.sp, color = Color(0xFFBFD0EA)
                        )
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F3EC))) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Good)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "الحماية مفعّلة — لا حذف تلقائي، كل عملية حذف تحتاج موافقتك الصريحة",
                        fontSize = 11.sp, color = Good, fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        if (partialAccess) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF4E0))) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "أندرويد مديك جزء من صورك بس",
                            fontSize = 12.sp, color = Color(0xFF8A5A00), fontWeight = FontWeight.Bold
                        )
                        Text(
                            "الفحص شغال على الصور اللي اخترتها، مش على المكتبة كلها. اضغط «فحص الصور» " +
                                "واختار «السماح بالكل» عشان تشوف كل المكرر.",
                            fontSize = 11.sp, color = Color(0xFF8A5A00)
                        )
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("المساحة المفحوصة", Answers2.size(ctx, items.sumOf { it.size }), Modifier.weight(1f))
                StatCard(
                    "ملفات مكررة",
                    dupGroups.sumOf { g -> g.members.size }.toString(),
                    Modifier.weight(1f), Danger
                )
                StatCard(
                    "نسخ مختلفة",
                    verGroups.sumOf { g -> g.members.size }.toString(),
                    Modifier.weight(1f), Gold
                )
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            if (scanning) {
                LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                Text("${(prog * 100).toInt()}٪", fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                quick?.let { q ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "من غير تحليل: ${q.screenshots} لقطة شاشة • ${q.exactDupFiles} ملف مكرر بالبايت • " +
                            "${q.bigVideos} فيديو كبير • ${Answers2.size(ctx, q.imageBytes)} صور",
                        fontSize = 11.sp, color = Navy
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = onScanImages, modifier = Modifier.weight(1f)) { Text("فحص الصور", fontSize = 12.sp) }
                    OutlinedButton(onClick = onScanVideo, modifier = Modifier.weight(1f)) { Text("فحص الفيديو", fontSize = 12.sp) }
                    OutlinedButton(onClick = onPickDocs, modifier = Modifier.weight(1f)) { Text("مستندات", fontSize = 12.sp) }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
        item {
            SectionRow("الصور", "${images.size} صورة • ${Answers2.size(ctx, images.sumOf { it.size })}") { onOpen("lib:image") }
        }
        item {
            SectionRow("الفيديو", "${videos.size} فيديو • ${Answers2.size(ctx, videos.sumOf { it.size })}") { onOpen("lib:video") }
        }
        item {
            SectionRow("المستندات", "${docs.size} مستند • ${Answers2.size(ctx, docs.sumOf { it.size })}") { onOpen("lib:doc") }
        }
        item {
            SectionRow("الملفات المكررة", "${dupGroups.size} مجموعة • ${Answers2.size(ctx, dupGroups.sumOf { it.bytes })}") { onOpen("dup") }
        }
        item {
            SectionRow("نسخ من نفس الملف", "${verGroups.size} مجموعة • ${Answers2.size(ctx, verGroups.sumOf { it.bytes })}") { onOpen("ver") }
        }
        item {
            SectionRow("البحث بصورة مرجعية", "اختار صورة والتطبيق يجيب اللي شبهها") { onOpen("ref") }
        }
        item {
            SectionRow("سلة المحذوفات", "${trashActive.size} ملف • ${Answers2.size(ctx, trashActive.sumOf { it.size })}") { onOpen("trash") }
        }
        item {
            SectionRow("سجل العمليات", "الفحص والحذف والاسترجاع") { onOpen("log") }
        }
        item {
            SectionRow("المساعد", "اسأل عن ملفاتك بالعربي") { onOpen("chat") }
        }
        item {
            SectionRow("عن التطبيق", "الإصدار وفحص التحديث والكود المصدري") { onOpen("about") }
        }
        item {
            SectionRow("الدعم والمطور", "طريقة التواصل لو حصلت مشكلة") { onOpen("support") }
        }
        item {
            SectionRow("أسئلة متكررة", "إجابات من سلوك التطبيق") { onOpen("faq") }
        }
        item {
            SectionRow("الحساب", "اختياري — مزامنة إعداداتك بس، ومفيش رفع صور") { onOpen("account") }
            SectionRow("قانونى", "سياسة الخصوصية والحقوق") { onOpen("legal") }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Text(
                "كل الفحص على جهازك: بدون إنترنت، بدون رفع أي ملف، وبدون حساب.",
                fontSize = 11.sp, color = Color.Gray
            )
            Text(
                "الإصدار ${BuildConfig.VERSION_NAME} • build ${BuildConfig.VERSION_CODE}",
                fontSize = 10.sp, color = Color.Gray
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier, accent: Color = Navy) {
    Card(modifier, shape = CardShape, colors = CardDefaults.cardColors(containerColor = CardBg)) {
        Column(Modifier.padding(10.dp)) {
            Text(value, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, fontSize = 10.sp, color = Color.Gray)
        }
    }
}

@Composable
private fun SectionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = CardBg)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onClick() }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Navy)
                Text(subtitle, fontSize = 11.sp, color = Muted)
            }
            Text("‹", fontSize = 20.sp, color = Gold)
        }
    }
}

/** Small formatting helpers kept out of the composables. */
object Answers2 {
    fun size(ctx: android.content.Context, bytes: Long): String =
        if (bytes <= 0) "٠" else bytes(ctx, bytes)
}
