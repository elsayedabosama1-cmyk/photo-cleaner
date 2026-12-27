package org.photocleaner.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.GroupKind
import org.photocleaner.app.core.Item
import org.photocleaner.app.core.Matcher
import org.photocleaner.app.core.Pixels
import org.photocleaner.app.core.QualityScorer
import org.photocleaner.app.core.Signals

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var dark by remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = if (dark)
                        darkColorScheme(
                            primary = Gold, secondary = Navy,
                            background = Color(0xFF0B1220), surface = Color(0xFF141C2E)
                        )
                    else lightColorScheme(
                        primary = Navy, secondary = Gold,
                        background = Bg, surface = CardBg
                    )
                ) { App(dark = dark, onTheme = { dark = !dark }) }
            }
        }
    }
}


@Composable
fun App(dark: Boolean, onTheme: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { AppDb.of(ctx).dao() }
    val prefs = remember { ctx.getSharedPreferences("pc_app", android.content.Context.MODE_PRIVATE) }
    // Two numbers, never one: what sits in the system trash (still on the device) and what has
    // actually left it. Merging them is what made "وفّرت X" untrue, because trashed media keeps
    // taking space until the trash is emptied.
    var trashedTotal by remember { mutableStateOf(prefs.getLong("trashed_bytes", 0L)) }
    var purgedTotal by remember { mutableStateOf(prefs.getLong("purged_bytes", 0L)) }
    // Numbers the scan can publish before it decodes anything.
    var quick by remember { mutableStateOf<QuickStats?>(null) }
    // True when Android 14 gave us only the photos the user picked, not the whole library.
    var partialAccess by remember { mutableStateOf(false) }

    var items by remember { mutableStateOf<List<ScanItem>>(emptyList()) }
    var groups by remember { mutableStateOf<List<UiGroup>>(emptyList()) }
    var trashRows by remember { mutableStateOf<List<TrashRow>>(emptyList()) }
    var logRows by remember { mutableStateOf<List<LogRow>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var trashSelected by remember { mutableStateOf(setOf<Long>()) }
    var screen by remember { mutableStateOf("home") }
    var intro by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf<ScanItem?>(null) }
    var preview by remember { mutableStateOf<UiGroup?>(null) }
    var excluded by remember { mutableStateOf<Map<String, Set<Long>>>(emptyMap()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<List<ScanItem>>(emptyList()) }
    var refGroup by remember { mutableStateOf<UiGroup?>(null) }
    var refScores by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var refExact by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var sort by remember { mutableStateOf(0) } // 0 newest, 1 largest, 2 best quality
    // Which part of the library the Library tab is showing: image | video | doc.
    var libraryMode by remember { mutableStateOf("image") }
    var filter by remember { mutableStateOf(FilterState()) }
    var showFilters by remember { mutableStateOf(false) }
    // Set by doDelete, read by the trash callback: how many selected files a group protects.
    var protectedNote by remember { mutableStateOf("") }

    suspend fun rebuildGroups() {
        val core = dao.items().map { it.toCore() }
        val gs = withContext(Dispatchers.Default) { Matcher.groups(core) }
        dao.clearGroups()
        dao.putGroups(gs.map { g ->
            GroupRow(
                kind = g.kind.name, bestId = g.bestId, newestId = g.newestId,
                memberIds = g.members.joinToString(",") { it.id.toString() },
                bytes = g.members.sumOf { it.size }, scanId = 0
            )
        })
    }

    suspend fun reload() {
        items = dao.items()
        val byId = items.associateBy { it.id }
        groups = dao.groups().mapNotNull { r ->
            val ms = r.memberIds.split(",").mapNotNull { byId[it.toLongOrNull()] }
            if (ms.size < 2) null else UiGroup(GroupKind.valueOf(r.kind), ms, r.bestId, r.newestId)
        }
        trashRows = dao.trash()
        logRows = dao.log()
    }

    LaunchedEffect(Unit) {
        reload()
        // A scan that the system killed before its last pass leaves pictures with no groups: the
        // user would see a full library and "٠ مكرر". Rebuild once here instead of asking again.
        if (items.isNotEmpty() && groups.isEmpty()) {
            rebuildGroups()
            reload()
        }
        if (!prefs.getBoolean("intro_seen", false)) {
            intro = true
            prefs.edit().putBoolean("intro_seen", true).apply()
        }
        // The switch in "about" promises a check when the app opens; this is the call it makes.
        // Nothing is downloaded or installed: the result is a line of text.
        if (UpdateCheck.autoOnOpen(ctx)) {
            UpdateCheck.check(ctx) { r ->
                if (r is UpdateLogic.Result.Newer) {
                    msg = "فيه إصدار أحدث (${r.version} / ${r.code}). افتح «عن التطبيق» للتفاصيل."
                }
            }
        }
    }

    val snapshot = remember(items, groups, trashRows) {
        val dup = groups.filter { it.kind == GroupKind.DUPLICATE }
        val ver = groups.filter { it.kind == GroupKind.VERSION }
        org.photocleaner.app.core.Snapshot(
            images = items.count { it.kind == "image" },
            videos = items.count { it.kind == "video" },
            docs = items.count { it.kind == "doc" },
            totalBytes = items.sumOf { it.size },
            dupGroups = dup.size,
            dupBytes = dup.sumOf { it.bytes },
            verGroups = ver.size,
            verBytes = ver.sumOf { it.bytes },
            savings = groups.sumOf { g -> g.members.filter { it.id !in g.protectedIds }.sumOf { it.size } },
            trashCount = trashRows.count { !it.restored },
            trashBytes = trashRows.filter { !it.restored }.sumOf { it.size },
            topFolders = items.groupBy { it.folder.ifBlank { "بدون مجلد" } }
                .map { e -> e.key to e.value.sumOf { it.size } }
                .sortedByDescending { it.second }.take(5),
            biggest = items.sortedByDescending { it.size }.take(5)
                .map { Triple(it.name, it.size, it.kind) },
            oldestName = items.minByOrNull { it.modified }?.name,
            oldestAt = items.minOfOrNull { it.modified } ?: 0L,
            newestName = items.maxByOrNull { it.modified }?.name,
            newestAt = items.maxOfOrNull { it.modified } ?: 0L
        )
    }

    fun startScan() {
        scanning = true
        prog = 0f
        quick = null
        scope.launch {
            val st = MediaScanner.scanImages(
                ctx, dao,
                onProgress = { d, t -> prog = if (t == 0) 1f else d.toFloat() / t },
                onQuick = { q -> quick = q }
            )
            reload()
            scanning = false
            msg = buildString {
                append("اتفحص ${st.scanned} صورة")
                append(" • مكرر: ${st.duplicates} مجموعة")
                append(" • نسخ: ${st.versions} مجموعة")
                if (st.failed > 0) append(" • ${st.failed} تعذّر قراءتها")
            }
        }
    }

    // Android 14 lets a user grant a hand-picked set of photos instead of the whole library. Asking
    // only for READ_MEDIA_IMAGES puts the app in compatibility mode: it scans those few pictures,
    // loses even them when it goes to the background, and says nothing. Asking for the selected-
    // photos permission too makes the partial grant a state we can name and show.
    val imagePerms: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun granted(p: String): Boolean =
        ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        val full = res[Manifest.permission.READ_MEDIA_IMAGES] == true ||
            res[Manifest.permission.READ_EXTERNAL_STORAGE] == true ||
            granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val partial = !full && (res[Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] == true ||
            (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)))
        partialAccess = partial
        when {
            full -> startScan()
            partial -> {
                msg = "أندرويد مديك الصور اللي اخترتها بس. الفحص هيمشي عليها، ولو عايز المكتبة كلها " +
                    "اضغط «فحص الصور» تاني واختار «السماح بالكل»."
                startScan()
            }
            else -> msg = "التطبيق محتاج صلاحية قراءة الصور عشان يفحصها"
        }
    }

    fun startVideoScan() {
        scanning = true
        prog = 0f
        scope.launch {
            val st = VideoScanner.scanVideos(ctx, dao) { d, t -> prog = if (t == 0) 1f else d.toFloat() / t }
            reload()
            scanning = false
            msg = buildString {
                append("اتفحص ${st.scanned} فيديو")
                append(" • مكرر: ${st.duplicates}")
                append(" • نسخ: ${st.versions}")
                if (st.failed > 0) append(" • ${st.failed} تعذّر قراءتها")
            }
        }
    }

    val videoPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
    else Manifest.permission.READ_EXTERNAL_STORAGE

    val videoPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startVideoScan() else msg = "من غير صلاحية الفيديو مش هقدر أفحصه. الصور شغالة عادي."
    }

    fun scanDocs(tree: Uri) {
        scanning = true
        prog = 0f
        scope.launch {
            DocScanner.addTree(ctx, tree)
            val st = DocScanner.scanTree(ctx, dao, tree) { d, t -> prog = if (t == 0) 1f else d.toFloat() / t }
            reload()
            scanning = false
            msg = "اتفحص ${st.scanned} مستند • مكرر: ${st.duplicates} • نسخ: ${st.versions}"
        }
    }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            scanDocs(uri)
        }
    }

    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val list = pending
            pending = emptyList()
            scope.launch {
                val ids = list.map { it.id }
                val trashed = TrashManager.trashedNow(ctx, ids)
                val now = System.currentTimeMillis()
                dao.putTrash(list.map {
                    TrashRow(
                        itemId = it.id, uri = it.uri, name = it.name, size = it.size,
                        fileHash = it.fileHash, originalPath = it.folder, deletedAt = now, kind = it.kind
                    )
                })
                dao.deleteItems(ids)
                dao.addLog(LogRow(at = now, action = "حذف للسلة", detail = "${list.size} صورة", bytes = list.sumOf { it.size }))
                val moved = list.sumOf { it.size }
                trashedTotal += moved
                prefs.edit().putLong("trashed_bytes", trashedTotal).apply()
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = (if (trashed.size == list.size)
                    "اتنقلت ${list.size} صورة لسلة المعرض (${bytes(ctx, moved)}). تقدر ترجعها من «السلة»."
                else "اتنقل ${trashed.size} للسلة، و${list.size - trashed.size} اتحذفوا نهائي (السلة مش مدعومة على الجهاز)") +
                    " • المساحة بتتفرّج لما تفضّي السلة أو تختار «فضّي المساحة دلوقتي»" + protectedNote
            }
        } else pending = emptyList()
    }

    var purgeConfirm by remember { mutableStateOf(false) }

    // The only path that gives the space back. Same system consent dialog as the trash request,
    // but the files leave the device instead of sitting in the trash for thirty days.
    val purgeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val list = pending
            pending = emptyList()
            scope.launch {
                val ids = list.map { it.id }
                val now = System.currentTimeMillis()
                dao.deleteItems(ids)
                dao.addLog(
                    LogRow(
                        at = now, action = "حذف نهائي",
                        detail = "${list.size} ملف", bytes = list.sumOf { it.size }
                    )
                )
                val gone = list.sumOf { it.size }
                purgedTotal += gone
                prefs.edit().putLong("purged_bytes", purgedTotal).apply()
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = "اتحذف ${list.size} ملف نهائي • فضّيت ${bytes(ctx, gone)} من مساحة الجهاز فعلًا" +
                    protectedNote
            }
        } else pending = emptyList()
    }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val rows = trashRows.filter { it.tid in trashSelected }
            scope.launch {
                val (good, bad) = TrashManager.verifyRestored(ctx, rows)
                dao.markRestored(rows.map { it.tid }, System.currentTimeMillis(), bad == 0)
                dao.addLog(
                    LogRow(
                        at = System.currentTimeMillis(), action = "استرجاع من السلة",
                        detail = "${rows.size} ملف، تحقق الهاش: $good سليم" + if (bad > 0) "، $bad مختلف" else "",
                        bytes = rows.sumOf { it.size }
                    )
                )
                reload()
                trashSelected = emptySet()
                msg = if (bad == 0) "رجعت ${rows.size} صورة، واتأكدنا إن الهاش مطابق للأصل"
                else "رجعت ${rows.size} صورة، بس $bad ملف هاشهم مش مطابق — راجعهم"
            }
        }
    }

    // The best and the newest of every group, from the stored groups themselves. One source of
    // truth for the protection: the delete path, the tiles and "select all" all read this.
    val protectedIds: Set<Long> = org.photocleaner.app.core.Protection.protectedIds(groups.map { it.core })
    val groupedIds: Set<Long> = groups.flatMap { g -> g.members.map { it.id } }.toSet()

    /** What a delete would actually move: the selection minus everything a group protects. */
    fun deletable(sel: Set<Long>): List<ScanItem> = items.filter { it.id in sel && it.id !in protectedIds }

    fun doDelete(permanent: Boolean = false) {
        val wanted = items.filter { it.id in selected }
        val allowed = org.photocleaner.app.core.Protection.deletable(
            wanted.map { it.id }, groups.map { it.core }
        )
        val chosen = wanted.filter { it.id in allowed }
        val protectedSkipped = wanted.size - chosen.size
        protectedNote =
            if (protectedSkipped > 0) " • اتخطى $protectedSkipped ملف محمي (النسخة اللي بنحتفظ بيها في مجموعته)" else ""
        confirmDelete = false
        purgeConfirm = false
        if (chosen.isEmpty()) {
            if (protectedSkipped > 0) {
                msg = "مفيش حاجة اتحذفت: كل اللي محدد هو النسخة اللي بنحتفظ بيها في مجموعته."
            }
            return
        }
        val docs = chosen.filter { it.kind == "doc" }
        val media = chosen.filter { it.kind != "doc" }
        scope.launch {
            var movedDocs = 0
            val failedDocs = ArrayList<String>()
            if (docs.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val rows = ArrayList<TrashRow>()
                for (d in docs) {
                    val newUri = withContext(Dispatchers.IO) { DocTrash.move(ctx, d) }
                    if (newUri != null) {
                        movedDocs++
                        rows.add(
                            TrashRow(
                                itemId = d.id, uri = newUri, name = d.name, size = d.size,
                                fileHash = d.fileHash, originalPath = d.folder, deletedAt = now, kind = "doc"
                            )
                        )
                    } else failedDocs.add(d.name)
                }
                if (rows.isNotEmpty()) {
                    dao.putTrash(rows)
                    dao.deleteItems(rows.map { it.itemId })
                    dao.addLog(
                        LogRow(
                            at = now, action = "نقل مستندات لسلة التطبيق",
                            detail = "${rows.size} ملف", bytes = rows.sumOf { it.size }
                        )
                    )
                }
            }
            if (media.isNotEmpty()) {
                val prep = TrashManager.prepare(ctx, media)
                if (prep.ok.isEmpty()) {
                    rebuildGroups()
                    reload()
                    selected = emptySet()
                    msg = "اتنقل $movedDocs مستند لسلة التطبيق" +
                        (if (failedDocs.isNotEmpty()) "، وفشل ${failedDocs.size}" else "") +
                        (if (prep.skipped.isNotEmpty()) " • اتخطى ${prep.skipped.first()}" else "") +
                        protectedNote
                    return@launch
                }
                for (it in prep.ok) TrashThumbs.save(ctx, it.id, it.uri)
                pending = prep.ok
                val uris = prep.ok.map { Uri.parse(it.uri) }
                val request = if (permanent) TrashManager.deleteRequest(ctx, uris)
                else TrashManager.trashRequest(ctx, uris)
                val intent = IntentSenderRequest.Builder(request).build()
                if (permanent) purgeLauncher.launch(intent) else trashLauncher.launch(intent)
            } else {
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = "اتنقل $movedDocs مستند لسلة التطبيق داخل نفس المجلد. ترجّعهم من «السلة»." +
                    (if (failedDocs.isNotEmpty()) " فشل ${failedDocs.size}: ${failedDocs.first()}" else "") +
                    protectedNote
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            msg = "بقرأ الصورة المرجعية…"
            val bmp = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.loadThumbnail(uri, Size(640, 640), null)
                } catch (e: Exception) {
                    null
                }
            }
            if (bmp == null) {
                msg = "تعذّر قراءة الصورة المرجعية"
                return@launch
            }
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val pixels = Pixels(bmp.width, bmp.height, px)
            val q = QualityScorer.of(pixels, bmp.width, bmp.height)
            val fh = withContext(Dispatchers.IO) { MediaScanner.sha256(ctx, uri) }
            val ref = Item(
                id = -1, w = bmp.width, h = bmp.height, hash = Signals.dHash(pixels),
                hist = Signals.histogram(pixels), lum = Signals.lumaHistogram(pixels),
                takenAt = 0, modified = System.currentTimeMillis(), quality = q.total, size = 0,
                fileHash = fh, q = q,
                struct = Signals.structure(pixels), shot = Signals.looksLikeScreenshot(pixels)
            )
            val windows = Signals.windowHashes(pixels)
            if (items.none { it.kind == "image" }) {
                msg = "لسه مفيش فحص محفوظ — بفحص صورك الأول وبعد كده بدوّر"
                scanning = true
                MediaScanner.scanImages(
                    ctx, dao,
                    onProgress = { d, t -> prog = if (t == 0) 1f else d.toFloat() / t }
                )
                reload()
                scanning = false
            }
            val pool = items.filter { it.kind == "image" }
            if (pool.isEmpty()) {
                msg = "مفيش صور متاحة للبحث. لازم صلاحية قراءة الصور وفحص ناجح الأول."
                return@launch
            }
            val hits = Matcher.referenceMatches(ref, windows, pool.map { it.toCore() })
            if (hits.isEmpty()) {
                msg = "مفيش صور قريبة من المرجع في ${pool.size} صورة مفحوصة. جرّب صورة أوضح أو أقرب للون اللي بتدوّر عليه."
            } else {
                val members = hits.mapNotNull { h -> pool.firstOrNull { it.id == h.item.id } }
                refGroup = UiGroup(
                    GroupKind.VERSION, members,
                    members.maxByOrNull { it.quality }!!.id,
                    members.maxByOrNull { it.modified }!!.id
                )
                refScores = hits.associate { it.item.id to it.score }
                refExact = hits.filter { it.exact }.map { it.item.id }.toSet()
            }
        }
    }

    /** One place that turns a section name into the right screen or picker. */
    fun openTarget(target: String) {
        when {
            target == "ref" -> pickLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
            target.startsWith("lib:") -> {
                libraryMode = target.removePrefix("lib:")
                screen = "library"
            }
            else -> screen = target
        }
    }

    val nowMs = System.currentTimeMillis()
    val shown = remember(items, filter) { items.filter { filter.matches(it, nowMs) } }
    val shownIds = remember(shown) { shown.map { it.id }.toHashSet() }
    val shownGroups = remember(groups, shownIds) {
        groups.mapNotNull { g ->
            val ms = g.members.filter { it.id in shownIds }
            if (ms.size < 2) null else g.copy(members = ms)
        }
    }
    val folderNames = remember(items) {
        items.map { it.folder }.filter { it.isNotBlank() }.distinct().take(30)
    }
    // The buckets the Cleaning tab leads with, all read straight off the scan.
    val shotsList = remember(items) { items.filter { it.shot }.sortedByDescending { it.modified } }
    val blurryList = remember(items) {
        items.filter { it.kind == "image" && !it.shot && it.qSharp < 0.30 }.sortedBy { it.qSharp }
    }
    val bigVideoList = remember(items) {
        items.filter { it.kind == "video" }.sortedByDescending { it.size }
    }

    if (showFilters) {
        FilterSheet(filter, folderNames, { filter = it }, { showFilters = false })
    }

    // The four destinations of the bottom bar. Sub-screens (a group list, a comparison, the
    // about pages) are full screens with a back button and no bar, as Android's guidance asks.
    val tabScreens = setOf("home", "clean", "library", "trash")
    val currentTab = when (screen) {
        "clean", "dup", "ver", "shots", "blurry", "bigvideo" -> 1
        "library", "images", "video", "docs" -> 2
        "trash" -> 3
        else -> 0
    }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            if (screen in tabScreens) {
                NavigationBar(containerColor = CardBg, tonalElevation = 2.dp) {
                    NavItem("الرئيسية", Icons.Filled.Home, currentTab == 0) { screen = "home"; selected = emptySet() }
                    NavItem("التنظيف", Icons.Filled.Star, currentTab == 1) { screen = "clean"; selected = emptySet() }
                    NavItem("المكتبة", Icons.Filled.List, currentTab == 2) { screen = "library"; selected = emptySet() }
                    NavItem("السلة", Icons.Filled.Delete, currentTab == 3) { screen = "trash"; selected = emptySet() }
                }
            }
        },
        topBar = {
            Box(Modifier.fillMaxWidth().background(Navy).padding(14.dp, 30.dp, 14.dp, 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (screen != "home") {
                        TextButton(onClick = { screen = "home"; selected = emptySet() }) {
                            Text("رجوع", color = Gold, fontSize = 12.sp)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("منظف الملفات", color = Gold, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "إدارة وتنظيف الملفات الذكي — لا حذف تلقائي، كل حذف بموافقتك",
                            color = Color(0xFFBFD0EA), fontSize = 10.sp
                        )
                    }
                    TextButton(onClick = { showFilters = true }) {
                        Text(
                            if (filter.active == 0) "فلاتر" else "فلاتر (${filter.active})",
                            color = Gold, fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = onTheme) { Text(if (dark) "فاتح" else "داكن", color = Gold, fontSize = 12.sp) }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            filterSummary(filter, shown.size, items.size)?.let {
                Text(it, fontSize = 10.sp, color = Navy, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            when (screen) {
                "about" -> AboutScreen(onBack = { screen = "home" })
                "support" -> SupportScreen(onBack = { screen = "home" })
                "faq" -> FaqScreen(onBack = { screen = "home" })
                "legal" -> LegalScreen(onBack = { screen = "home" }, onOpen = { screen = it })
                "privacy" -> PrivacyScreen(onBack = { screen = "legal" })
                "terms" -> TermsScreen(onBack = { screen = "legal" })
                "home" -> HomeScreen(
                    items, groups, trashRows, scanning, prog, trashedTotal, purgedTotal, quick,
                    partialAccess,
                    onScanImages = { permLauncher.launch(imagePerms) },
                    onScanVideo = { videoPermLauncher.launch(videoPerm) },
                    onPickDocs = { treeLauncher.launch(null) },
                    onOpen = { target -> openTarget(target) }
                )
                "dup" -> GroupList(
                    groups = shownGroups.filter { it.kind == GroupKind.DUPLICATE },
                    selected = selected,
                    excluded = excluded,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { g ->
                        val ex = excluded[g.key] ?: emptySet()
                        val safe = g.members.filter { it.id !in g.protectedIds && it.id !in ex }.map { it.id }.toSet()
                        selected = selected + safe
                    },
                    onClear = { g -> selected = selected - g.members.map { it.id }.toSet() },
                    onDelete = { confirmDelete = true },
                    onPreview = { preview = it },
                    onToggleExclude = { g, id -> excluded = toggleExcluded(excluded, g, id) { selected = selected - id } },
                    onOpen = { compare = it },
                    emptyText = "مفيش نسخ مطابقة بالبايت"
                )
                "ver" -> GroupList(
                    groups = shownGroups.filter { it.kind == GroupKind.VERSION },
                    selected = selected,
                    excluded = excluded,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { g ->
                        val ex = excluded[g.key] ?: emptySet()
                        val safe = g.members.filter { it.id !in g.protectedIds && it.id !in ex }.map { it.id }.toSet()
                        selected = selected + safe
                    },
                    onClear = { g -> selected = selected - g.members.map { it.id }.toSet() },
                    onDelete = { confirmDelete = true },
                    onPreview = { preview = it },
                    onToggleExclude = { g, id -> excluded = toggleExcluded(excluded, g, id) { selected = selected - id } },
                    onOpen = { compare = it },
                    emptyText = "مفيش نسخ مختلفة من نفس الصور"
                )
                "images" -> PhotoGrid(
                    shown.filter { it.kind == "image" }, selected, sort, { sort = it },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "image" && it.id in groupedIds && it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "video" -> VideoGrid(
                    shown.filter { it.kind == "video" }, selected,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "video" && it.id in groupedIds && it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "docs" -> DocsScreen(
                    shown.filter { it.kind == "doc" }, selected,
                    onPickFolder = { treeLauncher.launch(null) },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "doc" && it.id in groupedIds && it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() }
                )
                "trash" -> TrashScreen(trashRows, trashSelected, { tid ->
                    trashSelected = if (tid in trashSelected) trashSelected - tid else trashSelected + tid
                }, {
                    val rows = trashRows.filter { it.tid in trashSelected }
                    val docRows = rows.filter { it.kind == "doc" }
                    val mediaRows = rows.filter { it.kind != "doc" }
                    if (docRows.isNotEmpty()) {
                        scope.launch {
                            var ok = 0
                            for (r in docRows) {
                                if (withContext(Dispatchers.IO) { DocTrash.restore(ctx, r) }) ok++
                            }
                            dao.markRestored(docRows.map { it.tid }, System.currentTimeMillis(), ok == docRows.size)
                            dao.addLog(
                                LogRow(
                                    at = System.currentTimeMillis(), action = "استرجاع مستندات",
                                    detail = "$ok من ${docRows.size} رجعوا لمكانهم", bytes = docRows.sumOf { it.size }
                                )
                            )
                            reload()
                            trashSelected = emptySet()
                            msg = "رجعت $ok مستند لمكانه الأصلي" + if (ok < docRows.size) "، و${docRows.size - ok} فشل" else ""
                        }
                    }
                    if (mediaRows.isNotEmpty()) {
                        restoreLauncher.launch(
                            IntentSenderRequest.Builder(
                                TrashManager.untrashRequest(ctx, mediaRows.map { Uri.parse(it.uri) })
                            ).build()
                        )
                    }
                })
                "log" -> LogScreen(logRows)
                "clean" -> CleanScreen(
                    savings = snapshot.savings,
                    scanned = items.isNotEmpty(),
                    dupGroups = groups.count { it.kind == GroupKind.DUPLICATE },
                    dupBytes = groups.filter { it.kind == GroupKind.DUPLICATE }.sumOf { it.bytes },
                    verGroups = groups.count { it.kind == GroupKind.VERSION },
                    verBytes = groups.filter { it.kind == GroupKind.VERSION }.sumOf { it.bytes },
                    shotsCount = shotsList.size,
                    shotsBytes = shotsList.sumOf { it.size },
                    blurryCount = blurryList.size,
                    blurryBytes = blurryList.sumOf { it.size },
                    bigVideoCount = bigVideoList.size,
                    bigVideoBytes = bigVideoList.sumOf { it.size },
                    onOpen = { target -> openTarget(target) }
                )
                "library" -> Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SegChip("صور", libraryMode == "image") { libraryMode = "image" }
                        SegChip("فيديو", libraryMode == "video") { libraryMode = "video" }
                        SegChip("مستندات", libraryMode == "doc") { libraryMode = "doc" }
                    }
                    when (libraryMode) {
                        "video" -> VideoGrid(
                            shown.filter { it.kind == "video" }, selected,
                            onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                            onSelectAll = {
                                selected = shown.filter { it.kind == "video" && it.id in groupedIds && it.id !in protectedIds }
                                    .map { it.id }.toSet()
                            },
                            onClear = { selected = emptySet() },
                            onOpen = { compare = it }
                        )
                        "doc" -> DocsScreen(
                            shown.filter { it.kind == "doc" }, selected,
                            onPickFolder = { treeLauncher.launch(null) },
                            onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                            onSelectAll = {
                                selected = shown.filter { it.kind == "doc" && it.id in groupedIds && it.id !in protectedIds }
                                    .map { it.id }.toSet()
                            },
                            onClear = { selected = emptySet() }
                        )
                        else -> PhotoGrid(
                            shown.filter { it.kind == "image" }, selected, sort, { sort = it },
                            onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                            onSelectAll = {
                                selected = shown.filter { it.kind == "image" && it.id in groupedIds && it.id !in protectedIds }
                                    .map { it.id }.toSet()
                            },
                            onClear = { selected = emptySet() },
                            onOpen = { compare = it }
                        )
                    }
                }
                "shots" -> PhotoGrid(
                    shotsList, selected, sort, { sort = it },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shotsList.filter { it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "blurry" -> PhotoGrid(
                    blurryList, selected, sort, { sort = it },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = blurryList.filter { it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "bigvideo" -> VideoGrid(
                    bigVideoList, selected,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = bigVideoList.filter { it.id !in protectedIds }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "account" -> AccountScreen(
                    signedInAs = null,
                    onSignIn = {
                        msg = "تسجيل الدخول بجوجل محتاج معرّف OAuth من المطوّر ولسه مش مضاف. " +
                            "التطبيق شغال بالكامل من غيره، ومفيش حاجة بتترفع."
                    },
                    onSignOut = {},
                    onBack = { screen = "home" }
                )
                else -> ChatScreen(snapshot)
            }
            val deletableNow = deletable(selected)
            if (deletableNow.isNotEmpty() && screen != "trash" && screen != "home" && screen != "clean" && screen != "account") {
                val chosen = deletableNow
                Button(
                    onClick = { confirmDelete = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                    modifier = Modifier.fillMaxWidth().padding(10.dp)
                ) { Text("احذف المحدد (${chosen.size}) • ${bytes(ctx, chosen.sumOf { it.size })}") }
            }
        }
    }

    if (intro) {
        AlertDialog(
            onDismissRequest = { intro = false },
            title = { Text("إدارة وتنظيف الملفات الذكي") },
            text = {
                Column {
                    Text("التطبيق بيلاقي الملفات المكررة والنسخ المختلفة في الصور والفيديو والمستندات، وبيختار الأفضل جودة، وبيحذف للسلة بعد موافقتك بس.", fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("مفيش حذف تلقائي، ومفيش رفع لأي ملف. كل الشغل على جهازك.", fontSize = 12.sp, color = Color.Gray)
                }
            },
            confirmButton = { TextButton(onClick = { intro = false }) { Text("تمام") } }
        )
    }

    if (confirmDelete) {
        val chosen = deletable(selected)
        val loose = chosen.count { it.id !in groupedIds }
        val supported = remember { TrashManager.trashSupported(ctx) }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("تأكيد الحذف") },
            text = {
                Column {
                    Text("هتتنقل ${chosen.size} صورة لسلة المعرض (${bytes(ctx, chosen.sumOf { it.size })}).")
                    Spacer(Modifier.height(6.dp))
                    Text("مش هتتحذف نهائي، وتقدر ترجعها من «السلة».",
                        fontSize = 12.sp, color = Good)
                    if (loose > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text("منهم $loose ملف مش داخل أي مجموعة — مش مكرر ولا نسخة. متأكد؟",
                            fontSize = 12.sp, color = Gold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("كل مجموعة بنحتفظ منها بنسخة واحدة على الأقل — الباقي هو اللي بيتحذف.",
                        fontSize = 11.sp, color = Color.Gray)
                    if (!supported) {
                        Spacer(Modifier.height(6.dp))
                        Text("تحذير: الجهاز ده مش بيدعم سلة المعرض — الحذف هيكون نهائي.",
                            fontSize = 12.sp, color = Danger)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { doDelete(false) }) { Text("انقل للسلة", color = Navy) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmDelete = false; purgeConfirm = true }) {
                        Text("فضّي المساحة (نهائي)", color = Danger, fontSize = 12.sp)
                    }
                    TextButton(onClick = { confirmDelete = false }) { Text("إلغاء") }
                }
            }
        )
    }

    if (purgeConfirm) {
        val chosen = deletable(selected)
        AlertDialog(
            onDismissRequest = { purgeConfirm = false },
            title = { Text("حذف نهائي — مفيش رجعة") },
            text = {
                Column {
                    Text("هيتحذف ${chosen.size} ملف نهائي (${bytes(ctx, chosen.sumOf { it.size })}).")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "ده الحذف الوحيد اللي بيفضّي مساحة الجهاز فعلًا. الملفات مش هتروح للسلة " +
                            "ومش هينفع ترجعها.",
                        fontSize = 12.sp, color = Danger
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("لو مش متأكد، ارجع واختار «انقل للسلة».", fontSize = 11.sp, color = Color.Gray)
                }
            },
            confirmButton = {
                TextButton(onClick = { purgeConfirm = false; doDelete(true) }) {
                    Text("احذف نهائي", color = Danger)
                }
            },
            dismissButton = { TextButton(onClick = { purgeConfirm = false }) { Text("إلغاء") } }
        )
    }

    refGroup?.let { g ->
        AlertDialog(
            onDismissRequest = { refGroup = null },
            title = { Text("شبيه الصورة المرجعية (${g.members.size})") },
            text = {
                Column(Modifier.heightIn(max = 380.dp)) {
                    LazyColumn {
                        listItems(g.members) { m ->
                            PhotoRow(m, refScores[m.id], m.id in refExact)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    selected = g.members.filter { it.id != g.bestId }.map { it.id }.toSet()
                    refGroup = null
                    screen = "ver"
                }) { Text("حددهم") }
            },
            dismissButton = { TextButton(onClick = { refGroup = null }) { Text("إغلاق") } }
        )
    }

    compare?.let { CompareDialog(it) { compare = null } }

    preview?.let { g ->
        SideBySideDialog(
            g = g,
            excluded = excluded[g.key] ?: emptySet(),
            onToggleExclude = { id -> excluded = toggleExcluded(excluded, g, id) { selected = selected - id } },
            onDelete = { list ->
                preview = null
                if (list.isEmpty()) msg = "مفيش حاجة متبقية للحذف — كل صور المجموعة مستبعدة أو محمية"
                else {
                    selected = list.map { it.id }.toSet()
                    confirmDelete = true
                }
            },
            onOpen = { compare = it },
            onClose = { preview = null }
        )
    }

    msg?.let {
        AlertDialog(
            onDismissRequest = { msg = null },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { msg = null }) { Text("تمام") } }
        )
    }
}

@Composable
private fun PhotoRow(m: ScanItem, score: Int? = null, exact: Boolean = false) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.name, fontSize = 12.sp, maxLines = 1)
            Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)} • جودة ${(m.quality * 100).toInt()}٪", fontSize = 10.sp, color = Color.Gray)
            if (score != null) Text(
                if (exact) "مطابق بالبايت • 100٪" else "تشابه $score٪",
                fontSize = 10.sp, color = if (score >= 60) Good else Color.Gray
            )
        }
        Text(dayTime(m.modified), fontSize = 10.sp, color = Color.Gray)
    }
}



@Composable
private fun GroupList(
    groups: List<UiGroup>, selected: Set<Long>, excluded: Map<String, Set<Long>>,
    onToggle: (Long) -> Unit,
    onSelectAll: (UiGroup) -> Unit, onClear: (UiGroup) -> Unit, onDelete: () -> Unit,
    onPreview: (UiGroup) -> Unit, onToggleExclude: (UiGroup, Long) -> Unit,
    onOpen: (ScanItem) -> Unit, emptyText: String
) {
    if (groups.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = Color.Gray, fontSize = 13.sp)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        listItems(groups) { g ->
            GroupCard(
                g = g,
                selected = selected,
                excluded = excluded[g.key] ?: emptySet(),
                onToggle = onToggle,
                onSelectAll = { onSelectAll(g) },
                onClear = { onClear(g) },
                onDelete = onDelete,
                onPreview = { onPreview(g) },
                onOpen = onOpen
            )
        }
    }
}

@Composable
private fun PhotoGrid(
    items: List<ScanItem>, selected: Set<Long>, sort: Int, onSort: (Int) -> Unit,
    onToggle: (Long) -> Unit, onSelectAll: () -> Unit, onClear: () -> Unit, onOpen: (ScanItem) -> Unit
) {
    val sorted = when (sort) {
        1 -> items.sortedByDescending { it.size }
        2 -> items.sortedByDescending { it.quality }
        else -> items.sortedByDescending { it.modified }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("الأحدث", "الأكبر", "الأفضل جودة").forEachIndexed { i, label ->
                Text(
                    label, fontSize = 11.sp,
                    color = if (sort == i) Navy else Color.Gray,
                    modifier = Modifier.padding(end = 10.dp).clickable { onSort(i) }
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = 11.sp) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = 11.sp) }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3), modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(sorted, key = { it.id }) { m ->
                PhotoTile(m, m.id in selected, false, false, false, { onToggle(m.id) }, { onOpen(m) })
            }
        }
    }
}

@Composable
private fun VideoGrid(
    videos: List<ScanItem>, selected: Set<Long>,
    onToggle: (Long) -> Unit, onSelectAll: () -> Unit, onClear: () -> Unit, onOpen: (ScanItem) -> Unit
) {
    val ctx = LocalContext.current
    if (videos.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("مفيش فيديوهات مفحوصة. اضغط «افحص الفيديو» من نظرة عامة.", color = Color.Gray, fontSize = 13.sp)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${videos.size} فيديو • ${bytes(ctx, videos.sumOf { it.size })}", fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = 11.sp) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = 11.sp) }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(videos, key = { it.id }) { m ->
                Column(Modifier.clickable { onToggle(m.id) }) {
                    PhotoTile(m, m.id in selected, false, false, false, { onToggle(m.id) }, { onOpen(m) })
                    Text(durationText(m.durationMs), fontSize = 10.sp, color = Navy)
                }
            }
        }
    }
}

private fun durationText(ms: Long): String {
    if (ms <= 0) return "—"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun DocsScreen(
    docs: List<ScanItem>, selected: Set<Long>, onPickFolder: () -> Unit,
    onToggle: (Long) -> Unit, onSelectAll: () -> Unit, onClear: () -> Unit
) {
    val ctx = LocalContext.current
    var showExcl by remember { mutableStateOf(false) }
    var newExcl by remember { mutableStateOf("") }
    var exclusions by remember { mutableStateOf(DocScanner.exclusions(ctx)) }
    if (showExcl) {
        AlertDialog(
            onDismissRequest = { showExcl = false },
            title = { Text("استبعاد من الفحص") },
            text = {
                Column(Modifier.heightIn(max = 380.dp)) {
                    Text("أي مجلد أو ملف اسمه فيه الكلمة دي هيتخطى أثناء الفحص.", fontSize = 11.sp, color = Color.Gray)
                    OutlinedTextField(
                        value = newExcl, onValueChange = { newExcl = it },
                        label = { Text("اسم مجلد أو جزء من الاسم", fontSize = 11.sp) },
                        singleLine = true
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn {
                        listItems(exclusions) { e ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(e, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    DocScanner.removeExclusion(ctx, e)
                                    exclusions = DocScanner.exclusions(ctx)
                                }) { Text("شيل", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newExcl.isNotBlank()) {
                        DocScanner.addExclusion(ctx, newExcl)
                        exclusions = DocScanner.exclusions(ctx)
                        newExcl = ""
                    }
                }) { Text("ضيف") }
            },
            dismissButton = { TextButton(onClick = { showExcl = false }) { Text("إغلاق") } }
        )
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onPickFolder) { Text("اختار مجلد") }
            TextButton(onClick = { showExcl = true }) { Text("استبعاد", fontSize = 11.sp) }
            Spacer(Modifier.width(8.dp))
            Text(
                "${docs.size} مستند • ${bytes(ctx, docs.sumOf { it.size })}",
                fontSize = 12.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = 11.sp) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = 11.sp) }
        }
        Text(
            "المستندات بتتفحص جوه المجلد اللي تختاره بس (منتقي النظام). الحذف بينقلها لسلة داخلية في نفس المجلد، وترجعها من «السلة».",
            fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 10.dp)
        )
        if (docs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("مفيش مستندات مفحوصة بعد — اختار مجلد", color = Color.Gray, fontSize = 13.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                listItems(docs) { d ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onToggle(d.id) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = d.id in selected, onCheckedChange = { onToggle(d.id) })
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontSize = 12.sp, maxLines = 1)
                            Text("${bytes(ctx, d.size)} • ${dayTime(d.modified)}", fontSize = 10.sp, color = Color.Gray)
                            if (d.fileHash != null) Text("SHA-256 ${d.fileHash.take(12)}…", fontSize = 9.sp, color = Color.Gray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashScreen(
    rows: List<TrashRow>, selected: Set<Long>, onToggle: (Long) -> Unit, onRestore: () -> Unit
) {
    val ctx = LocalContext.current
    var view by remember { mutableStateOf<TrashRow?>(null) }
    val active = rows.filter { !it.restored }
    if (active.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("السلة فاضية", color = Color.Gray)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            "دي سلة التطبيق: بتحتفظ بسجل كل ملف اتنقل لسلة المعرض مع هاشه وصورة مصغّرة. اضغط على أي عنصر تشوف الصورة كاملة.",
            fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(10.dp)
        )
        LazyColumn(Modifier.weight(1f)) {
            listItems(active) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { view = r }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = r.tid in selected, onCheckedChange = { onToggle(r.tid) })
                    TrashThumb(r)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(r.name, fontSize = 12.sp, maxLines = 1)
                        Text("${bytes(ctx, r.size)} • اتحذف ${dayTime(r.deletedAt)}", fontSize = 10.sp, color = Color.Gray)
                        Text("مكانه: ${r.originalPath ?: "—"}", fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
        Button(
            onClick = onRestore, enabled = selected.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(10.dp)
        ) { Text("رجّع المحدد (${selected.size})") }
    }
    view?.let { r -> TrashViewer(r) { view = null } }
}

/** One trash row: the cached picture, or the media row itself, never just a file name. */
@Composable
private fun TrashThumb(r: TrashRow) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, r.tid) {
        value = withContext(Dispatchers.IO) {
            try {
                val f = TrashThumbs.file(ctx, r.itemId)
                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)
                else ctx.contentResolver.loadThumbnail(Uri.parse(r.uri), Size(200, 200), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE7ECF5)),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(if (r.kind == "doc") "ملف" else "—", fontSize = 10.sp, color = Color.Gray)
    }
}

/** The whole picture of one trashed file, with what it was and where it came from. */
@Composable
private fun TrashViewer(r: TrashRow, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, r.tid) {
        value = withContext(Dispatchers.IO) {
            try {
                val f = TrashThumbs.file(ctx, r.itemId)
                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)
                else ctx.contentResolver.loadThumbnail(Uri.parse(r.uri), Size(1400, 1400), null)
            } catch (e: Exception) {
                null
            }
        }
    }
    Dialog(onDismissRequest = onClose) {
        Card {
            Column(Modifier.padding(10.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(360.dp).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val b = bmp
                    if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else Text("مفيش معاينة متاحة للملف ده", color = Color.White, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(r.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2)
                Text("${bytes(ctx, r.size)} • اتحذف ${dayTime(r.deletedAt)}", fontSize = 11.sp)
                Text("مكانه الأصلي: ${r.originalPath ?: "—"}", fontSize = 11.sp, color = Color.Gray)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        try {
                            val mime = if (r.kind == "video") "video/*" else "image/*"
                            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(r.uri), mime)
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

@Composable
private fun LogScreen(rows: List<LogRow>) {
    val ctx = LocalContext.current
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("مفيش عمليات لسه", color = Color.Gray)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        listItems(rows) { r ->
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                Row {
                    Text(r.action, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(dayTime(r.at), fontSize = 10.sp, color = Color.Gray)
                }
                Text(r.detail, fontSize = 11.sp, color = Color.DarkGray)
                if (r.bytes > 0) Text(bytes(ctx, r.bytes), fontSize = 10.sp, color = Navy)
            }
        }
    }
}

/** Adds or removes one member of a group from the excluded set, and drops it from the selection. */
private fun toggleExcluded(
    map: Map<String, Set<Long>>,
    g: UiGroup,
    id: Long,
    onExcluded: () -> Unit
): Map<String, Set<Long>> {
    val cur = map[g.key] ?: emptySet()
    val next = if (id in cur) cur - id else cur + id
    if (id in next) onExcluded()
    return map + (g.key to next)
}

/** One destination in the bottom bar. Text and icon only, so it reads at any font scale. */
@Composable
private fun RowScope.NavItem(
    label: String,
    icon: ImageVector,
    selectedNow: Boolean,
    onClick: () -> Unit
) {
    NavigationBarItem(
        selected = selectedNow,
        onClick = onClick,
        icon = { Icon(icon, contentDescription = label) },
        label = { Text(label, fontSize = 11.sp) },
        alwaysShowLabel = true
    )
}
