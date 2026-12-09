package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class NavigationCatalogTest {
    @Test fun factoryIsDiscoverableWithoutReadyModelOrTechnicalExpanded() {
        val entry = NavigationCatalog.visible(null, "", false).single { it.route == "factory" }
        assertEquals(ToolSection.WORKBENCHES, entry.section)
        assertEquals(ToolAccess.IDLE, entry.access)
        for (name in listOf("/fabryka", "studio artefaktów"))
            assertTrue(name, NavigationCatalog.find(ToolSection.WORKBENCHES, name).any { it.route == entry.route })
    }

    @Test fun workbenchesAreVisibleBeforeExpandingTechnicalCommands() {
        val default = NavigationCatalog.visible(null,"",false)
        assertTrue(default.none { it.section == ToolSection.UTILITIES })
        assertTrue(default.map { it.route }.containsAll(listOf("mission-center","data-workbench","requirements-workbench","workflow")))
        assertEquals(ToolAccess.IDLE,default.first { it.route=="data-workbench" }.access)
        assertEquals(ToolAccess.IDLE,default.first { it.route=="requirements-workbench" }.access)
        assertEquals(GeneralTools.catalog.size,NavigationCatalog.visible(null,"",true).count { it.section == ToolSection.UTILITIES })
    }

    @Test fun hiddenCommandsAreFoundByShortcutSubstringAndOneTypo() {
        for (query in listOf("/kalkulator","kalkul","kalkualtor","kalkulatr","kalkulattor","kalkulatpr")) {
            assertTrue(query,NavigationCatalog.visible(null,query,false).any { it.route=="utility:kalkulator" })
        }
        assertTrue(NavigationCatalog.visible(ToolSection.UTILITIES,"",false).any { it.route=="utility:kalkulator" })
        assertTrue(NavigationCatalog.visible(null,"/kontrola-wymagan",false).any { it.route=="requirements-workbench" })
    }

    @Test fun pdfCreationIsDistinctFromSavingExistingAnswer() {
        val create = NavigationCatalog.find(ToolSection.DOCS, "/pdf").first { it.route == "pdf-create" }
        val save = NavigationCatalog.tools.first { it.route == "export-reply" }
        assertEquals(ToolAccess.MODEL, create.access)
        assertEquals(ToolAccess.REPLY, save.access)
    }

    @Test fun allToolsHaveUniqueRoutesAndCategory() {
        val entries=NavigationCatalog.find(null,"")
        assertEquals(entries.size,entries.map { it.route }.toSet().size)
        assertEquals(ToolSection.entries.toSet(),entries.map { it.section }.toSet())
        assertEquals(GeneralTools.catalog.map { "utility:"+it.id }.toSet(),
            NavigationCatalog.find(ToolSection.UTILITIES,"").map { it.route }.toSet())
    }

    @Test fun aliasProviderSlashAndPolishAccentAreSearchable() {
        assertTrue(NavigationCatalog.find(null,"taVily").any { it.route=="web-search" })
        assertTrue(NavigationCatalog.find(null,"/web").any { it.route=="web-search" })
        assertTrue(NavigationCatalog.find(ToolSection.MEDIA,"glos").any { it.route=="dev.aurora.local.VOICE" })
        assertTrue(NavigationCatalog.find(ToolSection.DOCS,"pytania do dokumentow").any { it.route=="evidence" })
    }

    @Test fun importantExistingWorkflowsRemainReachable() {
        val routes=NavigationCatalog.tools.map { it.route }.toSet()
        assertTrue(routes.containsAll(listOf("dev.aurora.local.SCAN","evidence","forms","web-search","web-reader","web-feed",
            "image-generate","image-edit","image-lab","image-analysis","artifact-create","export-reply","workflow","journal")))
    }

    @Test fun noCrossSectionResultsOrMadeUpEmptySearchResults() {
        assertTrue(NavigationCatalog.find(ToolSection.WEB,"skaner").isEmpty())
        assertTrue(NavigationCatalog.find(null,"fraza ktora nie istnieje w narzedziach xzz").isEmpty())
        assertTrue(NavigationCatalog.find(null,"").size >= 45)
    }

    @Test fun toolCapabilitiesAreNotFlattenedIntoOnePermission() {
        assertEquals(ToolAccess.MODEL,NavigationCatalog.tools.first { it.route=="image-analysis" }.access)
        assertEquals(ToolAccess.REPLY,NavigationCatalog.tools.first { it.route=="export-reply" }.access)
        assertEquals(ToolAccess.ALWAYS,NavigationCatalog.tools.first { it.route=="dev.aurora.local.REMINDERS" }.access)
    }
}
