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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The cleaning tab: the buckets a person recognises, each with what it holds and the way in.
 * Every number here comes from the scan, never from an estimate.
 */
@Composable
private fun Bucket(
    title: String,
    subtitle: String,
    count: Int,
    bytes: Long,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val ctx = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = CardBg)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled) { onClick() }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title, fontSize = DsType.body, fontWeight = FontWeight.Bold,
                    color = if (enabled) Navy else Muted
                )
                Text(subtitle, fontSize = DsType.xs, color = Muted)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(Answers2.size(ctx, bytes), fontSize = DsType.sm, fontWeight = FontWeight.Bold, color = accent)
                Text(if (count == 0) "مفيش" else "$count", fontSize = DsType.xs, color = Muted)
            }
        }
    }
}

@Composable
fun CleanScreen(
    savings: Long,
    suspect: Long = 0,
    scanned: Boolean,
    dupGroups: Int, dupBytes: Long,
    verGroups: Int, verBytes: Long,
    shotsCount: Int, shotsBytes: Long,
    blurryCount: Int, blurryBytes: Long,
    bigVideoCount: Int, bigVideoBytes: Long,
    onOpen: (String) -> Unit
) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize().background(Bg).padding(12.dp)) {
        item {
            Card(shape = CardShape, colors = CardDefaults.cardColors(containerColor = Navy)) {
                Column(Modifier.padding(16.dp)) {
                    Text("قابل للتوفير", fontSize = DsType.sm, color = DsColor.onBrandMuted)
                    Text(
                        Answers2.size(ctx, savings), fontSize = DsType.h1,
                        fontWeight = FontWeight.Bold, color = Gold, maxLines = 1
                    )
                    if (suspect > 0) Text(
                        "زائد ${Answers2.size(ctx, suspect)} في نسخ متشابهة — مش محسوبة فوق",
                        fontSize = DsType.xs, color = DsColor.onBrandMuted
                    )
                    Text(
                        if (scanned) "من غير ما نلمس النسخة اللي بنحتفظ بيها في كل مجموعة"
                        else "ابدأ الفحص من الرئيسية، والرقم ده هو اللي هتقدر توفره",
                        fontSize = DsType.xs, color = DsColor.onBrandMuted
                    )
                }
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            Text("ابدأ من الأسهل والأكبر أثر", fontSize = DsType.sm, fontWeight = FontWeight.Bold, color = Navy)
            Spacer(Modifier.height(4.dp))
        }
        item {
            Bucket(
                "ملفات مكررة بالبايت", "نفس الملف بالظبط — بنحتفظ بنسخة واحدة",
                dupGroups, dupBytes, Danger, true
            ) { onOpen("dup") }
        }
        item {
            Bucket(
                "نسخ من نفس الصورة", "نفس اللقطة بدقة أو إضاءة مختلفة — الأفضل جودة هو اللي بيفضل",
                verGroups, verBytes, Gold, true
            ) { onOpen("ver") }
        }
        item {
            Bucket(
                "لقطات شاشة", "أكبر مصدر مساحة عادةً — قديمة أو مكررة",
                shotsCount, shotsBytes, Navy, true
            ) { onOpen("shots") }
        }
        item {
            Bucket(
                "صور مش واضحة", "احتمال تكون ضبابية أو مهزوزة — راجعها قبل الحذف",
                blurryCount, blurryBytes, Gold, true
            ) { onOpen("blurry") }
        }
        item {
            Bucket(
                "فيديوهات كبيرة", "مرتبة بالمساحة — فيديو واحد ممكن يوفر أكتر من عشرين صورة",
                bigVideoCount, bigVideoBytes, Danger, true
            ) { onOpen("bigvideo") }
        }
        item {
            Bucket(
                "بحث بصورة مرجعية", "اختار صورة والتطبيق يجيب اللي شبهها",
                0, 0, Navy, true
            ) { onOpen("ref") }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Text(
                "كل الفحص والحذف على جهازك: مفيش رفع، مفيش حساب، ومفيش حذف من غير موافقتك.",
                fontSize = DsType.xs, color = Muted
            )
        }
    }
}

/**
 * The account screen. Optional by design: everything works without it, and nothing here uploads
 * a photo. An account only ever carries settings across the user's own devices.
 */
@Composable
fun AccountScreen(signedInAs: String?, onSignIn: () -> Unit, onSignOut: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Bg).padding(14.dp)) {
        Text("الحساب", fontSize = DsType.h3, fontWeight = FontWeight.Bold, color = Navy)
        Spacer(Modifier.height(8.dp))
        Card(shape = CardShape, colors = CardDefaults.cardColors(containerColor = CardBg)) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (signedInAs == null) "بتستخدم التطبيق من غير حساب" else "مسجل دخول: $signedInAs",
                    fontSize = DsType.body, fontWeight = FontWeight.Bold, color = Navy
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "الفحص والحذف والاسترجاع شغالين بالكامل من غير حساب، وكل حاجة على جهازك.",
                    fontSize = DsType.sm, color = Muted
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Card(shape = CardShape, colors = CardDefaults.cardColors(containerColor = CardBg)) {
            Column(Modifier.padding(14.dp)) {
                Text("الحساب بيعمل إيه؟", fontSize = DsType.sm, fontWeight = FontWeight.Bold, color = Navy)
                Spacer(Modifier.height(6.dp))
                Text(
                    "مزامنة إعداداتك بس بين أجهزتك: المجلدات المحمية، الصور اللي استبعدتها، وآخر فحص. " +
                        "مفيش صورة ولا اسم ملف ولا بصمة صورة بتترفع.",
                    fontSize = DsType.sm, color = Muted
                )
                Spacer(Modifier.height(10.dp))
                if (signedInAs == null) {
                    Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                        Text("تسجيل الدخول بجوجل (اختياري)")
                    }
                } else {
                    OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                        Text("تسجيل الخروج")
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "مفيش باسورد جوه التطبيق، ومفيش رفع لأي صورة، والتطبيق شغال زي ما هو لو سجلت خروج.",
            fontSize = DsType.xs, color = Muted
        )
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("رجوع") }
    }
}
