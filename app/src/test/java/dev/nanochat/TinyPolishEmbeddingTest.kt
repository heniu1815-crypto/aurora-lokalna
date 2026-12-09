package dev.nanochat

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class TinyPolishEmbeddingTest {
    private val table by lazy {
        val path = "app/src/main/assets/embedding/polish-fasttext80.i8"
        val file = sequenceOf(File(path), File("../$path")).first { it.isFile }
        file.inputStream().use(PolishVectorTable::read)
    }

    private fun cosine(left: String, right: String): Double {
        val a = requireNotNull(table.vector(left))
        val b = requireNotNull(table.vector(right))
        return a.indices.sumOf { (a[it] * b[it]).toDouble() }
    }

    @Test fun normalizedDeterministicPolishVectors() {
        val a = requireNotNull(table.vector("ŻÓŁTA PIŁKA I ŚWIEŻE JABŁKO"))
        val b = requireNotNull(table.vector("żółta piłka i świeże jabłko"))
        assertEquals(80, a.size)
        assertArrayEquals(a, b, 0f)
        assertEquals(1.0, a.sumOf { (it * it).toDouble() }, 1e-5)
    }

    @Test fun learnedSynonymsBeatUnrelatedWords() {
        assertTrue(cosine("dentysta", "stomatolog") > .75)
        assertTrue(cosine("dentysta", "stomatolog") - cosine("dentysta", "zasilacz") > .6)
        assertTrue(cosine("auto", "samochód") - cosine("auto", "pies") > .35)
    }

    @Test fun rephrasedQueriesRankRelatedRecordsFirst() {
        val record = "Robię przegląd samochodu w piątek."
        val query = "Kiedy będzie serwis auta?"
        assertTrue(cosine(query, record) > .45)
        assertTrue(cosine(query, record) - cosine(query, "Zgubiłem ładowarkę w hotelu.") > .10)
        val healthQuery = "Kiedy mam iść do dentysty?"
        assertTrue(cosine(healthQuery, "Moja najbliższa wizyta u stomatologa jest we wtorek.") > .47)
        assertTrue(cosine(healthQuery, "Wolę obejrzeć serial wieczorem.") < .30)
    }

    @Test fun abstainsWithoutKnownMeaningfulWords() {
        assertNull(table.vector(""))
        assertNull(table.vector("Gdzie jest to i czy..."))
        assertNull(table.vector("Qzxqvxxqzxqvxxqzxqvxxqzxqvxxqzxqvxxqzxqvxx42"))
    }

    @Test fun rejectsCorruptAsset() {
        assertTrue(runCatching {
            PolishVectorTable.read(ByteArrayInputStream(ByteArray(16)))
        }.isFailure)
    }
}
