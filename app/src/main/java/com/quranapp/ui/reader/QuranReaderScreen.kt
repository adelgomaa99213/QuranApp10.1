package com.quranapp.ui.reader

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quranapp.data.AudioMode
import com.quranapp.data.Ayah
import com.quranapp.data.QuranMarks
import com.quranapp.data.RepeatCfg
import com.quranapp.ui.index.QuickNavDialog
import com.quranapp.ui.theme.*
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** مقياس زخرفة رقم الآية بالنسبة لحجم الخط. */
private const val ORN = 1.6f
/** مسافة آمنة (بوحدة em) داخل مساحة رقم الآية: قبل الوردة (جهة آخر حرف) وبعدها (جهة الآية التالية). */
private const val ORN_GAP_BEFORE = 0.30f
private const val ORN_GAP_AFTER = 0.20f
/** العرض الكلي المحجوز في السطر = الوردة + الهامشان؛ يضمن أن الوردة لا تزحف فوق آخر حرف. */
private const val ORN_SLOT = ORN + ORN_GAP_BEFORE + ORN_GAP_AFTER
private val NO_MEANING: (String) -> String? = { null }

private data class AyahSheet(val surah: Int, val ayah: Int, val word: String)

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun QuranReaderScreen(vm: ReaderViewModel, onOpenIndex: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val opened by vm.opened.collectAsStateWithLifecycle()
    val index by vm.index.collectAsStateWithLifecycle()
    val hasMeanings by vm.hasMeanings.collectAsStateWithLifecycle()
    val audioPlaying by vm.audioPlaying.collectAsStateWithLifecycle()
    val audioAyah by vm.audioAyah.collectAsStateWithLifecycle()
    val audioPos by vm.audioPos.collectAsStateWithLifecycle()
    val audioDur by vm.audioDur.collectAsStateWithLifecycle()
    val audioMsg by vm.audioMsg.collectAsStateWithLifecycle()
    val audioApprox by vm.audioApprox.collectAsStateWithLifecycle()
    val audioMode by vm.audioMode.collectAsStateWithLifecycle()
    val repeatCfg by vm.repeatCfg.collectAsStateWithLifecycle()
    val autoNext by vm.autoNext.collectAsStateWithLifecycle()
    val surah = opened?.surah
    val startAyah = opened?.startAyah
    val gharib = s.tafsirSource == "gharib" && hasMeanings

    val dark = s.dark ?: isSystemInDarkTheme()
    val bgOptions = ReaderBackground.forMode(dark)
    val bg = bgOptions[s.bgIndex.coerceIn(0, bgOptions.lastIndex)]
    val minF = MIN_FONT_UNIT.toFloat()
    val maxF = MAX_FONT_UNIT.toFloat()

    var barsVisible by rememberSaveable { mutableStateOf(true) }
    var autoScroll by rememberSaveable { mutableStateOf(false) }
    var showFont by remember { mutableStateOf(false) }
    var showQuick by remember { mutableStateOf(false) }
    var showRepeat by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<AyahSheet?>(null) }

    var liveSize by remember { mutableFloatStateOf(s.fontSize.toFloat().coerceIn(minF, maxF)) }
    LaunchedEffect(s.fontSize) { liveSize = s.fontSize.toFloat().coerceIn(minF, maxF) }
    var liveSpeed by remember { mutableFloatStateOf(s.speed) }
    LaunchedEffect(s.speed) { liveSpeed = s.speed }

    // فقرة واحدة متصلة للسور حتى 80 آية، وللأطول فقرات من 30 آية (لأداء التمرير)
    val chunkSize = remember(surah) { val n = surah?.ayahs?.size ?: 1; if (n <= 80) maxOf(n, 1) else 30 }
    val chunks = remember(surah) { surah?.ayahs?.chunked(chunkSize) ?: emptyList() }
    val layouts = remember(surah) { HashMap<Int, Pair<TextLayoutResult, Map<Int, Int>>>() }
    val bookmarked = remember(s.bookmarks, surah?.number) {
        s.bookmarks.mapNotNull { b ->
            val p = b.split(":")
            if (p.getOrNull(0)?.toIntOrNull() == surah?.number) p.getOrNull(1)?.toIntOrNull() else null
        }.toSet()
    }

    val listState = rememberLazyListState()
    val density = LocalDensity.current.density
    val pxPerSec by rememberUpdatedState((15f + liveSpeed * 250f) * density)
    val firstAyah by remember(surah) {
        derivedStateOf {
            chunks.getOrNull((listState.firstVisibleItemIndex - 1).coerceAtLeast(0))?.firstOrNull()?.number ?: 1
        }
    }

    ImmersiveEffect(immersive = !barsVisible)

    // إبقاء الشاشة مضاءة (FLAG_KEEP_SCREEN_ON) أثناء القراءة والاستماع
    val view = LocalView.current
    DisposableEffect(s.keepScreenOn) {
        val w = (view.context as? Activity)?.window
        if (s.keepScreenOn) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // عند مغادرة القارئ يتوقف الصوت
    DisposableEffect(Unit) { onDispose { vm.stopAudio() } }

    LaunchedEffect(surah?.number, startAyah) {
        val sr = surah ?: return@LaunchedEffect
        val idx = sr.ayahs.indexOfFirst { it.number == startAyah }
        listState.scrollToItem(if (startAyah == null || idx < 0) 0 else idx / chunkSize + 1)
    }

    LaunchedEffect(surah?.number) {
        val sr = surah ?: return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .debounce(800)
            .collect { i ->
                chunks.getOrNull((i - 1).coerceAtLeast(0))?.firstOrNull()?.let { vm.saveProgress(sr.number, it.number) }
            }
    }

    // تمرير تلقائي يتبع الآية التي تُتلى
    LaunchedEffect(audioAyah) {
        val a = audioAyah ?: return@LaunchedEffect
        val sr = surah ?: return@LaunchedEffect
        val idx = sr.ayahs.indexOfFirst { it.number == a }
        if (idx < 0) return@LaunchedEffect
        val ci = idx / chunkSize
        var info = layouts[ci]
        if (info == null) {
            listState.scrollToItem(ci + 1)
            repeat(3) { withFrameNanos { } }
            info = layouts[ci]
        }
        val off = info?.let { (lay, map) ->
            map[a]?.let { o -> lay.getLineTop(lay.getLineForOffset(o)).roundToInt() }
        } ?: 0
        listState.animateScrollToItem(ci + 1, (off - 24).coerceAtLeast(0))
    }

    LaunchedEffect(Unit) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) autoScroll = false }
    }

    LaunchedEffect(autoScroll) {
        if (!autoScroll) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = (now - last) / 1_000_000_000f
            last = now
            listState.scrollBy(pxPerSec * dt)
            if (!listState.canScrollForward) { autoScroll = false; break }
        }
    }

    val cut = WindowInsets.displayCutout.asPaddingValues()
    val ld = LayoutDirection.Rtl

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            Modifier.fillMaxSize().background(bg.color)
                .pinchToZoom(
                    onZoom = { liveSize = (liveSize * it).coerceIn(minF, maxF) },
                    onEnd = { vm.setFont(((liveSize / 2).roundToInt() * 2).coerceIn(MIN_FONT_UNIT, MAX_FONT_UNIT)) }
                )
        ) {
            if (surah != null) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp + cut.calculateStartPadding(ld),
                        end = 14.dp + cut.calculateEndPadding(ld),
                        top = 104.dp, bottom = 200.dp
                    )
                ) {
                    item(key = "header") {
                        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                            SurahFrame(surah.name, QuranMarks.typeOf(surah.number), surah.ayahs.size)
                            surah.basmala?.let { b ->
                                Text(
                                    b, color = bg.text, fontFamily = LocalQuranFont.current,
                                    fontSize = (liveSize * 0.9f).sp, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                                )
                            }
                        }
                    }
                    items(chunks.size, key = { it }) { i ->
                        AyahParagraph(
                            ayahs = chunks[i], fontSize = liveSize, color = bg.text,
                            bookmarked = bookmarked, underline = gharib,
                            current = audioAyah?.takeIf { a -> chunks[i].any { it.number == a } },
                            meaningOf = if (gharib) vm::meaningOf else NO_MEANING,
                            onWordTap = { n, w -> sheet = AyahSheet(surah.number, n, w) },
                            onTapBlank = { barsVisible = !barsVisible },
                            onLong = { n, w -> sheet = AyahSheet(surah.number, n, w) },
                            onLayout = { l, m -> layouts[i] = l to m },
                        )
                    }
                    item(key = "footer") {
                        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = { vm.prevSurah() }, enabled = surah.number > 1,
                                modifier = Modifier.weight(1f), border = BorderStroke(1.dp, Gold)
                            ) { Text("السورة السابقة", color = Gold) }
                            OutlinedButton(
                                onClick = { vm.nextSurah() }, enabled = surah.number < 114,
                                modifier = Modifier.weight(1f), border = BorderStroke(1.dp, Gold)
                            ) { Text("السورة التالية", color = Gold) }
                        }
                    }
                }
            } else {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Gold)
            }

            AnimatedVisibility(
                visible = barsVisible, modifier = Modifier.align(Alignment.TopCenter),
                enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }
            ) {
                TopBar(
                    title = surah?.name ?: "",
                    subtitle = surah?.let { QuranMarks.label(it.number, firstAyah) } ?: "",
                    bgOptions = bgOptions, bgIndex = s.bgIndex,
                    onIndex = onOpenIndex, onQuick = { showQuick = true },
                    onFont = { showFont = true }, onBg = vm::setBg
                )
            }

            AnimatedVisibility(
                visible = barsVisible, modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }
            ) {
                PlayerPanel(
                    audioMode = audioMode, playing = audioPlaying, message = audioMsg, approx = audioApprox,
                    pos = audioPos, dur = audioDur,
                    hasPrev = (surah?.number ?: 1) > 1, hasNext = (surah?.number ?: 114) < 114,
                    onPrevSurah = vm::prevSurah, onNextSurah = vm::nextSurah,
                    onPrevAyah = vm::audioPrevAyah, onNextAyah = vm::audioNextAyah,
                    onPlay = vm::toggleAudio, onSeek = vm::audioSeek, onRepeat = { showRepeat = true },
                    keepOn = s.keepScreenOn, onKeepOn = { vm.setKeepScreenOn(!s.keepScreenOn) },
                    autoScroll = autoScroll, onAutoScroll = { autoScroll = !autoScroll },
                    speed = liveSpeed, onSpeed = { liveSpeed = it }, onSpeedDone = { vm.setSpeed(liveSpeed) }
                )
            }
        }

        if (showFont) FontSizeDialog(
            current = ((liveSize / 2).roundToInt() * 2).coerceIn(MIN_FONT_UNIT, MAX_FONT_UNIT),
            onSelect = { vm.setFont(it); liveSize = it.toFloat(); showFont = false },
            onDismiss = { showFont = false }
        )

        if (showQuick) QuickNavDialog(
            index = index,
            onGo = { sn, an -> vm.openSurah(sn, an); showQuick = false },
            onDismiss = { showQuick = false }
        )

        if (showRepeat && surah != null) RepeatDialog(
            n = surah.ayahs.size, cfg = repeatCfg, autoNext = autoNext,
            onApply = { c, nx -> vm.setRepeat(c, nx); showRepeat = false },
            onDismiss = { showRepeat = false }
        )

        sheet?.let { sh ->
            val isBm = sh.ayah in bookmarked
            val tafsir by produceState("جارٍ التحميل…", sh.surah, sh.ayah, gharib) {
                value = if (gharib) "" else
                    vm.tafsirOf(sh.surah, sh.ayah) ?: "لا يتوفر تفسير لهذه الآية (تأكد من وجود tafsir.json في assets)"
            }
            ModalBottomSheet(onDismissRequest = { sheet = null }) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(24.dp).navigationBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("سورة ${surah?.name ?: ""} · الآية ${QuranMarks.ar(sh.ayah)}", color = Gold, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(QuranMarks.label(sh.surah, sh.ayah), fontSize = 13.sp, color = GoldSoft)
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Gold)
                    if (gharib) {
                        Text("غريب القرآن", fontSize = 13.sp, color = GoldSoft)
                        Text(sh.word, fontFamily = LocalQuranFont.current, fontSize = 32.sp, color = Gold)
                        Text(
                            vm.meaningOf(sh.word) ?: "لا يتوفر معنى لهذه الكلمة",
                            fontSize = 18.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Text("تفسير الآية — التفسير الميسر", fontSize = 13.sp, color = GoldSoft)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            tafsir, fontSize = 17.sp, lineHeight = 28.sp, textAlign = TextAlign.Justify,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { vm.toggleBookmark(sh.surah, sh.ayah) },
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black)
                    ) {
                        Icon(if (isBm) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (isBm) "إزالة الإشارة المرجعية" else "إضافة إشارة مرجعية")
                    }
                }
            }
        }
    }
}

/* ---------------------- إطار اسم السورة (مكية/مدنية + عدد الآيات) ---------------------- */

@Composable
private fun SurahFrame(name: String, type: String, count: Int) {
    Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val rr = h * 0.42f
            val cxL = rr * 1.05f
            val cxR = w - rr * 1.05f
            val top = h * 0.14f
            val bh = h * 0.72f
            val corner = CornerRadius(bh * 0.18f)
            drawRoundRect(Gold.copy(alpha = 0.10f), Offset(cxL, top), Size(cxR - cxL, bh), corner)
            drawRoundRect(Gold, Offset(cxL, top), Size(cxR - cxL, bh), corner, style = Stroke(h * 0.03f))
            val inset = h * 0.07f
            drawRoundRect(
                GoldSoft, Offset(cxL, top + inset), Size(cxR - cxL, bh - 2 * inset),
                CornerRadius(bh * 0.14f), style = Stroke(h * 0.012f)
            )
            rosette(Offset(cxL, h / 2f), rr, 14)
            rosette(Offset(cxR, h / 2f), rr, 14)
        }
        Column(Modifier.padding(horizontal = 92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("سورة $name", color = Gold, fontFamily = LocalQuranFont.current, fontSize = 24.sp, maxLines = 1)
            Text("$type • ${QuranMarks.ar(count)} آية", color = GoldSoft, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** وردة إسلامية: حلقتان وبتلات من نقاط ذهبية. */
private fun DrawScope.rosette(c: Offset, r: Float, petals: Int) {
    drawCircle(Gold.copy(alpha = 0.16f), radius = r, center = c)
    drawCircle(Gold, radius = r * 0.84f, center = c, style = Stroke(r * 0.07f))
    drawCircle(GoldSoft, radius = r * 0.66f, center = c, style = Stroke(r * 0.035f))
    for (i in 0 until petals) {
        val a = 2.0 * PI * i / petals
        drawCircle(
            Gold, radius = r * 0.075f,
            center = Offset(c.x + (r * 0.96f * cos(a)).toFloat(), c.y + (r * 0.96f * sin(a)).toFloat())
        )
    }
}

/* ------------------- فقرة متصلة بدون فواصل + رقم آية مزخرف ------------------- */

@Composable
private fun AyahParagraph(
    ayahs: List<Ayah>, fontSize: Float, color: Color, bookmarked: Set<Int>, underline: Boolean, current: Int?,
    meaningOf: (String) -> String?,
    onWordTap: (Int, String) -> Unit, onTapBlank: () -> Unit, onLong: (Int, String) -> Unit,
    onLayout: (TextLayoutResult, Map<Int, Int>) -> Unit,
) {
    val text = remember(ayahs, bookmarked, underline, current) {
        buildAnnotatedString {
            ayahs.forEach { ay ->
                val start = length
                ay.text.split(' ').forEachIndexed { i, w ->
                    if (i > 0) append(' ')
                    if (underline && meaningOf(w) != null)
                        withStyle(SpanStyle(color = GoldSoft, textDecoration = TextDecoration.Underline)) { append(w) }
                    else append(w)
                }
                // مسافة غير قابلة للكسر: يلتصق رقم الآية بآخر كلمة ولا ينزل وحده لسطر جديد
                // + WORD JOINER (غير مرئي) يمنع الكسر بين المسافة ومساحة الرقم؛ المسافة البصرية الفعلية داخل Ornament
                append('\u00A0')
                append('\u2060')
                appendInlineContent("a${ay.number}", "﴿")
                val end = length
                addStringAnnotation("ayah", ay.number.toString(), start, end)
                if (ay.number == current) addStyle(SpanStyle(background = Gold.copy(alpha = 0.30f)), start, end)
                else if (ay.number in bookmarked) addStyle(SpanStyle(background = Gold.copy(alpha = 0.18f)), start, end)
                append(' ')
            }
        }
    }
    val offsets = remember(text) {
        text.getStringAnnotations("ayah", 0, text.length).associate { it.item.toInt() to it.start }
    }
    val inline = remember(ayahs, fontSize) {
        ayahs.associate { ay ->
            "a${ay.number}" to InlineTextContent(
                Placeholder((fontSize * ORN_SLOT).sp, (fontSize * ORN).sp, PlaceholderVerticalAlign.Center)
            ) { _ -> Ornament(ay.number, fontSize) }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }

    fun offsetAt(p: Offset): Int? = layout?.getOffsetForPosition(p)?.coerceIn(0, (text.length - 1).coerceAtLeast(0))
    fun ayahAt(o: Int): Int? = text.getStringAnnotations("ayah", o, o).firstOrNull()?.item?.toIntOrNull()
    fun wordAt(o: Int): String? {
        val t = text.text
        if (t.isEmpty()) return null
        var st = o; while (st > 0 && t[st - 1] != ' ' && t[st - 1] != '\u00A0') st--
        var en = o; while (en < t.length && t[en] != ' ' && t[en] != '\u00A0') en++
        return t.substring(st, en).takeIf { it.isNotBlank() }
    }

    Text(
        text = text, inlineContent = inline, color = color, fontFamily = LocalQuranFont.current,
        fontSize = fontSize.sp, lineHeight = (fontSize * 1.95f).sp,
        textAlign = TextAlign.Justify,
        onTextLayout = { layout = it; onLayout(it, offsets) },
        modifier = Modifier.fillMaxWidth().pointerInput(text) {
            detectTapGestures(
                onTap = { p ->
                    val o = offsetAt(p)
                    val n = o?.let { ayahAt(it) }
                    val w = o?.let { wordAt(it) }
                    if (underline && n != null && w != null && meaningOf(w) != null) onWordTap(n, w) else onTapBlank()
                },
                onLongPress = { p ->
                    val o = offsetAt(p)
                    val n = o?.let { ayahAt(it) }
                    if (n != null) onLong(n, o?.let { wordAt(it) } ?: "")
                }
            )
        }
    )
}

/**
 * رقم الآية داخل وردة إسلامية ذهبية (16 بتلة وحلقتان).
 * المساحة المحجوزة أوسع من الوردة نفسها: هامش قبلها (جهة آخر حرف في الكلمة، حيث قد تتجاوز
 * العلامات والحروف الممتدة حدودها) وهامش بعدها. الاتجاه RTL مثبّت حتى لا ينقلب الهامشان.
 */
@Composable
private fun Ornament(n: Int, fontSize: Float) {
    val d = LocalDensity.current
    val slotW = with(d) { (fontSize * ORN_SLOT).sp.toDp() }
    val boxH = with(d) { (fontSize * ORN).sp.toDp() }
    val gapBefore = with(d) { (fontSize * ORN_GAP_BEFORE).sp.toDp() }
    val gapAfter = with(d) { (fontSize * ORN_GAP_AFTER).sp.toDp() }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(Modifier.size(slotW, boxH)) {
            Box(
                Modifier.fillMaxSize().padding(start = gapBefore, end = gapAfter),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) { rosette(center, size.minDimension / 2f * 0.98f, 16) }
                Text(QuranMarks.ar(n), color = Gold, fontSize = (fontSize * 0.42f).sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/* ---------------------------- الأشرطة ---------------------------- */

@Composable
private fun TopBar(
    title: String, subtitle: String, bgOptions: List<ReaderBackground>, bgIndex: Int,
    onIndex: () -> Unit, onQuick: () -> Unit, onFont: () -> Unit, onBg: (Int) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), shadowElevation = 4.dp) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onIndex) { Icon(Icons.Default.Menu, "الفهرس", tint = Gold) }
            Column(Modifier.weight(1f)) {
                Text(title, color = Gold, fontFamily = LocalQuranFont.current, fontSize = 22.sp, maxLines = 1)
                Text(subtitle, color = GoldSoft, fontSize = 12.sp, maxLines = 1)
            }
            IconButton(onQuick) { Icon(Icons.Default.Explore, "الانتقال السريع", tint = Gold) }
            IconButton(onFont) { Icon(Icons.Default.FormatSize, "حجم الخط", tint = Gold) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.Palette, "الخلفية", tint = Gold) }
                DropdownMenu(menu, { menu = false }) {
                    bgOptions.forEachIndexed { i, o ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier.size(22.dp).clip(CircleShape).background(o.color)
                                            .border(if (i == bgIndex.coerceIn(0, bgOptions.lastIndex)) 2.dp else 1.dp, Gold, CircleShape)
                                    )
                                    Spacer(Modifier.width(10.dp)); Text(o.label)
                                }
                            },
                            onClick = { onBg(i); menu = false }
                        )
                    }
                }
            }
        }
    }
}

/** المشغل الصوتي + التنقل بين السور + التكرار + إبقاء الشاشة مضاءة + التمرير التلقائي. */
@Composable
private fun PlayerPanel(
    audioMode: AudioMode, playing: Boolean, message: String?, approx: Boolean,
    pos: Long, dur: Long, hasPrev: Boolean, hasNext: Boolean,
    onPrevSurah: () -> Unit, onNextSurah: () -> Unit, onPrevAyah: () -> Unit, onNextAyah: () -> Unit,
    onPlay: () -> Unit, onSeek: (Float) -> Unit, onRepeat: () -> Unit,
    keepOn: Boolean, onKeepOn: () -> Unit,
    autoScroll: Boolean, onAutoScroll: () -> Unit,
    speed: Float, onSpeed: (Float) -> Unit, onSpeedDone: () -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val sliderColors = SliderDefaults.colors(
        thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Gold.copy(alpha = 0.3f)
    )
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f), shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val status = message ?: when {
                audioMode == AudioMode.NONE -> "لا توجد ملفات صوتية لهذه السورة (ضعها في assets/audio)"
                approx && playing -> "الحصري · تزامن تقريبي (ملف سورة كاملة)"
                else -> "القارئ: محمود خليل الحصري"
            }
            Text(status, fontSize = 11.sp, color = GoldSoft, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onPrevSurah, enabled = hasPrev) {
                    Icon(Icons.Default.SkipNext, "السورة السابقة", tint = Gold.copy(alpha = if (hasPrev) 1f else 0.3f))
                }
                IconButton(onPrevAyah) { Icon(Icons.Default.ChevronRight, "الآية السابقة", tint = Gold) }
                IconButton(onPlay, Modifier.size(56.dp)) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "تشغيل", tint = Gold, modifier = Modifier.size(40.dp))
                }
                IconButton(onNextAyah) { Icon(Icons.Default.ChevronLeft, "الآية التالية", tint = Gold) }
                IconButton(onNextSurah, enabled = hasNext) {
                    Icon(Icons.Default.SkipPrevious, "السورة التالية", tint = Gold.copy(alpha = if (hasNext) 1f else 0.3f))
                }
            }
            Slider(
                value = drag ?: frac, onValueChange = { drag = it },
                onValueChangeFinished = { drag?.let(onSeek); drag = null },
                enabled = dur > 0, modifier = Modifier.fillMaxWidth(), colors = sliderColors
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onRepeat) { Icon(Icons.Default.Repeat, "التكرار", tint = Gold) }
                IconButton(onKeepOn) {
                    Icon(
                        if (keepOn) Icons.Default.Visibility else Icons.Default.VisibilityOff, "إبقاء الشاشة مضاءة",
                        tint = if (keepOn) Gold else Gold.copy(alpha = 0.45f)
                    )
                }
                IconButton(onAutoScroll) {
                    Icon(Icons.Default.SwapVert, "تمرير تلقائي", tint = if (autoScroll) Gold else Gold.copy(alpha = 0.45f))
                }
                Text("بطيء", fontSize = 11.sp, color = GoldSoft)
                Slider(
                    value = speed, onValueChange = onSpeed, onValueChangeFinished = onSpeedDone,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp), colors = sliderColors
                )
                Text("سريع", fontSize = 11.sp, color = GoldSoft)
            }
        }
    }
}

/** تكرار: نطاق من آية إلى آية + عدد المرات + متابعة السورة التالية. */
@Composable
private fun RepeatDialog(
    n: Int, cfg: RepeatCfg, autoNext: Boolean,
    onApply: (RepeatCfg, Boolean) -> Unit, onDismiss: () -> Unit,
) {
    var from by remember { mutableStateOf(cfg.from.toString()) }
    var to by remember { mutableStateOf(cfg.to.toString()) }
    var times by remember { mutableStateOf(cfg.times) }
    var next by remember { mutableStateOf(autoNext) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("التكرار", color = Gold, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("نطاق الآيات (من 1 إلى ${QuranMarks.ar(n)})", color = GoldSoft, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = from, onValueChange = { from = it.filter(Char::isDigit).take(3) },
                        label = { Text("من الآية") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.filter(Char::isDigit).take(3) },
                        label = { Text("إلى الآية") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text("عدد مرات التكرار", color = GoldSoft, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 3, 5, 10, 0).forEach { t ->
                        Chip(if (t == 0) "∞" else "$t", times == t) { times = t }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("متابعة السورة التالية تلقائياً", Modifier.weight(1f))
                    Switch(
                        checked = next, onCheckedChange = { next = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Gold)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val f = (from.toIntOrNull() ?: 1).coerceIn(1, n)
                val t = (to.toIntOrNull() ?: n).coerceIn(f, n)
                onApply(RepeatCfg(f, t, times), next)
            }) { Text("تطبيق", color = Gold) }
        },
        dismissButton = { TextButton(onDismiss) { Text("إلغاء", color = Gold) } }
    )
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) Gold else Gold.copy(alpha = 0.15f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(label, color = if (selected) Color.Black else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    }
}

/* ---------------------------- أدوات مساعدة ---------------------------- */

@Composable
private fun ImmersiveEffect(immersive: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(Unit) {
        onDispose {
            (view.context as? Activity)?.window?.let {
                WindowCompat.getInsetsController(it, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

private fun Modifier.pinchToZoom(onZoom: (Float) -> Unit, onEnd: () -> Unit) =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var zoomed = false
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.size >= 2) {
                    val z = ev.calculateZoom()
                    if (z != 1f) { onZoom(z); zoomed = true }
                    ev.changes.forEach { it.consume() }
                }
            } while (ev.changes.any { it.pressed })
            if (zoomed) onEnd()
        }
    }
