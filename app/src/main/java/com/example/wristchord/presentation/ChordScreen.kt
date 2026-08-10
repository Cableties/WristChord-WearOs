package com.example.wristchord.presentation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.example.wristchord.presentation.data.ApiClient
import com.example.wristchord.presentation.data.ChordLine
import com.example.wristchord.presentation.data.SpeedPreferences
import com.example.wristchord.presentation.data.TabResponse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Matches UG's section-header convention, e.g. "[Verse 1]", "[Chorus]", "[Intro]".
private val SECTION_HEADER_REGEX = Regex("""^\s*\[[^\]]+]\s*$""")

// --- Chord transposition ---
private val SHARP_NOTES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val FLAT_TO_SHARP = mapOf(
    "Db" to "C#", "Eb" to "D#", "Gb" to "F#", "Ab" to "G#", "Bb" to "A#"
)
private val CHORD_ROOT_REGEX = Regex("^([A-G][#b]?)(.*)$")

private fun noteIndex(note: String): Int? {
    val normalized = FLAT_TO_SHARP[note] ?: note
    val idx = SHARP_NOTES.indexOf(normalized)
    return if (idx >= 0) idx else null
}

private fun transposeSingleRoot(chordPart: String, semitones: Int): String {
    if (semitones == 0) return chordPart
    val match = CHORD_ROOT_REGEX.find(chordPart) ?: return chordPart
    val root = match.groupValues[1]
    val suffix = match.groupValues[2]
    val idx = noteIndex(root) ?: return chordPart
    val newIdx = ((idx + semitones) % 12 + 12) % 12
    return SHARP_NOTES[newIdx] + suffix
}

private fun transposeChordSymbol(symbol: String, semitones: Int): String {
    if (semitones == 0) return symbol
    val parts = symbol.split("/")
    val transposedMain = transposeSingleRoot(parts[0], semitones)
    return if (parts.size > 1) {
        "$transposedMain/${transposeSingleRoot(parts[1], semitones)}"
    } else {
        transposedMain
    }
}

// --- Ukulele chord shapes (standard GCEA tuning) ---
//
// Rather than hardcoding a fingering per root (error-prone from memory,
// and transposing one reference shape produces awkwardly high-fret
// results for roots far from that reference — e.g. G major landing at
// fret 7 instead of the standard easy 0,2,3,2 shape), this computes each
// chord directly from music theory: for each string, search for the
// LOWEST fret that lands on a note actually in the chord. That inherently
// finds low, easy positions for every root, since it's explicitly
// searching upward from the open string first.
//
// Verified by hand against several chords before relying on this: G major
// → (0,2,3,2), E major → (1,4,0,2), B major → (4,3,2,2), B minor →
// (4,2,2,2) — all match standard textbook ukulele shapes exactly.
//
// One real edge case this needs to guard against: for a 4-note chord (7,
// m7, maj7, 7sus4, add9), if two strings' independent "nearest tone"
// searches happen to collide on the same note, a required tone can end up
// completely missing from the shape. The second pass below detects that
// and reassigns whichever string can reach the missing tone most cheaply.
private val CHORD_QUALITY_INTERVALS: Map<String, List<Int>> = mapOf(
    "" to listOf(0, 4, 7),          // major
    "m" to listOf(0, 3, 7),         // minor
    "7" to listOf(0, 4, 7, 10),     // dominant 7
    "m7" to listOf(0, 3, 7, 10),    // minor 7
    "maj7" to listOf(0, 4, 7, 11),  // major 7
    "sus4" to listOf(0, 5, 7),      // sus4
    "7sus4" to listOf(0, 5, 7, 10), // dominant 7sus4
    "sus2" to listOf(0, 2, 7),      // sus2
    "add9" to listOf(0, 4, 7, 2),   // add9 (root, 3rd, 5th, 9th)
    "dim" to listOf(0, 3, 6)        // diminished
)

// Ukulele standard tuning open-string pitches, G-C-E-A string order, C=0.
private val UKULELE_OPEN_STRINGS = intArrayOf(7, 0, 4, 9)
private const val MAX_FRET_SEARCH = 12

private fun computeLowestFretShape(requiredTones: List<Int>, floor: Int): IntArray {
    val frets = IntArray(4)
    for (s in 0..3) {
        val openNote = UKULELE_OPEN_STRINGS[s]
        frets[s] = (floor..(floor + MAX_FRET_SEARCH)).first { f -> (openNote + f) % 12 in requiredTones }
    }

    // Second pass: fix any chord tone that ended up missing entirely
    // because two strings' independent searches collided on the same note.
    val covered = frets.indices.map { (UKULELE_OPEN_STRINGS[it] + frets[it]) % 12 }.toMutableSet()
    for (missing in requiredTones.filter { it !in covered }) {
        var bestString = -1
        var bestFret = Int.MAX_VALUE
        for (s in 0..3) {
            val openNote = UKULELE_OPEN_STRINGS[s]
            val fret = (floor..(floor + MAX_FRET_SEARCH)).firstOrNull { f -> (openNote + f) % 12 == missing } ?: continue
            if (fret < bestFret) {
                bestFret = fret
                bestString = s
            }
        }
        if (bestString >= 0) {
            frets[bestString] = bestFret
            covered.add(missing)
        }
    }

    return frets
}

/**
 * Returns the 4 fret numbers (G, C, E, A string order) for a chord symbol,
 * or null if the chord's quality isn't in the supported set above. Slash
 * chords (e.g. "G/F#") are simplified to just the part before the slash —
 * properly voicing a specific bass note would need a different fretboard
 * search entirely, which felt like more complexity than this feature
 * warranted right now.
 *
 * variant 0 is the low-position search (lowest fret per string, starting
 * from the open string). variant 1 is a genuinely different alternate
 * voicing — the search is forced to start above whatever fret the low
 * version's highest string used, guaranteeing it can't accidentally come
 * out identical to variant 0.
 */
/**
 * variant 0 is the low-position search (lowest fret per string, starting
 * from the open string). Each variant above 0 is a genuinely different,
 * higher-up-the-neck voicing — found by re-running the same search but
 * forced to start above whatever fret the previous variant's highest
 * string used, guaranteeing each step is distinct rather than risking a
 * repeat.
 */
private fun ukuleleShapeFor(chordSymbol: String, variant: Int = 0): IntArray? {
    // Strip trailing "*" — UG's convention for "non-standard voicing, see
    // the tab's notes," not an actual chord quality. The underlying
    // harmony is still the plain chord (e.g. "G*" is still just G major),
    // so without this it would fail to match anything and show as "?"
    // even though it's a completely ordinary, playable chord.
    val cleaned = chordSymbol.trim().trimEnd('*')
    val mainPart = cleaned.split("/")[0]
    val match = CHORD_ROOT_REGEX.find(mainPart) ?: return null
    val rootIdx = noteIndex(match.groupValues[1]) ?: return null
    val intervals = CHORD_QUALITY_INTERVALS[match.groupValues[2]] ?: return null
    val requiredTones = intervals.map { (rootIdx + it) % 12 }.distinct()

    var shape = computeLowestFretShape(requiredTones, floor = 0)
    repeat(variant) {
        shape = computeLowestFretShape(requiredTones, floor = shape.max() + 1)
    }
    return shape
}

/** All unique chord symbols used in the song, in order of first appearance, transposed. */
private fun uniqueChordsIn(tab: TabResponse, transposeSemitones: Int): List<String> {
    val seen = LinkedHashSet<String>()
    for (line in tab.lines) {
        for (chord in line.chords) {
            seen.add(transposeChordSymbol(chord.symbol, transposeSemitones))
        }
    }
    return seen.toList()
}

// How many fingering positions to cycle through before wrapping back to
// the low position — beyond this, frets climb high enough up the neck
// that further variants stop being practically useful.
private const val MAX_DIAGRAM_VARIANTS = 4

/**
 * A small fretboard diagram: 4 vertical strings, a window of frets starting
 * wherever the lowest fret in this specific shape falls (so it always shows
 * a compact ~4-fret window regardless of how high up the neck the shape
 * sits). No dot at a string's row means that string is played open —
 * ukulele chords essentially never mute a string, so this simpler
 * convention avoids needing an explicit "open" marker that risked being
 * clipped at the very top edge of the diagram.
 *
 * Tappable — cycles through progressively higher-up-the-neck fingerings
 * each tap, wrapping back to the low position after MAX_DIAGRAM_VARIANTS
 * steps. Self-contained: each diagram instance tracks its own current
 * variant, so tapping one chord's diagram doesn't affect any other.
 */
@Composable
private fun UkuleleChordDiagram(label: String, modifier: Modifier = Modifier) {
    var variant by remember(label) { mutableStateOf(0) }
    val frets = remember(label, variant) { ukuleleShapeFor(label, variant) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clickable { variant = (variant + 1) % MAX_DIAGRAM_VARIANTS }
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        if (frets == null) {
            Box(Modifier.size(width = 40.dp, height = 56.dp), contentAlignment = Alignment.Center) {
                Text("?", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
            }
        } else {
            val minFret = frets.min()
            val startFret = if (minFret <= 1) 0 else minFret
            val fretWindow = 4
            val dotColor = MaterialTheme.colorScheme.primary
            val lineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)

            // Finger numbers only, no barre bar: strings sharing the
            // lowest fretted position get the same finger number (still
            // useful info — it hints a barre may be possible), but a
            // connecting bar was drawn purely based on "2+ strings share a
            // fret," without checking whether those strings are actually
            // adjacent. A real barre only works pressing a contiguous run
            // of strings with one finger — G major computes to [0,2,3,2],
            // where the C and A strings share fret 2 but aren't adjacent
            // (the E-string sits between them at a different fret), so a
            // bar drawn between them would incorrectly stretch across a
            // string it has nothing to do with. Simpler and always
            // correct: just show every fretted string as its own dot.
            val fingerForFret = remember(frets) {
                val map = mutableMapOf<Int, Int>()
                var nextFinger = 1
                for (f in frets.filter { it > 0 }.distinct().sorted()) {
                    map[f] = nextFinger
                    nextFinger++
                }
                map
            }

            Canvas(modifier = Modifier.size(width = 40.dp, height = 56.dp)) {
                // Reserve a small band above the fretboard grid for
                // open-string circles, so they have somewhere to render
                // without getting clipped at the very top edge.
                val openRowHeight = 10f
                val gridTop = openRowHeight
                val gridHeight = size.height - openRowHeight
                val stringGap = size.width / 3f
                val fretGap = gridHeight / fretWindow

                fun rowFor(fret: Int): Int = if (startFret == 0) {
                    fret.coerceIn(1, fretWindow)
                } else {
                    (fret - startFret + 1).coerceIn(1, fretWindow)
                }

                // Open-string circles
                for (s in 0..3) {
                    if (frets[s] == 0) {
                        val x = s * stringGap
                        drawCircle(
                            lineColor, radius = 3f, center = Offset(x, openRowHeight / 2f),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }

                // Strings
                for (s in 0..3) {
                    val x = s * stringGap
                    drawLine(lineColor, Offset(x, gridTop), Offset(x, size.height), strokeWidth = 2f)
                }
                // Nut (thick) or plain top border (thin, when starting above fret 0)
                drawLine(
                    lineColor, Offset(0f, gridTop), Offset(size.width, gridTop),
                    strokeWidth = if (startFret == 0) 5f else 1.5f
                )
                // Fret lines
                for (f in 1..fretWindow) {
                    val y = gridTop + f * fretGap
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }

                // Every fretted string as its own dot
                for (s in 0..3) {
                    val fret = frets[s]
                    if (fret == 0) continue
                    val x = s * stringGap
                    val row = rowFor(fret)
                    val y = gridTop + (row - 0.5f) * fretGap
                    drawCircle(dotColor, radius = 7f, center = Offset(x, y))
                    fingerForFret[fret]?.let { drawCenteredNumber(it, Offset(x, y)) }
                }
            }
            if (startFret > 0) {
                Text("${startFret}fr", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
    }
}

/** Draws a small centered white number (a finger number) at the given point — uses the native Canvas since Compose's DrawScope has no built-in text primitive. */
private fun DrawScope.drawCenteredNumber(number: Int, center: Offset) {
    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 13f
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            isAntiAlias = true
        }
        val textY = center.y - (paint.descent() + paint.ascent()) / 2f
        drawText(number.toString(), center.x, textY, paint)
    }
}

// Rough estimate of how many monospace characters fit on one line at the
// chord/lyric font size on a typical round Wear OS display.
private const val WRAP_WIDTH = 18

// Speed is a multiplier (1x = normal), ramped smoothly while holding the
// right (faster) or left (slower) half of the screen — but pauses briefly
// at each "notch" value along the way rather than ramping continuously,
// so you can feel/see it settle at readable values like 1x, 1.5x, 2x.
private const val SPEED_MULTIPLIER_MIN = 0.2f
private const val SPEED_MULTIPLIER_MAX = 3.0f
private const val SPEED_MULTIPLIER_DEFAULT = 1.0f
private const val BASE_PIXELS_PER_FRAME = 0.8f // scroll amount per ~16ms frame at 1x transition speed
// Each line pauses in the middle of the screen for chordCount × this many
// seconds before advancing — a direct, absolute pacing rule rather than a
// relative heuristic: a 4-chord instrumental line gets 8 seconds, a
// 1-chord line gets 2, a lyric-only line with no chords doesn't dwell at
// all. Scaled by speedMultiplier, so speeding up via swipe shortens every
// line's dwell proportionally rather than only affecting transition speed
// between lines.
private const val SECONDS_PER_CHORD_DEFAULT = 1.0f
// How fast to creep during a line's dwell period, as a fraction of normal
// transition speed — 0 would be a full stop (looks frozen), 1 would be no
// slowdown at all. A small fraction keeps visible forward motion so it
// doesn't look stuck, while still meaningfully lingering on the line.
private const val DWELL_CREEP_FACTOR = 0.15f
private val SPEED_NOTCHES = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f)

// Window within which consecutive taps count toward a multi-tap gesture.
private const val MULTI_TAP_WINDOW_MS = 350L

// A press shorter than this counts as a tap; longer counts as a hold (for
// speed adjustment) and never triggers tap behavior at all.
private const val TAP_VS_HOLD_THRESHOLD_MS = 250L

// A swipe up must start within this fraction of the screen height from the
// bottom edge, and travel at least this many pixels upward, to open the
// chord sheet — keeps it distinct from ordinary vertical touch elsewhere.
private const val SWIPE_UP_ZONE_FRACTION = 0.8f
private const val SWIPE_UP_MIN_DISTANCE_PX = 60f

private enum class GestureType { HORIZONTAL_SPEED, VERTICAL_SWIPE_UP }

/** Formats a speed multiplier as "1x", "1.5x", "0.5x", etc. — whole numbers drop the decimal. */
private fun formatSpeedMultiplier(multiplier: Float): String {
    val rounded = Math.round(multiplier * 10) / 10f
    val text = if (rounded == rounded.toInt().toFloat()) {
        rounded.toInt().toString()
    } else {
        "%.1f".format(rounded)
    }
    return "${text}x"
}

private fun unsafeBreakPositions(text: String, length: Int): BooleanArray {
    val unsafe = BooleanArray(length + 1)
    var i = 0
    while (i < text.length) {
        if (text[i] != ' ') {
            val tokenStart = i
            while (i < text.length && text[i] != ' ') i++
            for (p in (tokenStart + 1) until i) unsafe[p] = true
        } else {
            i++
        }
    }
    return unsafe
}

private fun chunkLinePair(overlay: String, lyrics: String): List<Pair<String, String>> {
    val maxLen = maxOf(overlay.length, lyrics.length)
    if (maxLen <= WRAP_WIDTH) return listOf(overlay to lyrics)

    val unsafeOverlay = unsafeBreakPositions(overlay, maxLen)
    val unsafeLyrics = unsafeBreakPositions(lyrics, maxLen)

    val chunks = mutableListOf<Pair<String, String>>()
    var start = 0
    while (start < maxLen) {
        val hardLimit = minOf(start + WRAP_WIDTH, maxLen)
        var end = hardLimit
        while (end > start + 1 && (unsafeOverlay[end] || unsafeLyrics[end])) {
            end--
        }
        if (end == start) end = hardLimit

        val overlayChunk = if (start < overlay.length) overlay.substring(start, end.coerceAtMost(overlay.length)) else ""
        val lyricsChunk = if (start < lyrics.length) lyrics.substring(start, end.coerceAtMost(lyrics.length)) else ""
        chunks.add(overlayChunk.trimEnd() to lyricsChunk.trimEnd())
        start = end
        while (start < maxLen && start < lyrics.length && lyrics[start] == ' ' &&
            (start >= overlay.length || overlay[start] == ' ')) {
            start++
        }
    }
    return chunks
}

private fun safeInsertPosition(text: CharSequence, pos: Int): Int {
    var p = pos.coerceIn(0, text.length)
    while (p > 0 && p < text.length && text[p - 1] != ' ' && text[p] != ' ') {
        p--
    }
    return p
}

private fun buildAlignedLine(line: ChordLine): Pair<String, String> {
    if (line.chords.isEmpty()) return "" to line.lyrics

    val lyrics = StringBuilder(line.lyrics)
    val overlay = StringBuilder(" ".repeat(line.lyrics.length))
    var shift = 0
    var prevEnd = 0

    for (chord in line.chords.sortedBy { it.offset }) {
        val naturalPos = (chord.offset + shift).coerceAtLeast(0)
        val pos = maxOf(naturalPos, prevEnd)
        val extra = pos - naturalPos
        if (extra > 0) {
            val insertAt = safeInsertPosition(lyrics, prevEnd)
            val padding = " ".repeat(extra)
            lyrics.insert(insertAt, padding)
            overlay.insert(insertAt.coerceAtMost(overlay.length), padding)
            shift += extra
        }
        while (overlay.length < pos + chord.symbol.length) overlay.append(' ')
        for (i in chord.symbol.indices) {
            val idx = pos + i
            if (idx < overlay.length) overlay.setCharAt(idx, chord.symbol[i])
        }
        prevEnd = pos + chord.symbol.length + 2
    }
    return overlay.toString() to lyrics.toString()
}

@Composable
fun ChordScreen(tabId: Long, transposeSemitones: Int = 0) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf<TabResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var speedMultiplier by remember(tabId) {
        mutableStateOf(SpeedPreferences.getSpeed(context, tabId) ?: SPEED_MULTIPLIER_DEFAULT)
    }
    var rotated by remember { mutableStateOf(false) }
    var showChordSheet by remember { mutableStateOf(false) }

    val listState = rememberScalingLazyListState()
    val chordSheetListState = rememberScalingLazyListState()
    val scope = rememberCoroutineScope()

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
        }
    }

    LaunchedEffect(tabId) {
        try {
            tab = ApiClient.api.getTab(tabId)
        } catch (e: Exception) {
            error = "Couldn't load tab: ${e.message}"
        }
    }

    // Maps each item index to which logical LINE it belongs to (a stable
    // per-line identifier, shared across however many chunks that line
    // wrapped into) and how many chords that line has — lineIndex is what
    // lets the dwell timer below detect "we've moved to a genuinely
    // different line" rather than just "the item index changed," since a
    // multi-chunk line's chunks all share the same lineIndex and shouldn't
    // each restart the dwell clock. lineIndex is -1 for header/spacer/
    // section-header items, which never dwell at all.
    data class LineScrollMeta(val lineIndex: Int, val chordCount: Int)

    val itemMetas = remember(tab, transposeSemitones) {
        val metas = mutableListOf<LineScrollMeta>()
        metas.add(LineScrollMeta(-1, 0)) // header item
        var lineCounter = 0

        for (line in tab?.lines.orEmpty()) {
            val isSectionHeader = line.chords.isEmpty() && SECTION_HEADER_REGEX.matches(line.lyrics)
            val isBlankSpacer = line.lyrics.isBlank() && line.chords.isEmpty()
            when {
                isBlankSpacer -> metas.add(LineScrollMeta(-1, 0))
                isSectionHeader -> metas.add(LineScrollMeta(-1, 0))
                else -> {
                    val chordCount = line.chords.size
                    val thisLineIndex = lineCounter++

                    val transposedLine = if (transposeSemitones == 0) line else line.copy(
                        chords = line.chords.map { it.copy(symbol = transposeChordSymbol(it.symbol, transposeSemitones)) }
                    )
                    val (overlay, alignedLyrics) = buildAlignedLine(transposedLine)
                    val chunkCount = chunkLinePair(overlay, alignedLyrics).size
                    repeat(chunkCount) { metas.add(LineScrollMeta(thisLineIndex, chordCount)) }
                }
            }
        }
        metas
    }

    // Tracks the dwell timer: which line is currently being dwelled on,
    // and when that dwell started.
    var dwellLineIndex by remember { mutableStateOf(-2) } // -2 sentinel, never matches a real line or the header's -1
    var dwellStartTimeMs by remember { mutableStateOf(0L) }

    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (playing) {
            // Reverted from ScalingLazyListState.centerItemIndex back to
            // this manual approximation — despite centerItemIndex being
            // the library's own "intended" concept of center, it tested
            // as less accurate in practice than just picking the middle
            // entry of whatever's actually currently visible.
            val visibleItems = listState.layoutInfo.visibleItemsInfo
            val currentIndex = if (visibleItems.isNotEmpty()) {
                visibleItems[visibleItems.size / 2].index
            } else {
                0
            }
            val meta = itemMetas.getOrNull(currentIndex) ?: LineScrollMeta(-1, 0)

            // New line reached the middle — start its dwell clock.
            if (meta.lineIndex != dwellLineIndex) {
                dwellLineIndex = meta.lineIndex
                dwellStartTimeMs = System.currentTimeMillis()
            }

            // Header/spacer/section-header items (lineIndex -1) never
            // dwell — only real chord/lyric lines do, and only for as
            // many chords as they actually have (a lyric-only line with
            // zero chords doesn't dwell either).
            val requiredDwellMs = if (meta.lineIndex >= 0 && meta.chordCount > 0) {
                (meta.chordCount * SECONDS_PER_CHORD_DEFAULT * 1000 / speedMultiplier).toLong()
            } else {
                0L
            }
            val elapsedDwellMs = System.currentTimeMillis() - dwellStartTimeMs

            if (elapsedDwellMs < requiredDwellMs) {
                // Still within this line's required dwell time — creep
                // slowly rather than fully stopping, so it doesn't look
                // frozen/stuck. Full speed resumes once dwell is satisfied.
                listState.scrollBy(speedMultiplier * BASE_PIXELS_PER_FRAME * DWELL_CREEP_FACTOR)
            } else {
                listState.scrollBy(speedMultiplier * BASE_PIXELS_PER_FRAME)
            }
            delay(16)
        }
    }

    var isDraggingSpeed by remember { mutableStateOf(false) }

    ScreenScaffold(
        scrollState = if (showChordSheet) chordSheetListState else listState,
        timeText = {}
    ) { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .rotate(if (rotated) 90f else 0f)
        ) {
            when {
                error != null -> Text(error!!, modifier = Modifier.padding(16.dp))
                tab == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    val t = tab!!
                    var tapCount by remember { mutableStateOf(0) }
                    var tapJob by remember { mutableStateOf<Job?>(null) }

                    // Only mounted while the chord sheet is closed — having
                    // both ScalingLazyColumns exist simultaneously (even
                    // with one just visually covered by the other) is what
                    // broke rotary focus in both directions: ScreenScaffold
                    // appears to assume exactly one active list per screen,
                    // and dynamically swapping which one that is while both
                    // stay mounted left it unclear which should hold rotary
                    // focus. Only ever having one actually exist in the tree
                    // at a time avoids that ambiguity entirely. listState's
                    // scroll position is preserved regardless, since the
                    // state object itself lives outside this conditional.
                    if (!showChordSheet) {
                        ScalingLazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = listState,
                            contentPadding = contentPadding,
                            rotaryScrollableBehavior = RotaryScrollableDefaults.behavior(listState),
                            scalingParams = ScalingLazyColumnDefaults.scalingParams(
                                edgeScale = 1f,
                                edgeAlpha = 1f
                            )
                        ) {
                            item {
                                Column(modifier = Modifier.padding(horizontal = 10.dp)) {
                                    Text(
                                        text = t.title,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "${t.artist} · Capo ${t.capo} · ${transposeChordSymbol(t.key, transposeSemitones)}",
                                        fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                    Text(
                                        text = if (playing) "▶ ${formatSpeedMultiplier(speedMultiplier)} (tap to pause)" else "⏸ Tap: play/pause · hold sides: speed · double-tap: rotate · swipe up: chords",
                                        fontSize = 8.sp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                            }

                            for (line in t.lines) {
                                val isSectionHeader = line.chords.isEmpty() &&
                                        SECTION_HEADER_REGEX.matches(line.lyrics)
                                val isBlankSpacer = line.lyrics.isBlank() && line.chords.isEmpty()

                                when {
                                    isBlankSpacer -> {
                                        item { Spacer(Modifier.height(6.dp)) }
                                    }
                                    isSectionHeader -> {
                                        // Deliberately renders nothing — dropped
                                        // to reduce visual clutter. The blank
                                        // lines the song data already has around
                                        // section breaks (rendered as the small
                                        // spacer above) still mark the transition.
                                    }
                                    else -> {
                                        val transposedLine = if (transposeSemitones == 0) line else line.copy(
                                            chords = line.chords.map {
                                                it.copy(symbol = transposeChordSymbol(it.symbol, transposeSemitones))
                                            }
                                        )
                                        val (overlay, alignedLyrics) = buildAlignedLine(transposedLine)
                                        val chunks = chunkLinePair(overlay, alignedLyrics)
                                        for ((chunkIndex, chunk) in chunks.withIndex()) {
                                            val (overlayChunk, lyricsChunk) = chunk
                                            item {
                                                Column(
                                                    modifier = Modifier
                                                        .padding(horizontal = 10.dp)
                                                        .padding(bottom = if (chunkIndex == chunks.lastIndex) 2.dp else 0.dp)
                                                ) {
                                                    if (overlayChunk.isNotBlank()) {
                                                        Text(
                                                            text = overlayChunk,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 12.sp,
                                                            color = MaterialTheme.colorScheme.tertiary,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                    if (lyricsChunk.isNotBlank()) {
                                                        Text(
                                                            text = lyricsChunk,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 12.sp,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Transparent overlay dedicated entirely to gesture detection.
                    // Deliberately NOT on the ScalingLazyColumn itself — that
                    // composable has its own built-in touch-scroll gesture
                    // detector, and sharing one node between two competing
                    // gesture recognizers meant ours frequently got canceled.
                    // Bezel/rotary already handles scrolling reliably, so this
                    // overlay can safely claim all touch input for itself.
                    if (!showChordSheet) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val downTime = System.currentTimeMillis()
                                        val touchSlop = viewConfiguration.touchSlop
                                        val startedNearBottom = down.position.y > size.height * SWIPE_UP_ZONE_FRACTION
                                        var gestureType: GestureType? = null
                                        var totalDx = 0f
                                        var totalDy = 0f
                                        var dragStartSpeed = speedMultiplier
                                        val pxToSpeedRange = (SPEED_MULTIPLIER_MAX - SPEED_MULTIPLIER_MIN) / size.width.toFloat()

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break

                                            val dx = change.positionChange().x
                                            val dy = change.positionChange().y
                                            totalDx += dx
                                            totalDy += dy

                                            if (gestureType == null) {
                                                val exceededSlop = kotlin.math.abs(totalDx) > touchSlop || kotlin.math.abs(totalDy) > touchSlop
                                                if (exceededSlop) {
                                                    gestureType = if (kotlin.math.abs(totalDx) > kotlin.math.abs(totalDy)) {
                                                        GestureType.HORIZONTAL_SPEED
                                                    } else if (startedNearBottom && totalDy < 0) {
                                                        GestureType.VERTICAL_SWIPE_UP
                                                    } else {
                                                        GestureType.HORIZONTAL_SPEED
                                                    }
                                                    if (gestureType == GestureType.HORIZONTAL_SPEED) {
                                                        isDraggingSpeed = true
                                                        dragStartSpeed = speedMultiplier
                                                        totalDx = 0f
                                                    }
                                                }
                                            }

                                            when (gestureType) {
                                                GestureType.HORIZONTAL_SPEED -> {
                                                    change.consume()
                                                    speedMultiplier = (dragStartSpeed + totalDx * pxToSpeedRange)
                                                        .coerceIn(SPEED_MULTIPLIER_MIN, SPEED_MULTIPLIER_MAX)
                                                }
                                                GestureType.VERTICAL_SWIPE_UP -> change.consume()
                                                null -> {}
                                            }
                                        }

                                        when (gestureType) {
                                            GestureType.HORIZONTAL_SPEED -> {
                                                speedMultiplier = SPEED_NOTCHES.minByOrNull {
                                                    kotlin.math.abs(it - speedMultiplier)
                                                } ?: speedMultiplier
                                                isDraggingSpeed = false
                                                SpeedPreferences.setSpeed(context, tabId, speedMultiplier)
                                            }
                                            GestureType.VERTICAL_SWIPE_UP -> {
                                                if (totalDy < -SWIPE_UP_MIN_DISTANCE_PX) {
                                                    showChordSheet = true
                                                }
                                            }
                                            null -> {
                                                val heldMs = System.currentTimeMillis() - downTime
                                                if (heldMs <= TAP_VS_HOLD_THRESHOLD_MS) {
                                                    tapCount++
                                                    tapJob?.cancel()
                                                    tapJob = scope.launch {
                                                        delay(MULTI_TAP_WINDOW_MS)
                                                        when (tapCount) {
                                                            1 -> playing = !playing
                                                            2 -> rotated = !rotated
                                                        }
                                                        tapCount = 0
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                        )
                    }

                    if (isDraggingSpeed) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = formatSpeedMultiplier(speedMultiplier),
                                fontWeight = FontWeight.Bold,
                                fontSize = 34.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Chord sheet: all unique chords in the song with ukulele
                    // diagrams, revealed by swiping up from the bottom edge.
                    // Tap anywhere to dismiss.
                    if (showChordSheet) {
                        val chords = remember(t, transposeSemitones) { uniqueChordsIn(t, transposeSemitones) }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val downTime = System.currentTimeMillis()
                                        var totalMove = 0f
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            totalMove += kotlin.math.abs(change.positionChange().x) +
                                                    kotlin.math.abs(change.positionChange().y)
                                        }
                                        // Only dismiss on a genuine quick tap with little
                                        // movement — not on any touch-down, which would
                                        // otherwise hijack attempts to scroll the chord
                                        // list if it's too long to fit on screen. We never
                                        // call change.consume() here, so the ScalingLazyColumn
                                        // below still gets to handle its own scroll gesture
                                        // (touch or bezel) normally regardless.
                                        val heldMs = System.currentTimeMillis() - downTime
                                        if (heldMs <= TAP_VS_HOLD_THRESHOLD_MS && totalMove < 20f) {
                                            showChordSheet = false
                                        }
                                    }
                                }
                        ) {
                            ScalingLazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                state = chordSheetListState,
                                rotaryScrollableBehavior = RotaryScrollableDefaults.behavior(chordSheetListState),
                                contentPadding = PaddingValues(vertical = 20.dp, horizontal = 8.dp),
                                scalingParams = ScalingLazyColumnDefaults.scalingParams(
                                    edgeScale = 1f,
                                    edgeAlpha = 1f
                                )
                            ) {
                                item {
                                    Text(
                                        "Chords used",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                items(chords) { chordSymbol ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        UkuleleChordDiagram(
                                            label = chordSymbol,
                                            modifier = Modifier.width(50.dp)
                                        )
                                    }
                                }
                                item {
                                    Text(
                                        "Tap anywhere to close",
                                        fontSize = 8.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}