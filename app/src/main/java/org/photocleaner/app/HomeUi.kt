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
    freedTotal: Long,
    onScanImages: () -> Unit,
    onScanVideo: () -> Unit,
    onPickDocs: () -> Unit,
    onOpen: (String) -> Unit,
    access: Access = Access.FULL,
    incomplete: Pair<Int, Int>? = null,
    suspect: Long = 0,
    onAllowAll: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onResumeScan: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val images = items.filter { it.kind == "image" }
    val videos = items.filter { it.kind == "video" }
    val docs = items.filter { it.kind == "doc" }
    val dupGroups = groups.filter { it.kind == org.photocleaner.app.core.GroupKind.DUPLICATE }
    val verGroups = groups.filter { it.kind == org.photocleaner.app.core.GroupKind.VERSION }
    val trashActive = trash.filter { !it.restored }
    // The headline counts byte-identical copies only: everything except each group's keeper, where
    // "duplicate" means the same bytes. Similar-looking versions are shown apart, never added in.
    val savings = dupGroups.sumOf { g -> g.members.filter { it.id !in g.protectedIds }.sumOf { it.size } }

    LazyColumn(Modifier.fillMaxSize().background(Bg).padding(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Navy)) {
                Column(Modifier.padding(14.dp)) {
                    Text("تقدر توفر", fontSize = DsType.sm, color = DsColor.onBrandMuted)
                    Text(
                        Answers2.size(ctx, savings),
                        fontSize = DsType.h1, fontWeight = FontWeight.Bold, color = Gold, maxLines = 1
                    )
                    Text(
                        if (groups.isEmpty())
                            "لسه مفيش فحص — ابدأ «فحص الصور» والرقم ده هو اللي هتقدر توفره"
                        else "من ${dupGroups.size} مجموعة مكررة بالبايت، من غير ما نلمس النسخة اللي بنحتفظ بيها",
                        fontSize = DsType.xs, color = DsColor.onBrandMuted
                    )
                    if (suspect > 0) {
                        Text(
                            "وفيه كمان ${Answers2.size(ctx, suspect)} في نسخ متشابهة — دي مش محسوبة فوق، راجعها بنفسك",
                            fontSize = DsType.xs, color = DsColor.onBrandMuted
                        )
                    }
                    if (freedTotal > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "وفّرت لحد دلوقتي: ${Answers2.size(ctx, freedTotal)}",
                            fontSize = DsType.sm, color = Color.White, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        if (access != Access.FULL) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = DsColor.warningSoft)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (access == Access.PARTIAL)
                                "وصول جزئي — التطبيق شايف الصور اللي سمحت بيها بس، مش المكتبة كلها"
                            else "محتاج صلاحية قراءة الصور عشان يبقى فيه حاجة تتفحص",
                            fontSize = DsType.sm, fontWeight = FontWeight.Bold, color = DsColor.warning
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "لو النظام مش راضي يعرض الحوار تاني، الصلاحية بتتفتح من إعدادات التطبيق.",
                            fontSize = DsType.xs, color = DsColor.textDim
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onAllowAll) { Text("اسمح بالكل", fontSize = DsType.sm) }
                            OutlinedButton(onClick = onOpenSettings) { Text("الإعدادات", fontSize = DsType.sm) }
                        }
                    }
                }
            }
        }
        if (incomplete != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = DsColor.infoSoft)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "الفحص ناقص — اتفحص ${incomplete.first} من ${incomplete.second}",
                            fontSize = DsType.sm, fontWeight = FontWeight.Bold, color = DsColor.info
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "اللي اتفحص محفوظ والأرقام تحت بتاعته. كمّل من المكان اللي وقف عنده.",
                            fontSize = DsType.xs, color = DsColor.textDim
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onResumeScan) { Text("كمّل الفحص", fontSize = DsType.sm) }
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DsColor.successSoft)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Good)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "الحماية مفعّلة — لا حذف تلقائي، كل عملية حذف تحتاج موافقتك الصريحة",
                        fontSize = DsType.xs, color = Good, fontWeight = FontWeight.Bold
                    )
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
                Text("${(prog * 100).toInt()}٪", fontSize = DsType.xs, modifier = Modifier.padding(top = 4.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = onScanImages, modifier = Modifier.weight(1f)) { Text("فحص الصور", fontSize = DsType.sm) }
                    OutlinedButton(onClick = onScanVideo, modifier = Modifier.weight(1f)) { Text("فحص الفيديو", fontSize = DsType.sm) }
                    OutlinedButton(onClick = onPickDocs, modifier = Modifier.weight(1f)) { Text("مستندات", fontSize = DsType.sm) }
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
                fontSize = DsType.xs, color = Color.Gray
            )
            Text(
                "الإصدار ${BuildConfig.VERSION_NAME} • build ${BuildConfig.VERSION_CODE}",
                fontSize = DsType.xs, color = Color.Gray
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier, accent: Color = Navy) {
    Card(modifier, shape = CardShape, colors = CardDefaults.cardColors(containerColor = CardBg)) {
        Column(Modifier.padding(10.dp)) {
            Text(value, color = accent, fontSize = DsType.body, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, fontSize = DsType.xs, color = Color.Gray)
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
                Text(title, fontSize = DsType.body, fontWeight = FontWeight.Bold, color = Navy)
                Text(subtitle, fontSize = DsType.xs, color = Muted)
            }
            Text("‹", fontSize = DsType.h3, color = Gold)
        }
    }
}

/** Small formatting helpers kept out of the composables. */
object Answers2 {
    fun size(ctx: android.content.Context, bytes: Long): String =
        if (bytes <= 0) "٠" else bytes(ctx, bytes)
}
