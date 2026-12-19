package com.example.features.ai

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun `parses screenshot gemini reply into ordered lists bullets bold and italic spans`() {
        val sample = """
            Here is a quick breakdown of your **274 250 ₸** in expenses for the period:

            **Top Expense Categories:**
            1. **Groceries:** 81 800 ₸ (30%)
            2. **Dining & Cafes:** 78 300 ₸ (29%) — *Over budget at 112% used*

            **Key Insights:**
            * **Major Spikes:** Dining & Cafes surged by ***+121%*** compared to your 3-month average. Transport also rose by **+48%**.
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        assertTrue(blocks[2] is MarkdownBlock.OrderedItem)
        assertTrue(blocks[3] is MarkdownBlock.OrderedItem)
        assertTrue(blocks.last() is MarkdownBlock.BulletItem)

        val diningLine = (blocks[3] as MarkdownBlock.OrderedItem).text
        val diningAnnotated = parseInlineMarkdown(diningLine, Color.Gray, Color.White, Color.Blue)
        assertEquals("Dining & Cafes: 78 300 ₸ (29%) — Over budget at 112% used", diningAnnotated.text)
        assertTrue(diningAnnotated.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(diningAnnotated.spanStyles.any { it.item.fontStyle == FontStyle.Italic })

        val spikesLine = (blocks.last() as MarkdownBlock.BulletItem).text
        val spikesAnnotated = parseInlineMarkdown(spikesLine, Color.Gray, Color.White, Color.Blue)
        assertEquals(
            "Major Spikes: Dining & Cafes surged by +121% compared to your 3-month average. Transport also rose by +48%.",
            spikesAnnotated.text,
        )
        assertTrue(
            spikesAnnotated.spanStyles.any {
                it.item.fontWeight == FontWeight.Bold && it.item.fontStyle == FontStyle.Italic
            },
        )
    }

    @Test
    fun `handles unclosed streaming markdown without dropping text`() {
        val partial = "You spent **120 000"
        val annotated = parseInlineMarkdown(partial, Color.Gray, Color.White, Color.Blue)
        assertEquals(partial, annotated.text)
    }

    @Test
    fun `gemini models include hydrogen helium neon argon and fall back cleanly from legacy values`() {
        assertEquals(
            listOf(
                GeminiModelOption.HYDROGEN,
                GeminiModelOption.HELIUM,
                GeminiModelOption.NEON,
                GeminiModelOption.ARGON,
            ),
            GeminiModelOption.entries,
        )
        assertEquals(GeminiModelOption.HELIUM, GeminiModelOption.fromDb("gemini-4-helium"))
        assertEquals(GeminiModelOption.NEON, GeminiModelOption.fromDb("gemini-4-neon"))
        assertEquals(GeminiModelOption.HYDROGEN, GeminiModelOption.fromDb("gemini-3.5-flash-lite"))
        assertEquals(GeminiThinkingEffort.LOW, GeminiThinkingEffort.fromDb("minimal"))
    }
}
