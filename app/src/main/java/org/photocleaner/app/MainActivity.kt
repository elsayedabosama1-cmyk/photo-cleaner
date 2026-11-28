package org.photocleaner.app

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Navy = Color(0xFF0E2147)
val Gold = Color(0xFFC9A968)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Gold)) {
                    App()
                }
            }
        }
    }
}

val TABS = listOf("ضبابية", "مظلمة", "صغيرة", "مكررة", "كبيرة")

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf(0f) }
    var photos by remember { mutableStateOf<List<Photo>?>(null) }
    var tab by remember { mutableStateOf(0) }
    var blurTh by remember { mutableStateOf(60f) }
    var darkTh by remember { mutableStateOf(40f) }
    var smallPx by remember { mutableStateOf(800f) }
    var bigMb by remember { mutableStateOf(5f) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    fun startScan() {
        scanning = true
        scope.launch {
            val r = Scanner.scan(ctx) { a, b -> prog = if (b == 0) 1f else a.toFloat() / b }
            photos = r
            scanning = false
            selected = emptySet()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (it) startScan()
    }
    val delLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val gone = selected
            photos = photos?.filter { it.id !in gone }
            msg = "تم حذف ${gone.size} صورة"
            selected = emptySet()
        }
    }

    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

    Scaffold(
        topBar = {
            Box(Modifier.fillMaxWidth().background(Navy).padding(16.dp, 36.dp, 16.dp, 14.dp)) {
                Text("منظف الصور", color = Gold, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            val list = photos
            if (list == null) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("افحص صور جهازك واحذف الضبابي والمظلم والمكرر", fontSize = 16.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("كل الفحص يتم على جهازك بدون إنترنت", fontSize = 13.sp, color = Color.Gray)
                    Spacer(Modifier.height(20.dp))
                    if (scanning) {
                        LinearProgressIndicator(progress = { prog }, Modifier.fillMaxWidth())
                        Text("${(prog * 100).toInt()}%", Modifier.padding(top = 6.dp))
                    } else {
                        Button(onClick = { permLauncher.launch(perm) }) { Text("ابدأ الفحص") }
                    }
                }
            } else {
                val shown = when (tab) {
                    0 -> list.filter { it.sharp > 0 && it.sharp < blurTh }
                    1 -> list.filter { it.luma > 0 && it.luma < darkTh }
                    2 -> list.filter { minOf(it.w, it.h) in 1 until smallPx.toInt() }
                    3 -> list.filter { it.dupOf != -1L }
                    else -> list.filter { it.size > bigMb * 1024 * 1024 }
                }
                ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                    TABS.forEachIndexed { i, t ->
                        Tab(selected = tab == i, onClick = { tab = i; selected = emptySet() }, text = { Text(t) })
                    }
                }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    when (tab) {
                        0 -> Slid("حد الضبابية: ${blurTh.toInt()}", blurTh, 5f..300f) { blurTh = it }
                        1 -> Slid("حد الإضاءة: ${darkTh.toInt()}", darkTh, 10f..90f) { darkTh = it }
                        2 -> Slid("أقل من ${smallPx.toInt()} بكسل", smallPx, 200f..2000f) { smallPx = it }
                        3 -> Text("الصور المكررة تظهر هنا، والأصل (الأعلى جودة) يتم الإبقاء عليه", fontSize = 12.sp, color = Color.Gray)
                        else -> Slid("أكبر من ${bigMb.toInt()} ميجا", bigMb, 1f..30f) { bigMb = it }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${shown.size} صورة • ${Formatter.formatShortFileSize(ctx, shown.sumOf { it.size })}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { selected = shown.map { it.id }.toSet() }) { Text("تحديد الكل") }
                        TextButton(onClick = { selected = emptySet() }) { Text("إلغاء") }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3), modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(shown, key = { it.id }) { p ->
                        Thumb(p, p.id in selected) {
                            selected = if (p.id in selected) selected - p.id else selected + p.id
                        }
                    }
                }
                if (selected.isNotEmpty()) {
                    val total = list.filter { it.id in selected }.sumOf { it.size }
                    Button(
                        onClick = { confirm = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    ) { Text("حذف ${selected.size} صورة (${Formatter.formatShortFileSize(ctx, total)})") }
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("تأكيد الحذف") },
            text = { Text("سيتم حذف ${selected.size} صورة. راجع الصور المحددة جيدًا قبل المتابعة.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    val uris = photos!!.filter { it.id in selected }.map { it.uri }
                    val pi = MediaStore.createDeleteRequest(ctx.contentResolver, uris)
                    delLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }) { Text("حذف", color = Color(0xFFB3261E)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("إلغاء") } }
        )
    }
    msg?.let {
        AlertDialog(
            onDismissRequest = { msg = null }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { msg = null }) { Text("تمام") } }
        )
    }
}

@Composable
fun Slid(label: String, v: Float, r: ClosedFloatingPointRange<Float>, on: (Float) -> Unit) {
    Column {
        Text(label, fontSize = 13.sp)
        Slider(value = v, onValueChange = on, valueRange = r)
    }
}

@Composable
fun Thumb(p: Photo, sel: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(null, p.id) {
        value = withContext(Dispatchers.IO) {
            try { ctx.contentResolver.loadThumbnail(p.uri, Size(240, 240), null) } catch (_: Exception) { null }
        }
    }
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(Color(0xFFDDE3EE)).clickable(onClick = onClick)
    ) {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (sel) Box(Modifier.fillMaxSize().background(Color(0x990E2147)))
        Checkbox(checked = sel, onCheckedChange = { onClick() }, modifier = Modifier.align(Alignment.TopStart))
        Text(
            Formatter.formatShortFileSize(ctx, p.size), color = Color.White, fontSize = 10.sp,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(3.dp)
        )
    }
}
