package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ChatSkillSelectionTest {
    @Test fun oldCmrChoiceDoesNotInjectInstructionsIntoOrdinaryChat() {
        val restored = restoreChatSkillSelection(availableChatSkills(emptyList()), "cmr", setOf("cmr", "korekta"))
        assertNull(restored.active)
        assertEquals(setOf("korekta"), restored.favorites)
        assertTrue(presets.none { it.name == "cmr" })
    }

    @Test fun retiredIdDoesNotComeBackFromALocalBackupOrImport() {
        val local = LocalSkill("cmr", "Old prompt")
        assertFalse(canImportChatSkill(local.name))
        assertTrue(availableChatSkills(listOf(local)).none { it.name == "cmr" })
        assertNull(restoreChatSkillSelection(listOf(local), local.name, setOf(local.name)).active)
    }

    @Test fun keepsOtherBuiltInAndUserImportedSkills() {
        val imported = LocalSkill("moj-skill", "Własna instrukcja")
        val available = availableChatSkills(listOf(imported))
        assertTrue(canImportChatSkill(imported.name))
        assertFalse(canImportChatSkill("korekta"))
        assertTrue(imported in available)
        val restored = restoreChatSkillSelection(available, imported.name, setOf(imported.name, "korekta", "cmr"))
        assertEquals(imported.name, restored.active)
        assertEquals(setOf(imported.name, "korekta"), restored.favorites)
    }
}
