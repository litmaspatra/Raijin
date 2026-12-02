package io.raijin.brain

import io.raijin.contract.ActionResult
import io.raijin.contract.ActionTarget
import io.raijin.contract.ActionType
import io.raijin.contract.ActuatorPort
import io.raijin.contract.CapabilitySnapshot
import io.raijin.contract.DispatchResult
import io.raijin.contract.EntityCandidate
import io.raijin.contract.InputKind
import io.raijin.contract.IslandVisualState
import io.raijin.contract.RaijinMemoryPort
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BugFixesAndObsidianSkillTest {

    private class MultiContactMemory : RaijinMemoryPort {
        override suspend fun search(query: io.raijin.contract.MemoryQuery): List<io.raijin.contract.MemoryHit> = emptyList()
        override suspend fun remember(write: io.raijin.contract.MemoryWrite): String = "stub-id"
        override suspend fun forget(memoryId: String): Boolean = true
        override suspend fun resolveEntity(query: String, limit: Int): List<EntityCandidate> {
            if (query.equals("Rahul", ignoreCase = true)) {
                return listOf(
                    EntityCandidate("contact:+919876500001", "Rahul Sharma", 0.9f),
                    EntityCandidate("contact:+919876500002", "Rahul Verma", 0.9f),
                )
            }
            return emptyList()
        }
        override suspend fun resolveEntityAlternatives(queries: List<String>, limit: Int): List<EntityCandidate> =
            queries.firstNotNullOfOrNull { resolveEntity(it, limit).takeIf { l -> l.isNotEmpty() } }.orEmpty()
        override suspend fun learnEntityAlias(spoken: String, entityId: String, canonicalName: String) {}
        override suspend fun recordContactCorrection(spokenAlias: String, rejectedEntityRef: String) {}
        override suspend fun learnAppAlias(spoken: String, intendedApp: String) {}
    }

    private class RecordingActuator : ActuatorPort {
        val actions = mutableListOf<DispatchResult>()
        override suspend fun execute(action: DispatchResult): ActionResult {
            actions += action
            return ActionResult.EXECUTED()
        }
    }

    @Test
    fun contactDisambiguationResolvesOrdinalAndPreservesPendingState() = runTest {
        val actuator = RecordingActuator()
        val brain = RaijinBrain(MultiContactMemory(), actuator, callCountdownMillis = 10L)
        brain.submitCapabilitySnapshot(CapabilitySnapshot(contactsAvailable = true, phoneCallAvailable = true))

        brain.processUtterance("call Rahul", "t-call-1")
        val ask = brain.islandState.value as IslandVisualState.NeedsInput
        assertEquals(InputKind.CLARIFICATION, ask.kind)

        // Reply with "second" via processUtterance (same path as normal voice tap)
        brain.processUtterance("second", "t-call-2")
        assertEquals(1, actuator.actions.size)
        val picked = actuator.actions.single().targets.single() as ActionTarget.Contact
        assertEquals("Rahul Verma", picked.displayName)
    }

    @Test
    fun randomFileAndPoliteLocalCommandsStayLocal() = runTest {
        val actuator = RecordingActuator()
        val brain = RaijinBrain(MultiContactMemory(), actuator)

        val rand = brain.processUtterance("pick a random photo from storage", "t-rand")
        assertEquals(ActionType.FIND_FILE, rand.actionType)
        assertEquals("random:photo", (rand.targets.single() as ActionTarget.File).displayName)

        val polite = brain.processUtterance("hey raijin please open whatsapp", "t-polite")
        assertEquals(ActionType.OPEN_APP, polite.actionType)

        val time = brain.processUtterance("what is the time", "t-time")
        assertEquals(ActionType.CHAT_REPLY, time.actionType)
    }

    @Test
    fun countAloudParserHandlesEnglishAndHinglish() {
        val c1 = CountAloudParser.parse("count to ten")
        assertNotNull(c1)
        assertEquals(1, c1.start)
        assertEquals(10, c1.end)

        val c2 = CountAloudParser.parse("count to 100")
        assertNotNull(c2)
        assertEquals(100, c2.end)

        val c3 = CountAloudParser.parse("count down from 5")
        assertNotNull(c3)
        assertEquals(5, c3.start)
        assertEquals(0, c3.end)

        val c4 = CountAloudParser.parse("10 tak gino")
        assertNotNull(c4)
        assertEquals(10, c4.end)
    }

    @Test
    fun obsidianOfflineSkillSplitsIdeasPreservesUncertaintyAndAddsWikilinks() {
        val snapshot = NoteProposalPlanner.VaultSnapshot(
            folders = listOf("Projects", "Daily"),
            notes = mapOf(
                "Raijin Architecture" to "Projects/Raijin Architecture.md",
                "Solar Roof" to "Projects/Solar Roof.md",
            ),
            dailyNoteFilenames = true,
            wikilinksUsed = true,
        )
        val drafts = ObsidianOfflineSkill.draftOffline(
            "Maybe we should simplify Raijin Architecture next week; also check Solar Roof quote tomorrow",
            snapshot,
            today = LocalDate.of(2026, 12, 2),
        )
        assertEquals(2, drafts.size)
        assertTrue(drafts[0].body.contains("[!question]"))
        assertTrue(drafts[0].body.contains("[[Raijin Architecture]]"))
        assertTrue(drafts[1].body.contains("[[Solar Roof]]"))
    }
}
