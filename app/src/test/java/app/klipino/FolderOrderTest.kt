package app.klipino

import app.klipino.ui.FolderOrder
import org.junit.Assert.*
import org.junit.Test

class FolderOrderTest {
    private val listed=listOf("Home","Sample folder","Work")

    @Test fun withNothingSavedTheOrderOfTheAppStays() {
        assertEquals(listed,FolderOrder.arrange(emptyList(),listed))
        assertEquals(emptyList<String>(),FolderOrder.arrange(emptyList(),emptyList()))
    }
    @Test fun savedFoldersComeFirstInTheSavedOrder() {
        assertEquals(listOf("Work","Home","Sample folder"),FolderOrder.arrange(listOf("Work","Home","Sample folder"),listed))
    }
    @Test fun foldersThatAreNotSavedFollowInTheOrderOfTheApp() {
        assertEquals(listOf("Work","Home","Sample folder"),FolderOrder.arrange(listOf("Work"),listed))
        assertEquals(listOf("Sample folder","Archive","Home","Work"),FolderOrder.arrange(listOf("Sample folder"),listOf("Archive","Home","Sample folder","Work")))
    }
    @Test fun savedNamesThatNoLongerExistDropOut() {
        assertEquals(listOf("Work","Home"),FolderOrder.arrange(listOf("Gone","Work","Old","Home"),listOf("Home","Work")))
        assertEquals(emptyList<String>(),FolderOrder.arrange(listOf("Gone"),emptyList()))
    }
    @Test fun aNameIsListedOnceAndMatchedWithoutRegardToCapitals() {
        assertEquals(listOf("Work","Home"),FolderOrder.arrange(listOf("Work","Work"),listOf("Home","Work","Work")))
        // The list of folders does not tell capitals apart: a saved "Work" is the folder now listed as "work", in the name it has now.
        assertEquals(listOf("work","Home"),FolderOrder.arrange(listOf("Work"),listOf("Home","work")))
    }
    @Test fun aFolderMovesToItsNewPlaceAndTheOthersKeepTheirOrder() {
        assertEquals(listOf("Sample folder","Home","Work"),FolderOrder.moved(listed,"Home",1))
        assertEquals(listOf("Sample folder","Work","Home"),FolderOrder.moved(listed,"Home",2))
        assertEquals(listOf("Work","Home","Sample folder"),FolderOrder.moved(listed,"Work",0))
        assertEquals(listed,FolderOrder.moved(listed,"Sample folder",1))
    }
    @Test fun aPlaceOutsideTheListIsTheNearestEnd() {
        assertEquals(listOf("Sample folder","Work","Home"),FolderOrder.moved(listed,"Home",9))
        assertEquals(listOf("Work","Home","Sample folder"),FolderOrder.moved(listed,"Work",-3))
    }
    @Test fun movingAnUnknownFolderChangesNothing() {
        assertEquals(listed,FolderOrder.moved(listed,"Gone",0))
        assertEquals(emptyList<String>(),FolderOrder.moved(emptyList(),"Gone",0))
    }
    @Test fun aMovedOrderIsKeptWhenFoldersComeAndGo() {
        val saved=FolderOrder.moved(listed,"Work",0)
        // "Sample folder" was emptied and "Archive" is new: the saved places hold, the new one follows.
        assertEquals(listOf("Work","Home","Archive"),FolderOrder.arrange(saved,listOf("Archive","Home","Work")))
    }
    @Test fun theSettingsFilesKeepAFolderByADigestThatDoesNotShowItsName() {
        val key=ByteArray(32) { it.toByte() };val other=ByteArray(32) { (it+1).toByte() }
        val digest=FolderOrder.digest(key,"Sample folder")
        assertTrue(digest.matches(Regex("[0-9a-f]{32}")))
        assertFalse(digest.contains("sample",ignoreCase=true))
        // The same name and key always give the same digest, so a folder is found again; another name or another phone's key does not.
        assertEquals(digest,FolderOrder.digest(key,"Sample folder"))
        assertNotEquals(digest,FolderOrder.digest(key,"Other folder"))
        assertNotEquals(digest,FolderOrder.digest(other,"Sample folder"))
    }
    @Test fun namesTheListTakesForOneFolderHaveOneDigestAndOneColour() {
        val key=ByteArray(32) { it.toByte() }
        // The list of folders compares names without regard to capitals, one character at a time; digests and colour keys fold the same way.
        listOf(listOf("Sample folder","Sample Folder","SAMPLE FOLDER"),listOf("İş","iş","İŞ"),listOf("ΟΔΟΣ","οδος","οδοσ")).forEach { names ->
            assertTrue(names.all { String.CASE_INSENSITIVE_ORDER.compare(it,names[0])==0 })
            assertEquals(names.take(1),FolderOrder.arrange(names.drop(1),names.take(1)))
            assertEquals(1,names.map { FolderOrder.digest(key,it) }.distinct().size)
            assertEquals(1,names.map { app.klipino.core.ChipColorSet.folderKey(it) }.distinct().size)
        }
        assertNotEquals(FolderOrder.digest(key,"İş"),FolderOrder.digest(key,"Is"))
    }
}
