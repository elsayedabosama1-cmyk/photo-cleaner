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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.Answers
import org.photocleaner.app.core.Snapshot
import java.io.File

/**
 * Where an on-device model would live. Nothing consumes it yet: this build has no inference
 * engine, so no screen offers to import one. The code stays here, with real file-type checking,
 * for the day the engine exists.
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
            // A real GGUF file starts with the ASCII magic "GGUF". Size alone proved nothing:
            // any large file used to be accepted as a model.
            val magic = ByteArray(4)
            val headerRead = tmp.inputStream().use { it.read(magic) }
            val isGguf = headerRead == 4 && String(magic, Charsets.US_ASCII) == "GGUF"
            if (tmp.length() < 50L * 1024 * 1024 || !isGguf) {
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
    val listState = rememberLazyListState()
    var messages by remember {
        mutableStateOf(
            listOf(
                Msg("أهلًا. أنا مساعد منظف الملفات. كل الأرقام اللي هقولها محسوبة من فحص جهازك، مش تخمين.\nاسألني: هوفر كام؟ أكبر مجلد إيه؟ إيه اللي في السلة؟", false)
            )
        )
    }
    var input by remember { mutableStateOf("") }

    fun send(text: String) {
        if (text.isBlank()) return
        val answer = Answers.answer(text, snapshot)
        val reply = answer ?: buildString {
            append("السؤال ده مش من بيانات المكتبة، فمش هخمن فيه.")
            append("\nالمساعد دلوقتي بيرد على الأسئلة المحسوبة من فحص جهازك بس. الرد على الكلام الحر محتاج محرك موديل، وده لسه مش مبني في التطبيق، ومفيش زرار بيوعد بيه.")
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
            Modifier.fillMaxWidth().background(Color(0xFFEFF3FA)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "المساعد بيجاوب من بيانات فحص جهازك",
                    fontSize = 11.sp, color = Navy, fontWeight = FontWeight.Bold
                )
                Text(
                    "الرد على الكلام الحر محتاج محرك موديل، وده لسه مش مبني في التطبيق.",
                    fontSize = 10.sp, color = Color.Gray
                )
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
                                if (m.fromUser) Color(0xFFDDE6F5) else Color(0xFFFFF6E0),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(10.dp)
                    ) { Text(m.text, fontSize = 13.sp) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                placeholder = { Text("اسأل عن ملفاتك…", fontSize = 12.sp) },
                modifier = Modifier.weight(1f), singleLine = true
            )
            Spacer(Modifier.width(6.dp))
            Button(onClick = { send(input) }) { Text("ابعت") }
        }
    }
}
