package app.klipino

import app.klipino.core.JoinStyle
import app.klipino.core.inChosenOrder
import app.klipino.core.joinItems
import org.junit.Assert.*
import org.junit.Test

class TextJoinTest {
    private val two=listOf("First sentence.","Second sentence.")

    @Test fun severalItemsHaveAnEmptyLineBetweenThemByDefault() {
        assertEquals(JoinStyle.BLANK,JoinStyle.of("blank"))
        assertEquals(JoinStyle.BLANK,JoinStyle.entries.first())
        assertEquals("First sentence.\n\nSecond sentence.",joinItems(two,JoinStyle.BLANK))
        assertEquals("a\n\nb\n\nc",joinItems(listOf("a","b","c"),JoinStyle.BLANK))
    }
    @Test fun everyStyleKeepsTheTextsAndOnlyAddsItsMark() {
        assertEquals("First sentence.\nSecond sentence.",joinItems(two,JoinStyle.LINE))
        assertEquals("• First sentence.\n• Second sentence.",joinItems(two,JoinStyle.BULLET))
        assertEquals("- First sentence.\n- Second sentence.",joinItems(two,JoinStyle.DASH))
        assertEquals("1. a\n2. b\n3. c",joinItems(listOf("a","b","c"),JoinStyle.NUMBER))
        assertEquals("First sentence., Second sentence.",joinItems(two,JoinStyle.COMMA))
        assertEquals("First sentence. Second sentence.",joinItems(two,JoinStyle.SPACE))
    }
    @Test fun oneItemIsNeverChanged() {
        for(style in JoinStyle.entries) { assertEquals("only",joinItems(listOf("only"),style));assertEquals("",joinItems(emptyList(),style)) }
    }
    @Test fun anItemOfSeveralLinesKeepsItsLines() {
        assertEquals("1. line one\nline two\n2. b",joinItems(listOf("line one\nline two","b"),JoinStyle.NUMBER))
    }
    @Test fun anUnknownSavedChoiceFallsBackToTheEmptyLine() {
        assertEquals(JoinStyle.BLANK,JoinStyle.of("something else"))
        assertEquals(JoinStyle.entries.size,JoinStyle.keys.distinct().size)
    }
    @Test fun chosenTextsAreJoinedInTheOrderTheyWereChosen() {
        // The list shows the newest first; the person chose the oldest, then the newest, then the middle one.
        val rows=listOf(30L to "newest",20L to "middle",10L to "oldest")
        val chosen=LinkedHashSet<Long>().apply { add(10L);add(30L);add(20L) }
        assertEquals("oldest\n\nnewest\n\nmiddle",joinItems(inChosenOrder(rows,chosen) { it.first }.map { it.second },JoinStyle.BLANK))
        // Let go and chosen again: it moves to the end, as the selection does.
        chosen.remove(10L);chosen.add(10L)
        assertEquals(listOf("newest","middle","oldest"),inChosenOrder(rows,chosen) { it.first }.map { it.second })
        // A chosen entry that is gone from the list is left out, and nothing else moves.
        assertEquals(listOf("newest","oldest"),inChosenOrder(rows.filter { it.first!=20L },chosen) { it.first }.map { it.second })
    }
}
