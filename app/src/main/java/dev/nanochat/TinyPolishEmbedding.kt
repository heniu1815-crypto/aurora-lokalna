package dev.nanochat

import android.content.Context
import java.io.DataInputStream
import java.io.InputStream
import java.text.Normalizer
import java.util.Locale
import kotlin.math.sqrt

/**
 * A local Polish embedding based on learned fastText CC+Wikipedia word vectors.
 * Mean pooling gives a useful rough semantic match; this is not a transformer and
 * cannot reliably infer word order, negation, or terms missing from its vocabulary.
 */
internal object TinyPolishEmbedding {
    const val modelId = "fasttext-pl-30k-80d-i8-v1"
    private const val asset = "embedding/polish-fasttext80.i8"

    @Volatile
    private var cached: PolishVectorTable? = null

    private fun load(context: Context): PolishVectorTable? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: runCatching {
                context.assets.open(asset).use(PolishVectorTable::read)
            }.getOrNull()?.also { cached = it }
        }
    }

    /** Access from a background worker; the first call loads the table from APK assets. */
    fun isReady(context: Context): Boolean = load(context) != null
    fun vector(context: Context, text: String): FloatArray? = load(context)?.vector(text)
}

internal class PolishVectorTable private constructor(
    private val dimensions: Int,
    private val words: Map<String, Int>,
    private val aliases: Map<String, Int>,
    private val vectors: ByteArray,
    private val invNorms: FloatArray
) {
    fun vector(text: String): FloatArray? {
        val normalized = Normalizer.normalize(text.take(4200), Normalizer.Form.NFC)
            .lowercase(polish)
        val output = FloatArray(dimensions)
        val used = HashSet<Int>()
        for (match in token.findAll(normalized)) {
            val word = match.value
            if (word in stop || stripPolish(word) in bareStop) continue
            val row = words[word] ?: aliases[word] ?: continue
            if (!used.add(row)) continue
            val offset = row * dimensions
            val weight = invNorms[row]
            for (i in output.indices) output[i] += vectors[offset + i].toInt() * weight
            if (used.size >= 96) break
        }
        if (used.isEmpty()) return null
        val norm = sqrt(output.sumOf { (it * it).toDouble() })
        if (norm < 1e-8) return null
        for (i in output.indices) output[i] = (output[i] / norm).toFloat()
        return output
    }

    companion object {
        private val polish = Locale.forLanguageTag("pl")
        private val token = Regex("(?<![\\p{L}])[\\p{L}]{2,30}(?![\\p{L}])")
        private const val pl = "ąćęłńóśźż"
        private const val ascii = "acelnoszz"
        private val stop = ("""
            aby ach acz albo ale ano ani aż bez bo bowiem by bym byś być był była byli było były
            będą będzie będę ci ciebie cie cię co coś cokolwiek czy czyli czego czemu czym dla do
            dlaczego dodaj gdzie gdy gdyby go ich ile im iż ja jak jaka jaki jakie kiedy
            kogo komu ktoś kim która które którego której który której którym którzy lub ma mam
            mamy masz me mnie mi mimo moich moja moje mój mu my na nad nam nas was nasza nasz
            nasze nie nich nim nikt niż no obok od oraz one oni ona ono on po pod pomiędzy ponad
            przez przy przypomnij sam sama samo się sie jestem jest jesteś są skoro swoją swe swój swojego ta tak tam
            te tego tej ten teraz to tobą tobie tu tutaj twój twoje ty tych tylko tym vi wg wiem
            właśnie wiem wiesz nazywa mogę można moglbym moze może pojde pójdę pamietasz pamiętasz daj proszę mozna potrzebuje potrzebuję iść więc wszak wśród wszędzie żeby że za ze zatem zapisałem zapisałam zapisz
        """).trimIndent().trim().split(Regex("\\s+")).toHashSet()
        private val bareStop = stop.mapTo(HashSet(), ::stripPolish)
        private fun stripPolish(word: String): String = buildString(word.length) {
            for (char in word) {
                val idx = pl.indexOf(char)
                append(if (idx < 0) char else ascii[idx])
            }
        }

        fun read(input: InputStream): PolishVectorTable {
            val source = DataInputStream(input.buffered())
            require(source.readInt() == 0x504C5631) { "Nieprawidłowy nagłówek polskiego modelu." }
            val dims = source.readInt()
            val terms = source.readInt()
            require(dims in 32..128 && terms in 500..40_000) { "Nieprawidłowe rozmiary modelu." }
            val table = ByteArray(terms * dims)
            val scales = FloatArray(terms)
            val dictionary = HashMap<String, Int>((terms * 4) / 3 + 1)
            val folded = HashMap<String, Int>()
            repeat(terms) { row ->
                val keyLen = source.readUnsignedByte()
                require(keyLen in 2..60)
                val bytes = ByteArray(keyLen)
                source.readFully(bytes)
                val word = bytes.toString(Charsets.UTF_8)
                require(dictionary.put(word, row) == null)
                val key = stripPolish(word)
                if (key != word) {
                    // Do not guess if two diacritized words fold into the same ASCII token.
                    if (folded.containsKey(key)) folded[key] = -1 else folded[key] = row
                }
                val start = row * dims
                source.readFully(table, start, dims)
                var norm2 = 0
                for (i in start until start + dims) {
                    val value = table[i].toInt()
                    norm2 += value * value
                }
                scales[row] = if (norm2 == 0) 0f else 1f / sqrt(norm2.toFloat())
            }
            require(source.read() < 0) { "Nieprawidłowy rozmiar danych modelu." }
            return PolishVectorTable(dims, dictionary, folded.filterValues { it >= 0 }, table, scales)
        }
    }
}
