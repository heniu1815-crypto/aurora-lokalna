package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class LocalSkillsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun skill(name: String = "test-skill", extra: String = "") = """
        ---
        name: $name
        description: Prostą instrukcję testową.
        ${extra}
        ---
        Zrób podsumowanie.
    """.trimIndent().toByteArray()

    @Test fun importsAndReadsUtf8() {
        val store = LocalSkillStore(folder.newFolder())
        assertEquals("test-skill", store.add(skill()))
        assertEquals(listOf(LocalSkill("test-skill", "Zrób podsumowanie.")), store.list())
    }

    @Test fun rejectsUnsafeNameToolHeaderAndOversize() {
        assertTrue(runCatching { parseLocalSkill(skill("../../evil")) }.isFailure)
        assertTrue(runCatching { parseLocalSkill(skill(extra = "allowed-tools: bash")) }.isFailure)
        assertTrue(runCatching { parseLocalSkill(ByteArray(MAX_SKILL_BYTES + 1)) }.isFailure)
    }

    @Test fun duplicateDoesNotOverwrite() {
        val store = LocalSkillStore(folder.newFolder())
        store.add(skill())
        assertTrue(runCatching { store.add(skill()) }.isFailure)
        assertEquals(1, store.list().size)
    }
}
