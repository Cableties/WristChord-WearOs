package com.example.mobilewristchord

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobilewristchord.data.ChordLine
import com.example.mobilewristchord.data.TabResponse

// Phone screens are much wider than a watch face, so this can be far more
// generous than the watch's WRAP_WIDTH (18) — tune if lines still wrap
// awkwardly on narrower phones.
private const val WRAP_WIDTH = 42

private val SECTION_HEADER_REGEX = Regex("""^\s*\[[^\]]+]\s*$""")

// --- Chord transposition ---
// Shifts a chord's root note by semitones, e.g. "Em7" + 2 -> "F#m7".
// Always spells results with sharps (not flats) — a simplification: a
// fully "correct" transposer would pick sharp or flat spelling based on
// the target key's usual convention, but that needs reliably parsing the
// song's key signature too, which isn't worth the complexity here. Sharp
// spelling is unambiguous and readable even if not always the spelling a
// musician would write by hand.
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

/** Transposes a full chord symbol, including slash chords like "G/F#". */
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
// See the watch's ChordScreen.kt for the full explanation: this computes
// each chord directly from music theory (lowest fret per string that
// lands on an actual chord tone) rather than transposing one hardcoded
// reference shape, which is what caused chords like G major to show an
// awkward high-fret version instead of the standard easy 0,2,3,2 shape.
private val CHORD_QUALITY_INTERVALS: Map<String, List<Int>> = mapOf(
    "" to listOf(0, 4, 7),
    "m" to listOf(0, 3, 7),
    "7" to listOf(0, 4, 7, 10),
    "m7" to listOf(0, 3, 7, 10),
    "maj7" to listOf(0, 4, 7, 11),
    "sus4" to listOf(0, 5, 7),
    "7sus4" to listOf(0, 5, 7, 10),
    "sus2" to listOf(0, 2, 7),
    "add9" to listOf(0, 4, 7, 2),
    "dim" to listOf(0, 3, 6)
)

private val UKULELE_OPEN_STRINGS = intArrayOf(7, 0, 4, 9)
private const val MAX_FRET_SEARCH = 12

private fun computeLowestFretShape(requiredTones: List<Int>, floor: Int): IntArray {
    val frets = IntArray(4)
    for (s in 0..3) {
        val openNote = UKULELE_OPEN_STRINGS[s]
        frets[s] = (floor..(floor + MAX_FRET_SEARCH)).first { f -> (openNote + f) % 12 in requiredTones }
    }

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
 * variant 0 is the low-position search. Each variant above 0 is a
 * genuinely different, higher-up-the-neck voicing — found by re-running
 * the search but forced to start above whatever fret the previous
 * variant's highest string used.
 */
private fun ukuleleShapeFor(chordSymbol: String, variant: Int = 0): IntArray? {
    // Strip trailing "*" — UG's convention for "non-standard voicing, see
    // the tab's notes," not an actual chord quality. See the watch's
    // ChordScreen.kt for the full explanation.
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
// the low position.
private const val MAX_DIAGRAM_VARIANTS = 4

/**
 * Same fretboard-diagram approach as the watch — see ChordScreen.kt for
 * the rendering-convention notes. Tappable — cycles through progressively
 * higher-up-the-neck fingerings each tap, wrapping back to the low
 * position after MAX_DIAGRAM_VARIANTS steps. Self-contained: each diagram
 * instance tracks its own variant independently.
 */
@Composable
fun UkuleleChordDiagram(label: String, modifier: Modifier = Modifier) {
    var variant by remember(label) { mutableStateOf(0) }
    val frets = remember(label, variant) { ukuleleShapeFor(label, variant) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clickable { variant = (variant + 1) % MAX_DIAGRAM_VARIANTS }
    ) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        if (frets == null) {
            Box(Modifier.size(width = 48.dp, height = 64.dp), contentAlignment = Alignment.Center) {
                Text("?", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
            }
        } else {
            val minFret = frets.min()
            val startFret = if (minFret <= 1) 0 else minFret
            val fretWindow = 4
            val dotColor = MaterialTheme.colorScheme.primary
            val lineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)

            // Finger numbers only, no barre bar — see the watch's
            // ChordScreen.kt for the full explanation of why: barre
            // detection only checked "2+ strings share a fret," not
            // whether those strings are adjacent, so it could draw a bar
            // stretching across a string that has nothing to do with it.
            val fingerForFret = remember(frets) {
                val map = mutableMapOf<Int, Int>()
                var nextFinger = 1
                for (f in frets.filter { it > 0 }.distinct().sorted()) {
                    map[f] = nextFinger
                    nextFinger++
                }
                map
            }

            Canvas(modifier = Modifier.size(width = 48.dp, height = 64.dp)) {
                val openRowHeight = 12f
                val gridTop = openRowHeight
                val gridHeight = size.height - openRowHeight
                val stringGap = size.width / 3f
                val fretGap = gridHeight / fretWindow

                fun rowFor(fret: Int): Int = if (startFret == 0) {
                    fret.coerceIn(1, fretWindow)
                } else {
                    (fret - startFret + 1).coerceIn(1, fretWindow)
                }

                for (s in 0..3) {
                    if (frets[s] == 0) {
                        val x = s * stringGap
                        drawCircle(
                            lineColor, radius = 3.5f, center = Offset(x, openRowHeight / 2f),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }

                for (s in 0..3) {
                    val x = s * stringGap
                    drawLine(lineColor, Offset(x, gridTop), Offset(x, size.height), strokeWidth = 2.5f)
                }
                drawLine(
                    lineColor, Offset(0f, gridTop), Offset(size.width, gridTop),
                    strokeWidth = if (startFret == 0) 6f else 2f
                )
                for (f in 1..fretWindow) {
                    val y = gridTop + f * fretGap
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }

                for (s in 0..3) {
                    val fret = frets[s]
                    if (fret == 0) continue
                    val x = s * stringGap
                    val row = rowFor(fret)
                    val y = gridTop + (row - 0.5f) * fretGap
                    drawCircle(dotColor, radius = 8f, center = Offset(x, y))
                    fingerForFret[fret]?.let { drawCenteredNumber(it, Offset(x, y)) }
                }
            }
            if (startFret > 0) {
                Text("${startFret}fr", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
    }
}

/** Draws a small centered white number (a finger number) — uses the native Canvas since Compose's DrawScope has no built-in text primitive. */
private fun DrawScope.drawCenteredNumber(number: Int, center: Offset) {
    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 15f
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            isAntiAlias = true
        }
        val textY = center.y - (paint.descent() + paint.ascent()) / 2f
        drawText(number.toString(), center.x, textY, paint)
    }
}

/**
 * Same alignment approach as the watch's ChordScreen.kt — see there for the
 * full explanation. Chord names are frequently wider than the short word
 * they sit above; when that would make two chords collide, the padding
 * needed gets inserted into both the overlay and the lyrics, shifting
 * words right along with their chord rather than leaving them behind.
 */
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
    var prevEnd = 0 // position immediately after the previously-placed chord — the only safe insert point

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

/** Same word/chord-boundary-aware wrapping as the watch — see ChordScreen.kt. */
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

/**
 * Full chord/lyric preview so you can see what a song actually looks like
 * before deciding to save it to the watch. `onSave` and `onBack` are both
 * simple callbacks — this screen holds no save-state itself, the caller
 * (WristChordPhoneApp) owns that.
 */
@Composable
fun ChordPreviewScreen(
    tab: TabResponse?,
    loading: Boolean,
    error: String?,
    alreadySaved: Boolean,
    isEditing: Boolean = false,
    initialTransposeSemitones: Int = 0,
    onBack: () -> Unit,
    onSave: (transposeSemitones: Int) -> Unit
) {
    var transposeSemitones by remember(tab?.id) { mutableStateOf(initialTransposeSemitones) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("← Back") }
            Button(
                onClick = { onSave(transposeSemitones) },
                // Editing an already-saved song keeps Save enabled (so a
                // new transpose value can actually be applied) rather than
                // disabling it just because the song is already in the
                // list, which is what alreadySaved alone would otherwise do.
                enabled = (isEditing || !alreadySaved) && tab != null
            ) {
                Text(if (isEditing) "Update" else if (alreadySaved) "Saved" else "Save")
            }
        }
        Spacer(Modifier.height(12.dp))

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text(error, color = MaterialTheme.colorScheme.error)
            tab != null -> {
                Text(tab.title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${tab.artist} · Capo ${tab.capo} · ${transposeChordSymbol(tab.key, transposeSemitones)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Transpose", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(12.dp))
                    OutlinedButton(onClick = { transposeSemitones-- }) { Text("−") }
                    Text(
                        text = if (transposeSemitones == 0) "Original" else
                            (if (transposeSemitones > 0) "+$transposeSemitones" else "$transposeSemitones"),
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    OutlinedButton(onClick = { transposeSemitones++ }) { Text("+") }
                }
                Spacer(Modifier.height(16.dp))

                val uniqueChords = remember(tab, transposeSemitones) { uniqueChordsIn(tab, transposeSemitones) }
                Text("Chords used", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                LazyRow {
                    items(uniqueChords) { chordSymbol ->
                        UkuleleChordDiagram(
                            label = chordSymbol,
                            modifier = Modifier.width(60.dp).padding(horizontal = 4.dp)
                        )
                    }
                }
                Text(
                    "Tap a chord to see other fingerings",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
                Spacer(Modifier.height(16.dp))

                LazyColumn(modifier = Modifier.weight(1f)) {
                    for (line in tab.lines) {
                        val isSectionHeader = line.chords.isEmpty() &&
                                SECTION_HEADER_REGEX.matches(line.lyrics)
                        val isBlankSpacer = line.lyrics.isBlank() && line.chords.isEmpty()

                        when {
                            isBlankSpacer -> item { Spacer(Modifier.height(10.dp)) }
                            isSectionHeader -> item {
                                Text(
                                    line.lyrics.trim(),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                            else -> {
                                val transposedLine = if (transposeSemitones == 0) line else line.copy(
                                    chords = line.chords.map {
                                        it.copy(symbol = transposeChordSymbol(it.symbol, transposeSemitones))
                                    }
                                )
                                val (overlay, alignedLyrics) = buildAlignedLine(transposedLine)
                                val chunks = chunkLinePair(overlay, alignedLyrics)
                                items(chunks) { (overlayChunk, lyricsChunk) ->
                                    Column {
                                        if (overlayChunk.isNotBlank()) {
                                            Text(
                                                overlayChunk,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.tertiary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        if (lyricsChunk.isNotBlank()) {
                                            Text(
                                                lyricsChunk,
                                                fontFamily = FontFamily.Monospace,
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
    }
}