package org.photocleaner.app

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.Answers
import org.photocleaner.app.core.Snapshot
import java.io.File

/**
 * Where the on-device model lives. The APK never carries it: the user brings the .gguf file,
 * so the app keeps working with no model and no network at all.
 */
object ModelStore {

    /** One switch: true = let the app download the model itself (needs INTERNET), false = manual import only. */
    const val IN_APP_DOWNLOAD = false

    private const val PREFS = "pc_model"
    private const val KEY_PATH = "model_path"
    private const val KEY_MODE = "import_mode"

    fun modelFile(ctx: Context): File = File(File(ctx.filesDir, "models"), "assistant.gguf")

    fun hasModel(ctx: Context): Boolean = modelFile(ctx).let { it.exists() && it.length() > 50L * 1024 * 1024 }

    fun modelSize(ctx: Context): Long = modelFile(ctx).let { if (it.exists()) it.length() else 0L }

    /** Copies the picked .gguf into app storage so it survives the picker's permission window. */
    suspend fun import(ctx: Context, uri: Uri, onProgress: (Int) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            val target = modelFile(ctx)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "assistant.gguf.part")
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total % (20L shl 20) < (1L shl 20)) onProgress((total / (1L shl 20)).toInt())
                    }
                }
            }
            if (tmp.length() < 50L * 1024 * 1024) {
                tmp.delete()
                return@withContext false
            }
            tmp.renameTo(target)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PATH, target.absolutePath).apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    fun importMode(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, 0)

    fun setImportMode(ctx: Context, mode: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode).apply()
    }
}

private data class Msg(val text: String, val fromUser: Boolean)

@Composable
fun ChatScreen(snapshot: Snapshot) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var messages by remember {
        mutableStateOf(
            listOf(
                Msg("أهلًا. أنا مساعد منظف الملفات. كل الأرقام اللي هقولها محسوبة من فحص جهازك، مش تخمين.\nاسألني: هوفر كام؟ أكبر مجلد إيه؟ إيه اللي في السلة؟", false)
            )
        )
    }
    var input by remember { mutableStateOf("") }
    var modelReady by remember { mutableStateOf(ModelStore.hasModel(ctx)) }
    var importing by remember { mutableStateOf(false) }
    var importedMb by remember { mutableStateOf(0) }

    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                val ok = ModelStore.import(ctx, uri) { mb -> importedMb = mb }
                importing = false
                modelReady = ok
                messages = messages + Msg(
                    if (ok) "الموديل اتستورد (${Answers.size(ModelStore.modelSize(ctx))}). الشات الحر هيشتغل بيه."
                    else "الاستيراد فشل. الملف لازم يكون .gguf وأكبر من ٥٠ ميجا.",
                    false
                )
            }
        }
    }

    fun send(text: String) {
        if (text.isBlank()) return
        val answer = Answers.answer(text, snapshot)
        val reply = answer ?: buildString {
            append("السؤال ده مش من بيانات المكتبة، فمش هخمن فيه.")
            if (!modelReady) append("\nاستورد موديل .gguf من الإعدادات عشان أقدر أرد على الكلام الحر.")
            append("\nممكن أسألني: " + Answers.suggestions().take(3).joinToString(" • "))
        }
        messages = messages + Msg(text, true) + Msg(reply, false)
        input = ""
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(DsColor.surface2).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (modelReady) "الموديل: مستورد (${Answers.size(ModelStore.modelSize(ctx))})" else "الموديل: مش مستورد — الأسئلة المحسوبة شغالة عادي",
                    fontSize = DsType.xs, color = Navy, fontWeight = FontWeight.Bold
                )
                Text(
                    if (ModelStore.IN_APP_DOWNLOAD) "التحميل من التطبيق: مفعّل" else "التحميل: استيراد يدوي فقط (بدون إنترنت)",
                    fontSize = DsType.xs, color = Color.Gray
                )
            }
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) {
                Text(if (importing) "بيستورد… ${importedMb}م" else "استورد موديل", fontSize = DsType.xs)
            }
        }
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(10.dp)) {
            items(messages) { m ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = if (m.fromUser) Arrangement.Start else Arrangement.End
                ) {
                    Box(
                        Modifier
                            .widthIn(max = 300.dp)
                            .background(
                                if (m.fromUser) DsColor.brandSoft else DsColor.warningSoft,
                                RoundedCornerShape(10.dp)
                            )
                            .padding(10.dp)
                    ) { Text(m.text, fontSize = DsType.sm) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                placeholder = { Text("اسأل عن ملفاتك…", fontSize = DsType.sm) },
                modifier = Modifier.weight(1f), singleLine = true
            )
            Spacer(Modifier.width(6.dp))
            Button(onClick = { send(input) }) { Text("ابعت") }
        }
    }
}
