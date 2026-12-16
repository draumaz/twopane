package io.github.draumaz.twopane.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextTest {
    private fun body(text: String, y: Float, x: Float = 72f, endX: Float = 350f) =
        PdfLine(text, 12f, false, x, endX, y)

    @Test
    fun stripsRunningHeadsPageNumbersAndDehyphenates() {
        val header = PdfLine("THE BOOK", 10f, false, 72f, 133f, 20f)
        val pages = listOf(
            PdfPage(
                listOf(
                    header,
                    body("It was a bright cold day in", 100f),
                    body("April, and the clocks were", 120f),
                    body("striking thir-", 140f),
                    body("teen.", 160f, endX = 100f),
                    PdfLine("1", 10f, false, 300f, 306f, 760f),
                ),
                612f,
            ),
            PdfPage(
                listOf(
                    header,
                    body("More text on page two.", 100f),
                    PdfLine("2", 10f, false, 300f, 306f, 760f),
                ),
                612f,
            ),
            PdfPage(
                listOf(
                    header,
                    body("And page three as well.", 100f),
                    PdfLine("3", 10f, false, 300f, 306f, 760f),
                ),
                612f,
            ),
            PdfPage(
                listOf(
                    header,
                    body("Finally page four ends.", 100f, endX = 200f),
                    PdfLine("4", 10f, false, 300f, 306f, 760f),
                ),
                612f,
            ),
        )
        val result = PdfText.reflow(pages)
        val text = result.chapters.flatMap { it.blocks }.joinToString(" ") { it.text }
        assertTrue(text.contains("striking thirteen."))
        assertFalse(text.contains("THE BOOK"))
        assertFalse(Regex("\\b[1-4]\\b").containsMatchIn(text))
    }

    @Test
    fun splitsChaptersAtHeadingsAndBuildsToc() {
        val pages = listOf(
            PdfPage(
                listOf(
                    PdfLine("CHAPTER I", 18f, true, 200f, 300f, 100f),
                    body("First chapter starts here.", 140f),
                ),
                612f,
            ),
            PdfPage(
                listOf(
                    PdfLine("CHAPTER II", 18f, true, 190f, 310f, 100f),
                    body("Second chapter text.", 140f),
                ),
                612f,
            ),
        )
        val result = PdfText.reflow(pages)
        assertEquals(2, result.chapters.size)
        assertEquals(BlockKind.Heading, result.chapters[0].blocks.first().kind)
        assertEquals(BlockKind.Heading, result.chapters[1].blocks.first().kind)
        assertEquals("CHAPTER I", result.chapters[0].blocks.first().text)
        assertEquals("CHAPTER II", result.chapters[1].blocks.first().text)
        assertEquals(listOf("CHAPTER I", "CHAPTER II"), result.toc.map { it.title })
        assertEquals(listOf(0, 1), result.toc.map { it.chapter })
    }

    @Test
    fun breaksParagraphsOnIndentOrLargeGap() {
        val pages = listOf(
            PdfPage(
                listOf(
                    body("The first paragraph runs long enough", 100f),
                    body("then a new paragraph starts here", 120f, x = 92f),
                ),
                612f,
            ),
        )
        val result = PdfText.reflow(pages)
        val blocks = result.chapters.single().blocks
        assertEquals(2, blocks.size)
        assertTrue(blocks.all { it.kind == BlockKind.Body })
    }

    @Test
    fun mergesConsecutiveTitleHeadingLines() {
        val pages = listOf(
            PdfPage(
                listOf(
                    PdfLine("LINGUISTIC EVIDENCE SUGGESTS", 18f, true, 150f, 350f, 100f),
                    PdfLine("THE SAME LANGUAGE", 18f, true, 180f, 320f, 122f),
                    body("The article starts here with plenty of ordinary body text.", 160f),
                ),
                612f,
            ),
        )
        val result = PdfText.reflow(pages)
        assertEquals(1, result.chapters.size)
        val title = "LINGUISTIC EVIDENCE SUGGESTS THE SAME LANGUAGE"
        assertEquals(title, result.chapters.single().title)
        assertEquals(title, result.chapters.single().blocks.first().text)
        assertEquals(title, result.toc.single().title)
    }

    @Test
    fun joinsCompoundHyphenWithoutSpace() {
        val pages = listOf(
            PdfPage(
                listOf(
                    body("was borrowed into Proto-", 100f),
                    body("Mongolic and spread.", 120f),
                ),
                612f,
            ),
        )
        val text = PdfText.reflow(pages).chapters.single().blocks.single().text
        assertEquals("was borrowed into Proto-Mongolic and spread.", text)
    }

    @Test
    fun returnsEmptyForNoLines() {
        val result = PdfText.reflow(emptyList())
        assertTrue(result.chapters.isEmpty())
        assertTrue(result.toc.isEmpty())
    }
}
