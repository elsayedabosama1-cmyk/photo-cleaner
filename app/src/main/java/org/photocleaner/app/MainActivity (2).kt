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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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

/** Android 16 accepts at most this many uris in one trash or delete request. */
private const val MAX_TRASH_PER_REQUEST = 2000

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var dark by remember { mutableStateOf(false) }
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                // خط عربي واحد لكل النصوص: مش بنسيب خط الجهاز يحدد الشكل
                LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = DsFont.family)
            ) {
                MaterialTheme(
                    colorScheme = if (dark)
                        darkColorScheme(
                            primary = Gold, secondary = Navy,
                            background = DsColor.darkBg, surface = DsColor.darkSurface,
                            onBackground = DsColor.darkText, onSurface = DsColor.darkText,
                            outline = DsColor.borderControlDark, outlineVariant = DsColor.border
                        )
                    else lightColorScheme(
                        primary = Navy, secondary = Gold,
                        background = Bg, surface = CardBg,
                        onBackground = DsColor.text, onSurface = DsColor.text,
                        outline = DsColor.borderControlLight, outlineVariant = DsColor.border
                    )
                ) { App(dark = dark, onTheme = { dark = !dark }) }
            }
        }
    }
}


/**
 * 1.12: عدّاد «اتحرر فعلًا» كان قبل كده بيتغذى من النقل لسلة المعرض، فكل قيمة اتكتبت قبل التحديث
 * ده بتزوّد الرقم عن الحقيقة. بيتصفّر مرة واحدة (العلامة بتمنع التكرار)، وبعدها بيبدأ من رقم حقيقي.
 */
private fun resetStaleFreedTotal(prefs: android.content.SharedPreferences) {
    if (!prefs.getBoolean("freed_bytes_reset_1_12", false)) {
        prefs.edit().putLong("freed_bytes", 0L).putBoolean("freed_bytes_reset_1_12", true).apply()
    }
}

@Composable
fun App(dark: Boolean, onTheme: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { AppDb.of(ctx).dao() }
    val prefs = remember {
        ctx.getSharedPreferences("pc_app", android.content.Context.MODE_PRIVATE)
            .also { resetStaleFreedTotal(it) }
    }
    // What the app has already freed for the user, kept across restarts so the number only grows.
    var freedTotal by remember { mutableStateOf(prefs.getLong("freed_bytes", 0L)) }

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
    // What the system is letting us see, kept live: a partial grant, or a grant taken back in
    // settings, changes what the scan can find and the screen has to say so.
    var imgAccess by remember { mutableStateOf(Perms.images(ctx)) }
    var vidAccess by remember { mutableStateOf(Perms.videos(ctx)) }
    // Photos the user excluded, read from the database so a rescan cannot offer them again.
    var ignored by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // An unfinished scan: how many were analysed of how many. Null when the last scan finished.
    var incomplete by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var lastScanDone by remember { mutableStateOf(0L) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                imgAccess = Perms.images(ctx)
                vidAccess = Perms.videos(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<List<ScanItem>>(emptyList()) }
    // الحذف النهائي: تأكيد منفصل وقائمة منفصلة، عشان مايتلخبطش مع النقل للسلة.
    var confirmPurge by remember { mutableStateOf(false) }
    var pendingPurge by remember { mutableStateOf<List<ScanItem>>(emptyList()) }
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

    /** The excluded set the screens read, built from the persisted ids and the groups on screen. */
    val excluded: Map<String, Set<Long>> = remember(groups, ignored) {
        if (ignored.isEmpty()) emptyMap()
        else groups.mapNotNull { g ->
            val ids = g.members.map { it.id }.filter { it in ignored }.toSet()
            if (ids.isEmpty()) null else g.key to ids
        }.toMap()
    }

    fun toggleIgnore(id: Long) {
        scope.launch {
            if (id in ignored) {
                dao.unignore(id)
                ignored = ignored - id
            } else {
                dao.ignore(listOf(IgnoredRow(id, System.currentTimeMillis())))
                ignored = ignored + id
            }
            selected = selected - id
        }
    }

    suspend fun refreshIncomplete() {
        val st = dao.state()
        incomplete = if (st != null && !st.done && st.scanned > 0) st.scanned to st.total else null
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
        ignored = dao.ignoredIds().toSet()
        refreshIncomplete()
    }

    LaunchedEffect(Unit) {
        reload()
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

    // The scan runs in a service; this is how the screens hear about it and about its end.
    val scanUi by ScanBus.state.collectAsState()
    LaunchedEffect(scanUi) {
        scanning = scanUi.running
        if (scanUi.total > 0) prog = (scanUi.done.toFloat() / scanUi.total).coerceIn(0f, 1f)
        if (!scanUi.running && scanUi.finishedAt > 0 && scanUi.finishedAt != lastScanDone) {
            lastScanDone = scanUi.finishedAt
            selected = emptySet()
            reload()
            if (scanUi.failed) msg = "الفحص وقف قبل ما يخلص. اللي اتفحص محفوظ — اضغط «كمّل الفحص»."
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
            // Two numbers, not one. Byte-identical copies are certain; similar-looking versions are
            // a suggestion the user has to look at. Adding them together is what let the headline
            // number promise space the user could not trust.
            savings = groups.filter { it.kind == GroupKind.DUPLICATE }
                .sumOf { g -> g.members.filter { it.id !in g.protectedIds }.sumOf { it.size } },
            suspectSavings = groups.filter { it.kind == GroupKind.VERSION }
                .sumOf { g -> g.members.filter { it.id !in g.protectedIds }.sumOf { it.size } },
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

    fun beginImages() {
        prog = 0f
        ScanService.start(ctx, ScanService.KIND_IMAGES)
    }

    fun beginVideos() {
        prog = 0f
        ScanService.start(ctx, ScanService.KIND_VIDEOS)
    }

    // One request for the whole set: on Android 14+ the answer can be "these few photos", which
    // arrives as READ_MEDIA_VISUAL_USER_SELECTED and is read as partial access, not as a refusal.
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        imgAccess = Perms.images(ctx)
        vidAccess = Perms.videos(ctx)
        when (imgAccess) {
            Access.FULL -> beginImages()
            Access.PARTIAL -> {
                msg = "النظام سامح بالصور اللي اخترتها بس، فالفحص هيمشي عليها. " +
                    "لو عايز المكتبة كلها: «اسمح بالكل» من البانر في الرئيسية."
                beginImages()
            }
            Access.NONE -> msg = "من غير صلاحية قراءة الصور مفيش حاجة تتفحص. " +
                "جرّب «اسمح بالكل» تاني، أو افتح إعدادات التطبيق."
        }
    }

    fun askAccess() {
        permLauncher.launch(Perms.requested())
    }

    fun startScan() {
        imgAccess = Perms.images(ctx)
        if (imgAccess == Access.NONE) {
            askAccess()
            return
        }
        beginImages()
    }

    fun startVideoScan() {
        vidAccess = Perms.videos(ctx)
        if (vidAccess == Access.NONE) {
            askAccess()
            return
        }
        beginVideos()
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
                // اللي المزوّد بيرجّعه متحوّل فعلًا للسلة. الملف اللي النظام مارفضوش لسه على الجهاز،
                // فلازم يفضل في الفهرس بدل ما يختفي من الفحص وهو موجود.
                val trashed = TrashManager.trashedNow(ctx, list)
                val moved = list.filter { it.id in trashed }
                val now = System.currentTimeMillis()
                if (moved.isNotEmpty()) {
                    dao.putTrash(moved.map {
                        TrashRow(
                            itemId = it.id, uri = it.uri, name = it.name, size = it.size,
                            fileHash = it.fileHash, originalPath = it.folder, deletedAt = now, kind = it.kind
                        )
                    })
                    dao.deleteItems(moved.map { it.id })
                }
                dao.addLog(
                    LogRow(
                        at = now, action = "نقل لسلة المعرض",
                        detail = "${moved.size} ملف — المساحة لسه محجوزة في السلة",
                        bytes = moved.sumOf { it.size }
                    )
                )
                // مفيش توفير بيتسجل هنا: الملف في سلة المعرض لسه واخد مساحته.
                // freed_bytes بيتحرك بالحذف النهائي بس، لما البايتات تتشال فعلًا.
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = if (moved.size == list.size)
                    "اتنقلت ${moved.size} صورة لسلة المعرض — المساحة بتتحرر بعد ما تفضّي سلة المعرض." +
                        " تقدر ترجعها من تبويب «السلة»."
                else "اتنقل ${moved.size} لسلة المعرض، و${list.size - moved.size} النظام ما نقلهمش" +
                    " — لسه مكانهم. لو مش عايزهم استخدم «حذف نهائي»." + protectedNote
            }
        } else pending = emptyList()
    }

    // الحذف النهائي: MediaStore.createDeleteRequest بيشيل الملف من الجهاز والمساحة بتتحرر فورًا.
    // ده المسار الوحيد اللي بيزوّد عدّاد «اتحرر فعلًا».
    val purgeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val list = pendingPurge
            pendingPurge = emptyList()
            scope.launch {
                val gone = TrashManager.goneNow(ctx, list)
                val removed = list.filter { it.id in gone }
                val now = System.currentTimeMillis()
                val freed = removed.sumOf { it.size }
                if (removed.isNotEmpty()) {
                    dao.deleteItems(removed.map { it.id })
                    dao.addLog(
                        LogRow(at = now, action = "حذف نهائي", detail = "${removed.size} ملف", bytes = freed)
                    )
                    freedTotal += freed
                    prefs.edit().putLong("freed_bytes", freedTotal).apply()
                }
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = if (removed.size == list.size)
                    "اتحذف ${removed.size} نهائي، واتحرر ${bytes(ctx, freed)} على الجهاز."
                else "اتحذف ${removed.size} نهائي (${bytes(ctx, freed)})، و${list.size - removed.size} النظام ما حذفهمش" +
                    " — لسه موجودين، جرّب تاني." + protectedNote
            }
        } else pendingPurge = emptyList()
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
    fun deletable(sel: Set<Long>): List<ScanItem> =
        items.filter { it.id in sel && it.id !in protectedIds && it.id !in ignored }

    fun doDelete() {
        val wanted = items.filter { it.id in selected }
        val allowed = org.photocleaner.app.core.Protection.deletable(
            wanted.map { it.id }, groups.map { it.core }
        )
        val chosen = wanted.filter { it.id in allowed }
        val protectedSkipped = wanted.size - chosen.size
        protectedNote =
            if (protectedSkipped > 0) " • اتخطى $protectedSkipped ملف محمي (النسخة اللي بنحتفظ بيها في مجموعته)" else ""
        confirmDelete = false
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
                // Android 16 refuses a trash request with more than 2000 uris when the app targets
                // it, and that exception used to escape this coroutine and take the app down.
                val batch = prep.ok.take(MAX_TRASH_PER_REQUEST)
                if (batch.size < prep.ok.size) {
                    protectedNote += " • الحد ${MAX_TRASH_PER_REQUEST} ملف في المرة، " +
                        "وفاضل ${prep.ok.size - batch.size} حددهم تاني بعد ما تخلص"
                }
                for (it in batch) TrashThumbs.save(ctx, it.id, it.uri)
                pending = batch
                val uris = batch.map { Uri.parse(it.uri) }
                try {
                    trashLauncher.launch(
                        IntentSenderRequest.Builder(TrashManager.trashRequest(ctx, uris)).build()
                    )
                } catch (e: Exception) {
                    msg = "تعذّر بدء طلب الحذف: ${e.message}"
                }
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

    /**
     * الحذف النهائي، والوحيد اللي بيحرر مساحة. الصور والفيديو بيمشوا على
     * MediaStore.createDeleteRequest (النظام بيعرض تأكيده وبعدها بيشيلهم خلاص)، والمستند بيتحذف
     * من مكانه بـDocumentFile. أي حاجة النظام رفضها بتفضل في الفهرس وبتتقال للمستخدم، فالشاشة
     * ما بتدّعيش مساحة لسه محجوزة.
     */
    fun doPurge() {
        val wanted = items.filter { it.id in selected }
        val allowed = org.photocleaner.app.core.Protection.deletable(
            wanted.map { it.id }, groups.map { it.core }
        )
        val chosen = wanted.filter { it.id in allowed }
        val protectedSkipped = wanted.size - chosen.size
        protectedNote =
            if (protectedSkipped > 0) " • اتخطى $protectedSkipped ملف محمي (النسخة اللي بنحتفظ بيها في مجموعته)" else ""
        confirmPurge = false
        if (chosen.isEmpty()) {
            if (protectedSkipped > 0) {
                msg = "مفيش حاجة اتحذفت: كل اللي محدد هو النسخة اللي بنحتفظ بيها في مجموعته."
            }
            return
        }
        val docs = chosen.filter { it.kind == "doc" }
        val media = chosen.filter { it.kind != "doc" }
        scope.launch {
            val goneDocs = ArrayList<ScanItem>()
            for (d in docs) {
                if (withContext(Dispatchers.IO) { DocTrash.deleteForever(ctx, d) }) goneDocs.add(d)
            }
            val freedDocs = goneDocs.sumOf { it.size }
            if (goneDocs.isNotEmpty()) {
                dao.deleteItems(goneDocs.map { it.id })
                dao.addLog(
                    LogRow(
                        at = System.currentTimeMillis(), action = "حذف نهائي (مستندات)",
                        detail = "${goneDocs.size} ملف", bytes = freedDocs
                    )
                )
                freedTotal += freedDocs
                prefs.edit().putLong("freed_bytes", freedTotal).apply()
            }
            if (media.isEmpty()) {
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = if (goneDocs.isNotEmpty())
                    "اتحذف ${goneDocs.size} مستند نهائي، واتحرر ${bytes(ctx, freedDocs)}." +
                        (if (docs.size > goneDocs.size)
                            " ${docs.size - goneDocs.size} ما اتحذفوش — صلاحية المجلد للقراءة بس."
                        else "") + protectedNote
                else "المستندات دي مابتتحذفش نهائي من هنا (صلاحية المجلد للقراءة بس) — انقلها للسلة." +
                    protectedNote
                return@launch
            }
            val prep = TrashManager.prepare(ctx, media)
            val batch = prep.ok.take(MAX_TRASH_PER_REQUEST)
            if (batch.isEmpty()) {
                rebuildGroups()
                reload()
                selected = emptySet()
                msg = "مفيش حاجة اتحذفت نهائي" +
                    (if (prep.skipped.isNotEmpty()) " • ${prep.skipped.first()}" else "") + protectedNote
                return@launch
            }
            if (batch.size < prep.ok.size) {
                protectedNote += " • الحد ${MAX_TRASH_PER_REQUEST} ملف في المرة، " +
                    "وفاضل ${prep.ok.size - batch.size} حددهم تاني بعد ما تخلص"
            }
            pendingPurge = batch
            val uris = batch.map { Uri.parse(it.uri) }
            try {
                purgeLauncher.launch(
                    IntentSenderRequest.Builder(TrashManager.deleteRequest(ctx, uris)).build()
                )
            } catch (e: Exception) {
                msg = "تعذّر بدء طلب الحذف النهائي: ${e.message}"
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
                MediaScanner.scanImages(ctx, dao) { d, t -> prog = if (t == 0) 1f else d.toFloat() / t }
                reload()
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
                            Text("رجوع", color = Gold, fontSize = DsType.sm)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("منظف الملفات", color = Gold, fontSize = DsType.h3, fontWeight = FontWeight.Bold)
                        Text(
                            "إدارة وتنظيف الملفات الذكي — لا حذف تلقائي، كل حذف بموافقتك",
                            color = DsColor.onBrandMuted, fontSize = DsType.xs
                        )
                    }
                    TextButton(onClick = { showFilters = true }) {
                        Text(
                            if (filter.active == 0) "فلاتر" else "فلاتر (${filter.active})",
                            color = Gold, fontSize = DsType.sm
                        )
                    }
                    TextButton(onClick = onTheme) { Text(if (dark) "فاتح" else "داكن", color = Gold, fontSize = DsType.sm) }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            filterSummary(filter, shown.size, items.size)?.let {
                Text(it, fontSize = DsType.xs, color = Navy, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            when (screen) {
                "about" -> AboutScreen(onBack = { screen = "home" })
                "support" -> SupportScreen(onBack = { screen = "home" })
                "faq" -> FaqScreen(onBack = { screen = "home" })
                "legal" -> LegalScreen(onBack = { screen = "home" }, onOpen = { screen = it })
                "privacy" -> PrivacyScreen(onBack = { screen = "legal" })
                "terms" -> TermsScreen(onBack = { screen = "legal" })
                "home" -> HomeScreen(
                    items, groups, trashRows, scanning, prog, freedTotal,
                    onScanImages = { startScan() },
                    onScanVideo = { startVideoScan() },
                    onPickDocs = { treeLauncher.launch(null) },
                    onOpen = { target -> openTarget(target) },
                    access = imgAccess,
                    incomplete = incomplete,
                    suspect = snapshot.suspectSavings,
                    onAllowAll = { askAccess() },
                    onOpenSettings = {
                        try {
                            ctx.startActivity(Perms.settingsIntent(ctx))
                        } catch (e: Exception) {
                            msg = "مفيش إعدادات التطبيق على الجهاز ده."
                        }
                    },
                    onResumeScan = { startScan() }
                )
                "dup" -> GroupList(
                    groups = shownGroups.filter { it.kind == GroupKind.DUPLICATE },
                    selected = selected,
                    excluded = excluded,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { g ->
                        val ex = excluded[g.key] ?: emptySet()
                        val safe = g.members.filter { it.id !in g.protectedIds && it.id !in ex && it.id !in ignored }.map { it.id }.toSet()
                        selected = selected + safe
                    },
                    onClear = { g -> selected = selected - g.members.map { it.id }.toSet() },
                    onDelete = { confirmDelete = true },
                    onPreview = { preview = it },
                    onToggleExclude = { _, id -> toggleIgnore(id) },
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
                        val safe = g.members.filter { it.id !in g.protectedIds && it.id !in ex && it.id !in ignored }.map { it.id }.toSet()
                        selected = selected + safe
                    },
                    onClear = { g -> selected = selected - g.members.map { it.id }.toSet() },
                    onDelete = { confirmDelete = true },
                    onPreview = { preview = it },
                    onToggleExclude = { _, id -> toggleIgnore(id) },
                    onOpen = { compare = it },
                    emptyText = "مفيش نسخ مختلفة من نفس الصور"
                )
                "images" -> PhotoGrid(
                    shown.filter { it.kind == "image" }, selected, sort, { sort = it },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "image" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "video" -> VideoGrid(
                    shown.filter { it.kind == "video" }, selected,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "video" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "docs" -> DocsScreen(
                    shown.filter { it.kind == "doc" }, selected,
                    onPickFolder = { treeLauncher.launch(null) },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = shown.filter { it.kind == "doc" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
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
                    suspect = snapshot.suspectSavings,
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
                                selected = shown.filter { it.kind == "video" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }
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
                                selected = shown.filter { it.kind == "doc" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }
                                    .map { it.id }.toSet()
                            },
                            onClear = { selected = emptySet() }
                        )
                        else -> PhotoGrid(
                            shown.filter { it.kind == "image" }, selected, sort, { sort = it },
                            onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                            onSelectAll = {
                                selected = shown.filter { it.kind == "image" && it.id in groupedIds && it.id !in protectedIds && it.id !in ignored }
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
                    onSelectAll = { selected = shotsList.filter { it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "blurry" -> PhotoGrid(
                    blurryList, selected, sort, { sort = it },
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = blurryList.filter { it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
                    onClear = { selected = emptySet() },
                    onOpen = { compare = it }
                )
                "bigvideo" -> VideoGrid(
                    bigVideoList, selected,
                    onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
                    onSelectAll = { selected = bigVideoList.filter { it.id !in protectedIds && it.id !in ignored }.map { it.id }.toSet() },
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
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    // الافتراضي هو النقل للسلة: قابل للرجوع، ومابيدّعيش تحرير مساحة.
                    Button(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Danger),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("انقل للسلة (${chosen.size}) • ${bytes(ctx, chosen.sumOf { it.size })}") }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { confirmPurge = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("حذف نهائي (${chosen.size})", color = Danger) }
                }
            }
        }
    }

    if (intro) {
        AlertDialog(
            onDismissRequest = { intro = false },
            title = { Text("إدارة وتنظيف الملفات الذكي") },
            text = {
                Column {
                    Text("التطبيق بيلاقي الملفات المكررة والنسخ المختلفة في الصور والفيديو والمستندات، وبيختار الأفضل جودة، وبيحذف للسلة بعد موافقتك بس.", fontSize = DsType.sm)
                    Spacer(Modifier.height(6.dp))
                    Text("مفيش حذف تلقائي، ومفيش رفع لأي ملف. كل الشغل على جهازك.", fontSize = DsType.sm, color = Color.Gray)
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
                        fontSize = DsType.sm, color = Good)
                    Spacer(Modifier.height(4.dp))
                    Text("المساحة بتتحرر بعد ما تفضّي سلة المعرض، مش دلوقتي.",
                        fontSize = DsType.xs, color = Color.Gray)
                    if (loose > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text("منهم $loose ملف مش داخل أي مجموعة — مش مكرر ولا نسخة. متأكد؟",
                            fontSize = DsType.sm, color = Gold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("كل مجموعة بنحتفظ منها بنسخة واحدة على الأقل — الباقي هو اللي بيتحذف.",
                        fontSize = DsType.xs, color = Color.Gray)
                    if (!supported) {
                        Spacer(Modifier.height(6.dp))
                        Text("تحذير: الجهاز ده مش بيدعم سلة المعرض — الحذف هيكون نهائي.",
                            fontSize = DsType.sm, color = Danger)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { doDelete() }) { Text("حذف", color = Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("إلغاء") } }
        )
    }

    if (confirmPurge) {
        val chosen = deletable(selected)
        AlertDialog(
            onDismissRequest = { confirmPurge = false },
            title = { Text("حذف نهائي") },
            text = {
                Column {
                    Text("هيتحذف ${chosen.size} ملف نهائي (${bytes(ctx, chosen.sumOf { it.size })}).")
                    Spacer(Modifier.height(6.dp))
                    Text("مفيش رجوع ومفيش سلة: الملفات بتتشال من الجهاز والمساحة بتتحرر فورًا.",
                        fontSize = DsType.sm, color = Danger)
                    Spacer(Modifier.height(6.dp))
                    Text("لو مش متأكد، استخدم «انقل للسلة» — دي ترجّعها منها.",
                        fontSize = DsType.xs, color = Color.Gray)
                }
            },
            confirmButton = {
                TextButton(onClick = { doPurge() }) { Text("احذف نهائي", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmPurge = false }) { Text("إلغاء") } }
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
            onToggleExclude = { id -> toggleIgnore(id) },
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
            Text(m.name, fontSize = DsType.sm, maxLines = 1)
            Text("${dimsText(m.w, m.h)} • ${bytes(ctx, m.size)} • جودة ${(m.quality * 100).toInt()}٪", fontSize = DsType.xs, color = Color.Gray)
            if (score != null) Text(
                if (exact) "مطابق بالبايت • 100٪" else "تشابه $score٪",
                fontSize = DsType.xs, color = if (score >= 60) Good else Color.Gray
            )
        }
        Text(dayTime(m.modified), fontSize = DsType.xs, color = Color.Gray)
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
            Text(emptyText, color = Color.Gray, fontSize = DsType.sm)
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
                    label, fontSize = DsType.xs,
                    color = if (sort == i) Navy else Color.Gray,
                    modifier = Modifier.padding(end = 10.dp).clickable { onSort(i) }
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = DsType.xs) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = DsType.xs) }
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
            Text("مفيش فيديوهات مفحوصة. اضغط «افحص الفيديو» من نظرة عامة.", color = Color.Gray, fontSize = DsType.sm)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${videos.size} فيديو • ${bytes(ctx, videos.sumOf { it.size })}", fontSize = DsType.sm, modifier = Modifier.weight(1f))
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = DsType.xs) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = DsType.xs) }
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
                    Text(durationText(m.durationMs), fontSize = DsType.xs, color = Navy)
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
                    Text("أي مجلد أو ملف اسمه فيه الكلمة دي هيتخطى أثناء الفحص.", fontSize = DsType.xs, color = Color.Gray)
                    OutlinedTextField(
                        value = newExcl, onValueChange = { newExcl = it },
                        label = { Text("اسم مجلد أو جزء من الاسم", fontSize = DsType.xs) },
                        singleLine = true
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn {
                        listItems(exclusions) { e ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(e, fontSize = DsType.sm, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    DocScanner.removeExclusion(ctx, e)
                                    exclusions = DocScanner.exclusions(ctx)
                                }) { Text("شيل", fontSize = DsType.xs) }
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
            TextButton(onClick = { showExcl = true }) { Text("استبعاد", fontSize = DsType.xs) }
            Spacer(Modifier.width(8.dp))
            Text(
                "${docs.size} مستند • ${bytes(ctx, docs.sumOf { it.size })}",
                fontSize = DsType.sm, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onSelectAll) { Text("تحديد الكل", fontSize = DsType.xs) }
            TextButton(onClick = onClear) { Text("إلغاء", fontSize = DsType.xs) }
        }
        Text(
            "المستندات بتتفحص جوه المجلد اللي تختاره بس (منتقي النظام). الحذف بينقلها لسلة داخلية في نفس المجلد، وترجعها من «السلة».",
            fontSize = DsType.xs, color = Color.Gray, modifier = Modifier.padding(horizontal = 10.dp)
        )
        if (docs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("مفيش مستندات مفحوصة بعد — اختار مجلد", color = Color.Gray, fontSize = DsType.sm)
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
                            Text(d.name, fontSize = DsType.sm, maxLines = 1)
                            Text("${bytes(ctx, d.size)} • ${dayTime(d.modified)}", fontSize = DsType.xs, color = Color.Gray)
                            if (d.fileHash != null) Text("SHA-256 ${d.fileHash.take(12)}…", fontSize = DsType.xs, color = Color.Gray)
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
            fontSize = DsType.xs, color = Color.Gray, modifier = Modifier.padding(10.dp)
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
                        Text(r.name, fontSize = DsType.sm, maxLines = 1)
                        Text("${bytes(ctx, r.size)} • اتحذف ${dayTime(r.deletedAt)}", fontSize = DsType.xs, color = Color.Gray)
                        Text("مكانه: ${r.originalPath ?: "—"}", fontSize = DsType.xs, color = Color.Gray)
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
        Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(DsColor.surface2),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(if (r.kind == "doc") "ملف" else "—", fontSize = DsType.xs, color = Color.Gray)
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
                    else Text("مفيش معاينة متاحة للملف ده", color = Color.White, fontSize = DsType.sm)
                }
                Spacer(Modifier.height(8.dp))
                Text(r.name, fontWeight = FontWeight.Bold, fontSize = DsType.sm, maxLines = 2)
                Text("${bytes(ctx, r.size)} • اتحذف ${dayTime(r.deletedAt)}", fontSize = DsType.xs)
                Text("مكانه الأصلي: ${r.originalPath ?: "—"}", fontSize = DsType.xs, color = Color.Gray)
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
                    Text(r.action, fontWeight = FontWeight.Bold, fontSize = DsType.sm, modifier = Modifier.weight(1f))
                    Text(dayTime(r.at), fontSize = DsType.xs, color = Color.Gray)
                }
                Text(r.detail, fontSize = DsType.xs, color = Color.DarkGray)
                if (r.bytes > 0) Text(bytes(ctx, r.bytes), fontSize = DsType.xs, color = Navy)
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
        label = { Text(label, fontSize = DsType.xs) },
        alwaysShowLabel = true
    )
}
