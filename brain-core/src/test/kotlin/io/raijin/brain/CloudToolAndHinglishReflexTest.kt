package io.raijin.brain

import io.raijin.contract.ActionArgs
import io.raijin.contract.ActionResult
import io.raijin.contract.ActionType
import io.raijin.contract.ActuatorPort
import io.raijin.contract.CloudReasoningPort
import io.raijin.contract.DispatchResult
import io.raijin.contract.EntityCandidate
import io.raijin.contract.MessageChannel
import io.raijin.contract.RaijinMemoryPort
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudToolAndHinglishReflexTest {

    private class StubMemory(
        private val map: Map<String, List<EntityCandidate>> = emptyMap(),
    ) : RaijinMemoryPort {
        override suspend fun search(query: io.raijin.contract.MemoryQuery): List<io.raijin.contract.MemoryHit> = emptyList()
        override suspend fun remember(write: io.raijin.contract.MemoryWrite): String = "stub-id"
        override suspend fun forget(memoryId: String): Boolean = true
        override suspend fun resolveEntity(query: String, limit: Int): List<EntityCandidate> =
            map.entries.firstOrNull { it.key.equals(query, ignoreCase = true) }?.value.orEmpty()
        override suspend fun resolveEntityAlternatives(queries: List<String>, limit: Int): List<EntityCandidate> =
            queries.firstNotNullOfOrNull { q -> resolveEntity(q, limit).takeIf { it.isNotEmpty() } }.orEmpty()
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
    fun cloudToolRouterExtractsActionDirective() {
        assertEquals("call Maa on speaker", CloudToolRouter.extractCommand("ACTION: call Maa on speaker"))
        assertNull(CloudToolRouter.extractCommand("Here is the weather for Jaipur."))
    }

    @Test
    fun whatsappAndHinglishReflexesParseCorrectly() = runTest {
        val mem = StubMemory(
            mapOf(
                "Rahul" to listOf(EntityCandidate("contact:+919876543210", "Rahul", 0.99f)),
                "Maa" to listOf(EntityCandidate("contact:+919876543211", "Maa", 0.99f)),
            ),
        )
        val actuator = RecordingActuator()
        val brain = RaijinBrain(mem, actuator, callCountdownMillis = 10L)

        val wa = brain.processUtterance("whatsapp Rahul: I reached home", "t-wa")
        assertEquals(ActionType.SEND_MESSAGE, wa.actionType)
        assertEquals(MessageChannel.WHATSAPP, (wa.args as ActionArgs.Message).channel)

        val voiceMsg = brain.processUtterance("whatsapp Rahul saying on my way", "t-wa2")
        assertEquals(ActionType.SEND_MESSAGE, voiceMsg.actionType)
        assertEquals("on my way", (voiceMsg.args as ActionArgs.Message).text)

        val hiCall = brain.processUtterance("Maa ko speaker par call karo", "t-call")
        assertEquals(ActionType.CALL_CONTACT, hiCall.actionType)
        assertEquals(true, (hiCall.args as ActionArgs.Call).speaker)

        val findFile = brain.processUtterance("find file resume", "t-file")
        assertEquals(ActionType.FIND_FILE, findFile.actionType)
    }

    @Test
    fun cloudToolEscalationRoutesIntoTypedAction() = runTest {
        val actuator = RecordingActuator()
        val fakeCloud = object : CloudReasoningPort {
            override val isConfigured: Boolean = true
            override suspend fun complete(prompt: String, systemPrompt: String?, temperature: Float): String =
                "ACTION: open Spotify"
        }
        val brain = RaijinBrain(StubMemory(), actuator, cloudReasoning = fakeCloud)

        val res = brain.processUtterance("could you please fire up my music streaming app spotify", "t-cloud-tool")
        assertEquals(ActionType.OPEN_APP, res.actionType)
        assertEquals(1, actuator.actions.size)
    }
}
