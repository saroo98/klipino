package app.klipino

import app.klipino.core.*
import app.klipino.ui.RecorderWords
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** The one table every surface reads the recorder's state from: each state has its own name, and each state that needs the person has a way out. */
class RecorderWordsTest {
    /** The English strings by name, read from the resource files the app is built from. */
    private val strings:Map<String,String> by lazy {
        val pattern=Regex("<string name=\"(\\w+)\"[^>]*>(.*?)</string>",RegexOption.DOT_MATCHES_ALL)
        File("src/main/res/values").listFiles { file -> file.extension=="xml" }!!.flatMap { file ->
            pattern.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2].replace("\\'","'").replace("%1\$s","Shizuku") }
        }.toMap()
    }
    private val names:Map<Int,String> by lazy { R.string::class.java.fields.associate { it.getInt(null) to it.name } }
    private fun text(id:Int):String=strings[names[id] ?: error("No string with id $id")] ?: error("No English text for ${names[id]}")

    @Test fun everyStateHasAShortNameAndOneSentence() {
        Situation.entries.forEach { state ->
            val name=text(RecorderWords.nameId(state));val meaning=text(RecorderWords.meaningId(state))
            assertTrue("$state has no name",name.isNotBlank())
            assertTrue("The name of $state is long: $name",name.length<=32)
            assertFalse("The name of $state is a sentence: $name",name.endsWith("."))
            assertTrue("$state has no sentence",meaning.endsWith("."))
            assertFalse("The sentence of $state shouts: $meaning",meaning.contains("!"))
        }
    }
    @Test fun noTwoStatesShareANameOrASentence() {
        assertEquals(Situation.entries.size,Situation.entries.map { text(RecorderWords.nameId(it)).lowercase() }.toSet().size)
        assertEquals(Situation.entries.size,Situation.entries.map { text(RecorderWords.meaningId(it)).lowercase() }.toSet().size)
    }
    @Test fun everyStateThatNeedsThePersonHasOneWayOut() {
        Situation.entries.forEach { state ->
            val label=RecorderWords.actionId(state.way)?.let(::text)
            if(state.needsPerson)assertTrue("$state needs the person but offers nothing",!label.isNullOrBlank())
            else assertNull("$state needs nothing but offers $label",label)
        }
        assertEquals(setOf(Situation.RECORDING,Situation.CONNECTING),Situation.entries.filterNot { it.needsPerson }.toSet())
        // Every way out has its own label, so one label never does two different things.
        val ways=WayOut.entries.filter { it!=WayOut.NONE }
        assertEquals(ways.size,ways.map { text(RecorderWords.actionId(it)!!) }.toSet().size)
    }
    @Test fun aRevokedPermissionNeverReadsAsStoppedByYou() {
        assertEquals(Situation.ACCESS_NEEDED,situation(RecorderState.PERMISSION,stoppedByUser=true))
        assertEquals(Situation.ACCESS_NEEDED_SUI,situation(RecorderState.PERMISSION,stoppedByUser=true,serviceIsSui=true))
        assertEquals(Situation.ACCESS_OFF,situation(RecorderState.DENIED,stoppedByUser=true))
        assertEquals(Situation.SHELL_NEEDED_SUI,situation(RecorderState.DENIED,stoppedByUser=true,serviceIsSui=true))
    }
    @Test fun forceStopDuringSetupKeepsTheNextServiceStepVisible() {
        fun afterStop(state:RecorderState)=situation(state,stoppedByUser=true,firstSetup=true)
        assertEquals(Situation.SERVICE_MISSING,afterStop(RecorderState.MISSING))
        assertEquals(Situation.SERVICE_STOPPED,afterStop(RecorderState.STOPPED))
        assertEquals(Situation.STOPPED_BY_YOU,afterStop(RecorderState.ATTENTION))
    }
    @Test fun thePersonsOwnStopIsNamedAsTheirs() {
        listOf(RecorderState.STOPPED,RecorderState.MISSING,RecorderState.ATTENTION,RecorderState.CONNECTING,RecorderState.UNSUPPORTED)
            .forEach { assertEquals(Situation.STOPPED_BY_YOU,situation(it,stoppedByUser=true)) }
        assertEquals(Situation.SERVICE_STOPPED,situation(RecorderState.STOPPED))
        assertEquals(Situation.SERVICE_MISSING,situation(RecorderState.MISSING))
    }
    @Test fun workingStatesAndFaultsMapToTheirOwnState() {
        assertEquals(Situation.RECORDING,situation(RecorderState.RECORDING))
        // Listening without a passed test is recording for the person: copies are saved.
        assertEquals(Situation.RECORDING,situation(RecorderState.LISTENING))
        assertEquals(Situation.PAUSED,situation(RecorderState.PAUSED))
        assertEquals(Situation.CONNECTING,situation(RecorderState.CONNECTING))
        assertEquals(Situation.SERVICE_UNSUPPORTED,situation(RecorderState.UNSUPPORTED))
        assertEquals(Situation.SERVICE_OUTDATED,situation(RecorderState.OUTDATED))
        assertEquals(Situation.SERVICE_ROOT,situation(RecorderState.ROOT_MODE))
        assertEquals(Situation.SHELL_NEEDED_SUI,situation(RecorderState.ROOT_MODE,serviceIsSui=true))
        assertEquals(Situation.FAILED,situation(RecorderState.ATTENTION))
        assertEquals(Situation.NOT_STARTED,situation(RecorderState.ATTENTION,waitingForTap=true))
        assertEquals(Situation.WRONG_PROFILE,situation(RecorderState.ATTENTION,issue=IssueKind.MAIN_PROFILE_REQUIRED))
        assertEquals(Situation.ANDROID_UNSUPPORTED,situation(RecorderState.ATTENTION,issue=IssueKind.CLIPBOARD_NOT_SUPPORTED))
        assertEquals(Situation.SERVICE_UNSUPPORTED,situation(RecorderState.ATTENTION,issue=IssueKind.SHELL_MODE_REQUIRED))
        assertEquals(Situation.RECORDER_NOT_STARTED,situation(RecorderState.ATTENTION,issue=IssueKind.HELPER_NOT_STARTED))
        assertEquals(Situation.RECORDER_NOT_STARTED,situation(RecorderState.CONNECTING,issue=IssueKind.HELPER_NOT_STARTED))
    }
    @Test fun onlyRecordingCountsAsWorking() {
        assertEquals(listOf(Situation.RECORDING),Situation.entries.filter { it.working })
        // A fault is never the person's own doing.
        listOf(Situation.PAUSED,Situation.STOPPED_BY_YOU,Situation.NOT_STARTED,Situation.RECORDING,Situation.CONNECTING).forEach { assertFalse(it.fault) }
    }
}
