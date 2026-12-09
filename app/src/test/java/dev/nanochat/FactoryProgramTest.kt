package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class FactoryProgramTest {
    private val offers get() = checkNotNull(FactoryRequests.readyRecipe("porównywarka ofert"))
    private val sample = "Oferta;Sklep;Cena;Dostawa\nA;X;100;20\nA;X;40;20\nB;X;50;20\nB;Y;25;12"
    private val simple = """{"title":"Marża","fields":[["Id","text"],["Cena","number"],["Koszt","number"]],"budget":null,"steps":[["subtract","Marża","Cena","Koszt"],["sort","Marża","desc"],["select","Id","Marża"]]}"""

    @Test fun compareOffersCountsShippingOncePerStoreAndPerOffer() {
        val out = FactoryProgram.run(offers, sample)
        assertEquals(listOf("Oferta","Łącznie"), out.header)
        assertEquals(listOf(listOf("B","107"),listOf("A","160")), out.rows)
        assertEquals(listOf(listOf("B","107")), FactoryProgram.run(offers, sample, "107").rows)
        assertTrue(FactoryProgram.run(offers, sample, "106").rows.isEmpty())
        assertFails { FactoryProgram.run(offers, sample.replace("A;X;40;20","A;X;40;21")) }
    }

    @Test fun rejectsMissingNumberUnevenRowConflictingHeadersAndNegativeShipping() {
        assertFails { FactoryProgram.run(offers, sample.replace("100;20", ";20")) }
        assertFails { FactoryProgram.run(offers, sample.replace("100;20", "100;20;EXTRA")) }
        assertFails { FactoryProgram.run(offers, sample.replace("Oferta;Sklep", "Sklep;Sklep")) }
        assertFails { FactoryProgram.run(offers, sample.replace(";25;12", ";25;-1")) }
        assertEquals(3, FactoryProgram.check(offers).passed)
    }

    @Test fun otherToolsAreComposedFromOperatorsAndSupportNewInputs() {
        val plan = FactoryProgram.parse(simple)
        for (i in 1..36) {
            val input = "Koszt;Id;Cena\n0,25;007;2,25\n$i;000;${i + 3}\n0;002;0"
            assertEquals(listOf(listOf("000", "3"), listOf("007", "2"), listOf("002", "0")),
                FactoryProgram.run(plan, input).rows)
        }
        assertEquals(plan, FactoryProgram.parse(plan.encoded))
    }

    @Test fun recipesCannotAccessAnythingOutsideTheClosedSchema() {
        assertFails { FactoryProgram.parse(simple.replace("subtract","exec")) }
        assertFails { FactoryProgram.parse(simple.replace("\"Koszt\"],", "\"../prywatny\"],")) }
        assertFails { FactoryProgram.parse(simple.replace("\"budget\":null", "\"budget\":null,\"web\":true")) }
        assertFails { FactoryProgram.parse(simple.replace("\"asc\"", "\"run\"").replace("\"desc\"", "\"run\"")) }
        assertFails { FactoryProgram.parse(simple.replace("\"Id\",\"Marża\"", "\"Id\",\"Id\"")) }
        assertFails { FactoryProgram.parse(simple.replace("\"subtract\",\"Marża\"", "\"subtract\",\"Koszt\"")) }
        assertFails { FactoryProgram.parse(simple.replace("\"title\":\"Marża\"", "\"title\":\"Marża\",\"title\":\"Inny\"")) }
        assertFails { FactoryProgram.parse("$simple dalszy tekst") }
    }

    @Test fun literalValuesStayDataAndExportUsesDefendedRenderer() {
        val plan = FactoryProgram.parse(simple)
        val out = FactoryProgram.run(plan, "Id;Cena;Koszt\n=<img src=https://invalid.example/x>;10;4")
        assertEquals("=<img src=https://invalid.example/x>", out.rows.single().first())
        assertTrue(OfficeFiles.csv(out.csv(), OfficeTableInput.CSV).contains("'=<img"))
        val html = ArtifactRenderer.renderDocument(out.report("Próba"))
        assertTrue(html.contains("<table>"))
        assertFalse(html.contains("<img src=https:"))
        assertFalse(html.contains("<script"))
    }

    @Test fun optionalAcceptanceChecksExpectedValuesNotOnlyReproducibility() {
        val expected = "Oferta;Łącznie\nB;107,00\nA;160"
        assertEquals(2, FactoryProgram.checkExpected(offers, sample, expected).rows.size)
        assertFails { FactoryProgram.checkExpected(offers, sample, expected.replace("107,00","108")) }
        assertFails { FactoryProgram.checkExpected(offers, sample, expected.replace("Oferta","Koszyk")) }
        assertFails { FactoryProgram.checkExpected(offers, sample, "Oferta;Łącznie\nA;160\nB;107") }
    }

    @Test fun deterministicAndNaturalEntrypointsAreScoped() {
        assertEquals("porownywarka ofert", FactoryRequests.brief("/fabryka porownywarka ofert"))
        assertNotNull(FactoryRequests.readyRecipe("porownywarka ofert"))
        assertNotNull(FactoryRequests.brief("Zrób mi porównywarkę ofert, licz dostawę raz na sklep"))
        assertNotNull(FactoryRequests.suggestedTemplate("Zrób porównywarkę ofert, licz dostawę raz na sklep"))
        assertNull(FactoryRequests.brief("Wyeksportuj tabelę jako PDF"))
        assertNull(FactoryRequests.brief("/fabrykatest"))
    }

    private fun assertFails(action: () -> Any?) {
        assertTrue(runCatching { action() }.isFailure)
    }
}
