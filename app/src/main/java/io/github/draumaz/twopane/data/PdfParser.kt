package io.github.draumaz.twopane.data

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File

/**
 * Reads PDFs as reflowable text: metadata for the shelf, and each page's printed lines handed to
 * [PdfText] so paragraphs and chapters are rebuilt instead of keeping fixed-size slides.
 */
object PdfParser {
    class Meta(val title: String?, val author: String?)

    fun readMeta(file: File): Meta = PDDocument.load(file).use { doc ->
        val info = doc.documentInformation
        Meta(
            title = info?.title?.trim()?.ifBlank { null },
            author = info?.author?.trim()?.ifBlank { null },
        )
    }

    fun parse(file: File, id: String, title: String, author: String?): Book {
        val pages = mutableListOf<PdfPage>()
        PDDocument.load(file).use { doc ->
            for (i in 0 until doc.numberOfPages) {
                val pdPage = doc.getPage(i)
                val box = pdPage.mediaBox ?: pdPage.cropBox
                val rotation = pdPage.rotation
                val rawWidth = if (rotation == 90 || rotation == 270) box.height else box.width
                val width = if (rawWidth.isFinite() && rawWidth > 0f) rawWidth else 612f
                val collector = LineCollector()
                collector.startPage = i + 1
                collector.endPage = i + 1
                collector.sortByPosition = true
                collector.getText(doc)
                pages += PdfPage(collector.lines, width)
            }
        }
        val reflow = PdfText.reflow(pages)
        return Book(id, title, author, reflow.chapters, reflow.toc)
    }

    /**
     * PDFBox reports a line as a series of word callbacks, grouped by its own line separator
     * hooks. Collect those words back into one line and drop rotated margin watermarks, which
     * would otherwise be chopped into stray words and paragraphs.
     */
    private class LineCollector : PDFTextStripper() {
        val lines = mutableListOf<PdfLine>()
        private val lineText = StringBuilder()
        private val linePositions = mutableListOf<TextPosition>()

        init {
            // Tightly kerned spaces can be narrower than the default tolerance assumes.
            averageCharTolerance = 0.2f
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>?) {
            val positions = textPositions ?: return
            if (positions.isEmpty() || text.isEmpty()) return
            lineText.append(text)
            linePositions.addAll(positions)
        }

        override fun writeWordSeparator() {
            if (lineText.isNotEmpty() && !lineText.last().isWhitespace()) lineText.append(' ')
        }

        override fun writeLineSeparator() {
            flushLine()
        }

        override fun startPage(page: PDPage) {
            flushLine()
            super.startPage(page)
        }

        override fun endPage(page: PDPage) {
            flushLine()
            super.endPage(page)
        }

        private fun flushLine() {
            val raw = lineText.toString()
            val positions = linePositions.toList()
            lineText.setLength(0)
            linePositions.clear()
            if (raw.isBlank() || positions.isEmpty()) return

            val dir = positions.firstOrNull { it.unicode.isNotBlank() }?.dir ?: 0f
            val normalized = ((dir % 360f) + 360f) % 360f
            if (normalized > 45f && normalized < 315f) return

            val clean = raw.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return

            val sizes = positions.map { it.fontSizeInPt }
            val avg = sizes.average().toFloat()
            val fontSize = if (avg.isFinite() && avg > 0f) avg else 12f
            val bold = positions.all { p ->
                val name = p.font?.name?.lowercase().orEmpty()
                "bold" in name || "black" in name || "heavy" in name ||
                    "semibold" in name || "demi" in name
            }
            val x = positions.minOf { it.xDirAdj }
            val endX = positions.maxOf { it.xDirAdj + it.widthDirAdj }
            val y = positions.first().yDirAdj
            if (!x.isFinite() || !endX.isFinite() || !y.isFinite()) return
            lines += PdfLine(clean, fontSize, bold, x, endX, y)
        }
    }
}
