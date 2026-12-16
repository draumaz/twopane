package io.github.draumaz.twopane.data

import kotlin.math.abs
import kotlin.math.roundToInt

/** One printed line from a PDF page, with the layout hints needed to reflow it. */
data class PdfLine(
    val text: String,
    val fontSize: Float,
    val bold: Boolean,
    val x: Float,
    val endX: Float,
    val y: Float,
)

/** The lines of one PDF page and the page's width in the same coordinate space as [PdfLine.x]. */
data class PdfPage(val lines: List<PdfLine>, val width: Float)

class PdfReflow(val chapters: List<Chapter>, val toc: List<TocEntry>)

/**
 * Turns extracted PDF lines into the same paragraph/heading/chapter model EPUBs use, so PDFs
 * typeset, paginate and reflow like any other book instead of keeping their printed pages.
 */
object PdfText {
    private val Whitespace = Regex("\\s+")
    private val Digits = Regex("\\d+")
    private val PageNumber = Regex(
        "^(?:page\\s+)?(?:\\d{1,4}|[ivxlcdm]{1,7})[\\s.\\-–—]*$",
        RegexOption.IGNORE_CASE,
    )

    fun reflow(pages: List<PdfPage>): PdfReflow {
        val cleaned = pages.map { page ->
            PdfPage(
                page.lines.mapNotNull { line ->
                    if (!line.fontSize.isFinite() || line.fontSize <= 0f) return@mapNotNull null
                    if (!line.x.isFinite() || !line.endX.isFinite() || !line.y.isFinite()) return@mapNotNull null
                    val text = normalize(line.text)
                    if (text.isEmpty()) null else line.copy(text = text)
                },
                page.width,
            )
        }
        if (cleaned.all { it.lines.isEmpty() }) return PdfReflow(emptyList(), emptyList())

        val stripped = stripRunningHeads(cleaned)
        if (stripped.all { it.lines.isEmpty() }) return PdfReflow(emptyList(), emptyList())

        val bounds = HashMap<Int, Int>()
        for (page in stripped) for (line in page.lines) {
            val key = (line.fontSize * 2f).roundToInt()
            bounds[key] = (bounds[key] ?: 0) + line.text.length.coerceAtLeast(1)
        }
        val bodySize = bounds.maxByOrNull { it.value }?.key?.let { it / 2f } ?: 12f
        val allLines = stripped.flatMap { it.lines }
        val bodyLines = allLines.filter { it.fontSize <= bodySize * 1.2f }.ifEmpty { allLines }
        val bodyLeft = percentile(bodyLines.map { it.x }, 0.1f) ?: 0f
        val rightEdges = stripped.map { page ->
            val body = page.lines.filter { it.fontSize <= bodySize * 1.2f }.ifEmpty { page.lines }
            percentile(body.map { it.endX }, 0.9f)
                ?: page.width.takeIf { it.isFinite() && it > 0f }?.times(0.9f)
                ?: Float.MAX_VALUE
        }

        val chapters = mutableListOf<Chapter>()
        var blocks = mutableListOf<Block>()
        val toc = mutableListOf<TocEntry>()
        var currentTitle: String? = null
        val para = StringBuilder()
        var prev: PdfLine? = null
        var prevRightEdge = Float.MAX_VALUE
        var prevPage = -1
        var openHeadingOnly = false
        var headingPage = -1

        fun flushParagraph() {
            val text = para.toString().trim()
            if (text.isNotEmpty()) blocks += Block(BlockKind.Body, text)
            para.setLength(0)
            prev = null
        }

        for ((pageIndex, page) in stripped.withIndex()) {
            val rightEdge = rightEdges[pageIndex]
            for (line in page.lines) {
                val chapterLike = isChapterLike(line, bodySize)
                val subheading = !chapterLike && isSubheading(line, bodySize)
                if (chapterLike) {
                    flushParagraph()
                    if (openHeadingOnly && blocks.size == 1 && headingPage == pageIndex && currentTitle != null) {
                        // A title set over two lines is one chapter heading, not two chapters.
                        val combined = currentTitle + " " + line.text
                        currentTitle = combined
                        blocks[0] = Block(BlockKind.Heading, combined, level = 2)
                        val entry = toc.last()
                        toc[toc.lastIndex] = TocEntry(combined, entry.chapter, entry.block, entry.depth)
                        continue
                    }
                    if (blocks.isNotEmpty()) {
                        chapters += Chapter(currentTitle, blocks, emptyMap())
                        blocks = mutableListOf()
                    }
                    currentTitle = line.text
                    toc += TocEntry(line.text, chapters.size, 0, 0)
                    blocks += Block(BlockKind.Heading, line.text, level = 2)
                    openHeadingOnly = true
                    headingPage = pageIndex
                    continue
                }
                if (subheading) {
                    flushParagraph()
                    blocks += Block(BlockKind.Heading, line.text, level = 3)
                    openHeadingOnly = false
                    continue
                }
                openHeadingOnly = false

                val previous = prev
                if (para.isNotEmpty() && previous != null &&
                    shouldBreak(previous, line, prevPage, pageIndex, prevRightEdge, bodySize, bodyLeft)
                ) {
                    flushParagraph()
                }
                if (para.isEmpty()) {
                    para.append(line.text)
                } else if (previous != null && endsHyphen(previous.text)) {
                    // "differ-" + "ent" drops the hyphen; "Proto-" + "Mongolic" keeps it.
                    if (line.text.firstOrNull()?.isLowerCase() == true) para.setLength(para.length - 1)
                    para.append(line.text)
                } else {
                    para.append(' ').append(line.text)
                }
                prev = line
                prevRightEdge = rightEdge
                prevPage = pageIndex
            }
        }
        flushParagraph()
        if (blocks.isNotEmpty()) chapters += Chapter(currentTitle, blocks, emptyMap())

        if (toc.isEmpty() && chapters.isNotEmpty()) {
            val chunked = chapters.flatMap { it.blocks }.chunked(400)
                .map { Chapter(null, it, emptyMap()) }
            return PdfReflow(chunked, emptyList())
        }
        return PdfReflow(chapters, toc)
    }

    private fun stripRunningHeads(pages: List<PdfPage>): List<PdfPage> {
        val keyPages = HashMap<String, MutableSet<Int>>()
        for ((pageIndex, page) in pages.withIndex()) {
            val last = page.lines.lastIndex
            for ((i, line) in page.lines.withIndex()) {
                if (i >= 2 && i <= last - 2) continue
                val key = boundaryKey(line.text)
                keyPages.getOrPut(key) { mutableSetOf() }.add(pageIndex)
            }
        }
        val threshold = maxOf(2, pages.size / 3)
        return pages.map { page ->
            val last = page.lines.lastIndex
            PdfPage(
                page.lines.filterIndexed { i, line ->
                    if (i >= 2 && i <= last - 2) return@filterIndexed true
                    if (PageNumber.matches(line.text)) return@filterIndexed false
                    if (pages.size < 4) return@filterIndexed true
                    val key = boundaryKey(line.text)
                    val validKey = key.length in 2..100 && key.any { it.isLetter() }
                    !(validKey && (keyPages[key]?.size ?: 0) >= threshold)
                },
                page.width,
            )
        }
    }

    private fun boundaryKey(text: String): String = Digits.replace(text.lowercase(), "#")

    private fun isChapterLike(line: PdfLine, bodySize: Float): Boolean {
        val t = line.text
        if (t.length > 120) return false
        if (TextParser.isChapterLine(t)) return true
        if (line.fontSize >= bodySize * 1.35f) return true
        return t.length <= 60 &&
            t == t.uppercase() &&
            t.any { it.isLetter() } &&
            !t.endsWith(".") &&
            line.fontSize >= bodySize * 1.05f
    }

    private fun isSubheading(line: PdfLine, bodySize: Float): Boolean {
        val t = line.text
        if (t.length > 100) return false
        if (line.fontSize >= bodySize * 1.15f) return true
        return line.bold && line.fontSize >= bodySize * 1.02f && !t.endsWith(".")
    }

    private fun shouldBreak(
        prev: PdfLine,
        cur: PdfLine,
        prevPage: Int,
        page: Int,
        prevRightEdge: Float,
        bodySize: Float,
        bodyLeft: Float,
    ): Boolean {
        if (endsHyphen(prev.text)) return false
        if (abs(cur.fontSize - prev.fontSize) > bodySize * 0.15f) return true
        val short = prev.endX < prevRightEdge - prev.fontSize * 2f
        if (prevPage != page) return short
        if (cur.y - prev.y > maxOf(prev.fontSize, cur.fontSize) * 1.8f) return true
        if (cur.x > bodyLeft + cur.fontSize * 0.8f) return true
        return short
    }

    private fun endsHyphen(text: String): Boolean =
        text.endsWith("-") || text.endsWith("\u2010") || text.endsWith("\u2011")

    private fun normalize(raw: String): String {
        val out = StringBuilder(raw.length)
        for (c in raw) {
            when (c) {
                '\u00AD' -> out.append('-')
                '\u00A0', '\t', '\n', '\r' -> out.append(' ')
                '\u200B', '\uFEFF' -> Unit
                '\uFB00' -> out.append("ff")
                '\uFB01' -> out.append("fi")
                '\uFB02' -> out.append("fl")
                '\uFB03' -> out.append("ffi")
                '\uFB04' -> out.append("ffl")
                else -> out.append(c)
            }
        }
        return out.toString().replace(Whitespace, " ").trim()
    }

    private fun percentile(values: List<Float>, fraction: Float): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val index = ((sorted.size - 1) * fraction).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }
}
