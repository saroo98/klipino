package app.klipino

import app.klipino.client.DaemonClient
import app.klipino.ui.QuickList
import org.junit.Assert.*
import org.junit.Test

class QuickListTest {
    private fun row(id:Long,pinned:Boolean=false)=DaemonClient.Row(id,id,"Synthetic $id",pinned=pinned)
    private fun ids(rows:List<DaemonClient.Row>)=rows.map { it.id }

    @Test fun pinnedComeFirstInTheirOwnOrderThenTheNewest() {
        // Pinned in the order they were put in, not by age; the newest list holds the pinned ones too.
        val pinned=listOf(row(2,true),row(9,true),row(5,true))
        val recent=listOf(row(10),row(9,true),row(8),row(5,true),row(4),row(2,true),row(1))
        assertEquals(listOf(2L,9,5,10,8,4,1),ids(QuickList.merge(pinned,recent,12)))
    }
    @Test fun theListStopsAtItsCap() {
        val pinned=listOf(row(3,true),row(7,true))
        val recent=(20L downTo 1).map { row(it,it==3L || it==7L) }
        val merged=QuickList.merge(pinned,recent,12)
        assertEquals(12,merged.size)
        assertEquals(listOf(3L,7,20,19,18,17,16,15,14,13,12,11),ids(merged))
        assertEquals(listOf(3L),ids(QuickList.merge(pinned,recent,1)))
    }
    @Test fun withNothingPinnedItIsTheNewestList() {
        val recent=(40L downTo 1).map { row(it) }
        assertEquals(ids(recent.take(12)),ids(QuickList.merge(emptyList(),recent,12)))
        assertEquals(ids(recent),ids(QuickList.merge(emptyList(),recent,40)))
        assertEquals(emptyList<Long>(),ids(QuickList.merge(emptyList(),emptyList(),12)))
    }
    @Test fun onlySixPinnedLeadAndNoneComesTwice() {
        val pinned=(1L..8).map { row(it,true) }
        val recent=listOf(row(30),row(8,true),row(29),row(7,true),row(28))
        val merged=QuickList.merge(pinned,recent,12)
        // The first six lead; the other pinned ones are under the Pinned chip, not among the newest.
        assertEquals(listOf(1L,2,3,4,5,6,30,29,28),ids(merged))
        assertEquals(ids(merged).distinct(),ids(merged))
        assertEquals(6,QuickList.PINNED)
    }
    @Test fun manyPinnedAtTheTopStillLeaveRoomForTheNewest() {
        // 40 pinned entries above 12 that are not: the newest are read past every pinned one.
        val history=(52L downTo 1).map { row(it,it>12) }
        for((cap,unpinned) in listOf(12 to 6,40 to 12)) {
            val merged=QuickList.merge(history.filter { it.pinned },history.take(QuickList.rows(cap,40)),cap)
            assertEquals((52L downTo 47).toList()+(12L downTo 13-unpinned).toList(),ids(merged))
        }
        for(pinned in listOf(0,6,12,40)) {
            val rows=(100L downTo 1).map { row(it,it>100-pinned) }
            val merged=QuickList.merge(rows.filter { it.pinned },rows.take(QuickList.rows(12,pinned)),12)
            assertEquals("$pinned pinned",12,merged.size)
            assertEquals(ids(merged).distinct(),ids(merged))
        }
        // Never more than one page of the recorder's.
        assertEquals(200,QuickList.rows(40,500));assertEquals(12,QuickList.rows(12,0))
    }
    @Test fun thePlainListSplitsIntoShortcutsAndTheNewestOnce() {
        // Six pins and a new address: the address is the first recent text, and no pin is among the recent ones.
        val pinned=(1L..8).map { row(it,true) }
        val recent=listOf(row(30),row(8,true),row(29),row(2,true),row(28))
        val (top,rest)=QuickList.split(QuickList.merge(pinned,recent,12),plain=true)
        assertEquals(listOf(1L,2,3,4,5,6),ids(top))
        assertEquals(listOf(30L,29,28),ids(rest))
        // The two parts are the one result, in its order: nothing dropped, nothing twice.
        assertEquals(ids(QuickList.merge(pinned,recent,12)),ids(top+rest))
    }
    @Test fun noPinsMeansNoShortcutsAndOnlyPinsMeansNoRecentPart() {
        val recent=(5L downTo 1).map { row(it) }
        assertEquals(emptyList<Long>() to ids(recent),QuickList.split(QuickList.merge(emptyList(),recent,12),true).let { ids(it.first) to ids(it.second) })
        val pinned=listOf(row(9,true),row(4,true))
        val (top,rest)=QuickList.split(QuickList.merge(pinned,pinned,12),true)
        assertEquals(listOf(9L,4),ids(top));assertTrue(rest.isEmpty())
        assertEquals(emptyList<DaemonClient.Row>() to emptyList<DaemonClient.Row>(),QuickList.split(emptyList(),true))
    }
    @Test fun aSearchPinnedOrAFolderStaysOneList() {
        // A search can find a pinned entry first and the Pinned chip lists only pinned ones: neither turns into shortcuts.
        val found=listOf(row(7,true),row(6),row(3,true))
        assertEquals(emptyList<DaemonClient.Row>() to found,QuickList.split(found,plain=false))
        val pinnedOnly=(1L..30).map { row(it,true) }
        assertEquals(emptyList<DaemonClient.Row>() to pinnedOnly,QuickList.split(pinnedOnly,plain=false))
    }
    @Test fun theShortcutsComeFromEachResultAlone() {
        // Both windows drop a read that is no longer current before it is split, and split only the result of the view it was
        // read for: a search result that starts with a pin never becomes shortcuts, and nothing is kept from the result before.
        val searched=listOf(row(5,true),row(4))
        assertTrue(QuickList.split(searched,plain=false).first.isEmpty())
        // The next plain result without the pin that was unpinned meanwhile shows only the pins that are still there.
        val before=QuickList.split(QuickList.merge(listOf(row(5,true),row(2,true)),listOf(row(9)),12),true).first
        val after=QuickList.split(QuickList.merge(listOf(row(2,true)),listOf(row(9),row(5)),12),true)
        assertEquals(listOf(5L,2),ids(before));assertEquals(listOf(2L),ids(after.first));assertEquals(listOf(9L,5),ids(after.second))
    }
    @Test fun aShortcutSaysItsTitleOrFirstLineAndNeverHiddenText() {
        val hidden="Sensitive text hidden"
        val list=DaemonClient.Row(1,1,"Milk 2 l\nEggs (12)\nSourdough loaf",pinned=true,title="Weekend shopping")
        assertEquals("Weekend shopping",QuickList.label(list,hidden))
        assertEquals("Weekend shopping",QuickList.label(list.copy(title="Weekend\nshopping "),hidden))
        assertEquals("Milk 2 l",QuickList.label(list.copy(title=null),hidden))
        assertEquals("Eggs (12)",QuickList.label(list.copy(title=" ",preview="\n   \n  Eggs (12)  \nMilk"),hidden))
        // Hidden sensitive text has no preview: the label is the hidden line, as its row says.
        assertEquals(hidden,QuickList.label(DaemonClient.Row(2,2,"",sensitive=true,pinned=true),hidden))
        // Shown sensitive text (Hide off) says its first line, as its row does.
        assertEquals("Synthetic private",QuickList.label(DaemonClient.Row(3,3,"Synthetic private\nmore",sensitive=true,pinned=true),hidden))
    }
    @Test fun theHintSaysAPickPastesOnlyWhenItWill() {
        assertEquals(R.string.quick_hint,QuickList.hint(true,false,false))
        assertEquals(R.string.quick_hint_paste,QuickList.hint(true,false,true))
        assertEquals(R.string.quick_hint_images_paste,QuickList.hint(true,true,true))
        assertEquals(R.string.quick_only_images,QuickList.hint(false,true,false))
        assertEquals(R.string.quick_only_images_paste,QuickList.hint(false,true,true))
    }
}
