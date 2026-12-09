package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EvidenceScopeDeviceTest {
    @Test fun neverFallsBackToAnotherProjectsIndexAndDoesNotCallModel() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val freshScope = ProDocuments(context, UUID.randomUUID().toString())
        var calledModel = false
        val result = runCatching {
            freshScope.answerFromEvidence("Jaki jest termin płatności?") { _, _ ->
                calledModel = true
                error("Nie wolno użyć modelu bez źródeł.")
            }
        }
        assertFalse(calledModel)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Wybierz folder tego projektu"))
    }
}
