package org.photocleaner.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The support address the owner created for the apps. No personal address, no phone number. */
const val SUPPORT_EMAIL = "elsayed.app.support@gmail.com"
const val SOURCE_URL = "https://github.com/elsayedabosama1-cmyk/photo-cleaner"
const val RELEASES_URL = "https://github.com/elsayedabosama1-cmyk/photo-cleaner/releases"

private fun openUrl(ctx: Context, url: String): Boolean = try {
    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) { false }

private fun sendEmail(ctx: Context, address: String): Boolean = try {
    ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) { false }

@Composable
private fun Frame(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("رجوع", fontSize = DsType.sm) }
            Text(title, fontSize = DsType.body, fontWeight = FontWeight.Bold, color = Navy,
                modifier = Modifier.padding(start = 10.dp))
        }
        content()
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Head(text: String) {
    Text(text, fontSize = DsType.body, fontWeight = FontWeight.Bold, color = Navy,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
private fun Body(text: String) {
    Text(text, fontSize = DsType.sm, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = DsType.xs, color = Color.Gray, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun InfoRow(icon: String, label: String, value: String, valueColor: Color = Navy, onClick: (() -> Unit)? = null) {
    Card(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(icon, fontSize = DsType.body, color = Gold, modifier = Modifier.padding(end = 10.dp))
            Text(label, fontSize = DsType.sm, modifier = Modifier.weight(1f))
            Text(value, fontSize = DsType.xs, color = valueColor)
        }
    }
}

@Composable
private fun Badge(text: String) {
    Text(text, fontSize = DsType.xs, color = Color.White,
        modifier = Modifier.background(Gold, RoundedCornerShape(20.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateLogic.Result?>(null) }
    var auto by remember { mutableStateOf(UpdateCheck.autoOnOpen(ctx)) }
    var lastMs by remember { mutableStateOf(UpdateCheck.lastCheckMs(ctx)) }
    var linkFailed by remember { mutableStateOf(false) }

    val version = AppInfo.versionName(ctx)
    val code = AppInfo.versionCode(ctx)
    val stamp = if (lastMs <= 0L) "" else SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(lastMs))
    val stateText = when (val r = result) {
        is UpdateLogic.Result.Newer -> "فيه تحديث · $stamp"
        is UpdateLogic.Result.Current -> "آخر إصدار · $stamp"
        is UpdateLogic.Result.Failed -> "تعذّر الفحص · $stamp"
        null -> if (lastMs <= 0L) "لسه ما اتعملش" else stamp
    }

    Frame("عن التطبيق", onBack) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher),
                contentDescription = null,
                modifier = Modifier.size(56.dp)
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text("منظف الملفات", fontSize = DsType.h3, fontWeight = FontWeight.Bold)
                androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Badge("v$version")
                    Text(" ($code)", fontSize = DsType.xs, color = Color.Gray)
                }
            }
        }
        Note("تنظيم صور وفيديوهات الجهاز: بيلاقي المكرر والنسخ ويوريك الفرق، وبينضّف بس بموافقتك.")

        Head("الحالة")
        InfoRow("🏷", "الإصدار", "$version ($code)")
        InfoRow("🔄", "آخر فحص للتحديث", stateText,
            valueColor = if (result is UpdateLogic.Result.Failed) Danger else Good)

        Card(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("⬇", fontSize = DsType.body, color = Gold, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text("حدّث تلقائى من GitHub", fontSize = DsType.sm)
                    Text("فحص بس — مفيش تنزيل ولا تثبيت من غير قرارك", fontSize = DsType.xs, color = Color.Gray)
                }
                Switch(checked = auto, onCheckedChange = {
                    auto = it
                    UpdateCheck.setAutoOnOpen(ctx, it)
                })
            }
        }

        Button(onClick = {
            if (checking) return@Button
            checking = true
            result = null
            UpdateCheck.check(ctx) { r ->
                checking = false
                result = r
                lastMs = UpdateCheck.lastCheckMs(ctx)
            }
        }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(if (checking) "بيفحص…" else "دور على تحديث للتطبيق", fontSize = DsType.sm)
        }
        when (val r = result) {
            is UpdateLogic.Result.Newer -> {
                Note("فيه إصدار أحدث: ${r.version} (${r.code})")
                Button(onClick = { if (!openUrl(ctx, r.url)) linkFailed = true },
                    modifier = Modifier.fillMaxWidth()) { Text("افتح لينك التحديث", fontSize = DsType.sm) }
            }
            is UpdateLogic.Result.Failed -> Text(
                "تعذّر الفحص (${r.reason}). ده مش معناه إنك على آخر إصدار.",
                fontSize = DsType.xs, color = Danger, modifier = Modifier.padding(top = 6.dp))
            else -> {}
        }

        Head("التطبيق")
        InfoRow("⚙", "محرك الفحص", "Room + Kotlin")
        InfoRow("🐙", "الكود المصدري", "GitHub", onClick = { if (!openUrl(ctx, SOURCE_URL)) linkFailed = true })
        InfoRow("⬇", "صفحة الإصدارات", "GitHub", onClick = { if (!openUrl(ctx, RELEASES_URL)) linkFailed = true })
        if (linkFailed) Note("مفيش تطبيق على الجهاز بيفتح اللينك ده.")

        Head("وصف التطبيق")
        Body("منظف الملفات بيلاقي الصور والفيديوهات المكررة والنسخ المتشابهة على جهازك، ويوريك الفرق بينهم قبل أى حذف، وفيه سلة محذوفات وسجل عمليات. مجانى، من غير إعلانات، ومعمول للاستخدام الشخصى.")
        Note(AppInfo.androidVersion())
    }
}

@Composable
fun SupportScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var linkFailed by remember { mutableStateOf(false) }
    Frame("الدعم والمطور", onBack) {
        Head("المطور")
        InfoRow("👤", "المطور", "Elsayed Mohamed")
        InfoRow("✉", "البريد", SUPPORT_EMAIL, onClick = { if (!sendEmail(ctx, SUPPORT_EMAIL)) linkFailed = true })
        if (linkFailed) Note("مفيش تطبيق على الجهاز بيفتح البريد.")
        Body("لأى مشكلة فى التطبيق، ابعت على البريد ده واكتب نوع التطبيق ورقم إصداره.")
        Head("قبل ما تبعت")
        Note("اكتب: نوع التطبيق، الإصدار ورقم البناء (${AppInfo.versionName(ctx)} / ${AppInfo.versionCode(ctx)})، ونسخة أندرويد (${AppInfo.androidVersion()})، وإيه اللي حصل.")
    }
}

private data class Qa(val q: String, val a: String)

private fun faq(): List<Qa> = listOf(
    Qa("التطبيق بيرفع صورى على النت؟",
        "لأ. الفحص والمقارنة كلهم على الجهاز، ومفيش رفع لأى صورة أو فيديو. الإنترنت بيتستخدم فى فحص التحديث بس."),
    Qa("بيقارن إزاى بين الصور؟",
        "بصمة للمحتوى (hash) للملفات المتطابقة، وتحليل للنسخ المتشابهة (دقة وأبعاد وتوقيت) للمجموعات اللي مش متطابقة بالبايت."),
    Qa("هو بيمسح من غير إذنى؟",
        "لأ. مفيش حذف تلقائي خالص. كل حذف بيعدى على تأكيد منك، والملفات بتروح سلة المحذوفات الأول."),
    Qa("فين بتروح الملفات المحذوفة؟",
        "فى سلة المحذوفات جوه التطبيق، وتقدر ترجّعها من هناك. الحذف النهائى بيحصل بقرار منك."),
    Qa("ليه بيطلب صلاحية الصور والفيديو؟",
        "عشان يقرا ملفاتك ويقارنها. مفيش صلاحية موقع ولا جهات اتصال ولا ميكروفون."),
    Qa("بياناتى بتتخزن فين؟",
        "كل حاجة على جهازك: قاعدة بيانات محلية للملفات والمجموعات والسجل. النسخ الاحتياطى معطّل، فمفيش حاجة بتطلع لنسخة سحابية."),
    Qa("التطبيق بيشتغل من غير نت؟",
        "أيوه، كل شغله بدون إنترنت. الإنترنت بيتستخدم بس فى فحص التحديث، ولو النت قطع التطبيق بيفتح ويكمل عادى."),
    Qa("إزاى أعرف إن فيه تحديث؟",
        "من شاشة «عن التطبيق»: زرار «دور على تحديث». ولو السويتش مفتوح بيفحص لوحده عند فتح التطبيق. التنزيل والتثبيت بقرارك.")
)

@Composable
fun FaqScreen(onBack: () -> Unit) {
    val items = remember { faq() }
    var open by remember { mutableStateOf(-1) }
    Frame("أسئلة متكررة", onBack) {
        Note("كل إجابة مكتوبة من سلوك التطبيق الفعلى. دوس على السؤال يفتح.")
        items.forEachIndexed { i, qa ->
            Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Column(Modifier.fillMaxWidth().clickable { open = if (open == i) -1 else i }.padding(10.dp)) {
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(qa.q, fontSize = DsType.sm, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(if (open == i) "−" else "+", fontSize = DsType.body, color = Navy)
                    }
                    if (open == i) Text(qa.a, fontSize = DsType.xs, color = Color.Gray, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Frame("سياسة الخصوصية", onBack) {
        Note("آخر تحديث: ٢١ ديسمبر ٢٠٢٦ · معرّف الحزمة org.photocleaner.app")
        Head("الملخص")
        Body("منظف الملفات بيشتغل على جهازك. الفحص والمقارنة وسلة المحذوفات والسجل كلهم محليين، ومفيش رفع لأى صورة أو فيديو أو مستند.")
        Head("مفيش جمع بيانات")
        Body("مفيش تحليلات ولا تقارير أعطال ولا معرّفات إعلانية ولا تتبّع، ومفيش بيع أو مشاركة لأى بيانات مع أى طرف.")
        Head("الإنترنت: ليه بس")
        Body("التطبيق بيتصل بالنت لفحص التحديثات بس: طلب GET لملف عام فيه آخر إصدار لكل تطبيق، ومقارنة رقم الإصدار باللى متثبت عندك. الطلب مافيهوش أى بيانات عنك ولا معرّف جهاز، ومفيش تنزيل ولا تثبيت تلقائى.")
        Head("اللى بيتخزن على جهازك")
        Body("قاعدة بيانات محلية فيها الملفات اللى اتفحصت والمجموعات وسجل العمليات، وسلة المحذوفات، ووقت آخر فحص تحديث وإعداد السويتش. النسخ الاحتياطى معطّل (allowBackup=false).")
        Head("الأذونات")
        Body("قراءة الصور والفيديو: للفحص والمقارنة. الإنترنت: فحص التحديث بس. مفيش صلاحية موقع ولا جهات اتصال ولا ميكروفون ولا كاميرا.")
        Head("الحذف والاحتفاظ")
        Body("كل حاجة على جهازك لحد ما تمسحها أو تلغى تثبيت التطبيق. «مسح بيانات التطبيق» من إعدادات أندرويد يمسح كل حاجة نهائيًا.")
        Head("الأطفال والتغييرات")
        Body("التطبيق أداة شخصية لصاحبه، مش موجّه للأطفال، ومش بيجمع أى بيانات عن أى مستخدم. أى تغيير فى السياسة بيظهر فى الشاشة دى ومعاه تاريخه.")
    }
}

@Composable
fun TermsScreen(onBack: () -> Unit) {
    var linkFailed by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Frame("الحقوق والشروط", onBack) {
        Head("الاستخدام والمسؤولية")
        Body("منظف الملفات للاستخدام الشخصى، مجانى ومن غير إعلانات.")
        Body("إنت المسؤول عن الملفات اللى بتفحصها وعن أى حذف بتوافق عليه.")
        Body("التطبيق مش تابع لأى جهة خارجية.")
        Body("مفيش ضمان: التطبيق كما هو، واتأكد من نسخة احتياطية للملفات المهمة قبل أى حذف.")
        Body("لو حصلت مشكلة، راسل الدعم ومعاك نوع التطبيق ورقم إصداره.")
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { if (!sendEmail(ctx, SUPPORT_EMAIL)) linkFailed = true },
            modifier = Modifier.fillMaxWidth()) { Text("راسل الدعم", fontSize = DsType.sm) }
        if (linkFailed) Note("مفيش تطبيق على الجهاز بيفتح البريد.")
        Head("التراخيص")
        Note("Kotlin وJetpack Compose وRoom (Apache 2.0).")
    }
}

@Composable
fun LegalScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    Frame("قانونى", onBack) {
        Head("المستندات")
        Note("المستندين جوه التطبيق وبيقراوه من غير إنترنت.")
        Button(onClick = { onOpen("privacy") }, modifier = Modifier.fillMaxWidth()) { Text("سياسة الخصوصية", fontSize = DsType.sm) }
        OutlinedButton(onClick = { onOpen("terms") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text("الحقوق والشروط", fontSize = DsType.sm)
        }
        Head("الخصوصية فى سطر")
        Note("مفيش جمع بيانات ولا تتبّع ولا إعلانات. الملفات والبيانات كلها على جهازك.")
    }
}
