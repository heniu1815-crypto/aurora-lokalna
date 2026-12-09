package dev.nanochat

import java.io.EOFException
import java.io.InputStream

/** Bounded little-endian inspection; this does not establish that tensors are a supported LLM. */
internal data class GgufHeader(val formatVersion: Int, val tensorCount: Long, val metadataCount: Long) {
    companion object {
        const val HEADER_BYTES = 24
        private const val METADATA_BUDGET = 64L * 1024 * 1024
        private const val MAX_ARRAY = 2_000_000L

        fun readHeader(source: InputStream): GgufHeader {
            val r = Reader(source, HEADER_BYTES.toLong())
            require(r.bytes(4).contentEquals(byteArrayOf(71, 71, 85, 70))) {
                "To nie jest plik GGUF."
            }
            val format = r.number(4)
            require(format == 2L || format == 3L) { "Obsługiwane są pliki GGUF w wersji 2 i 3." }
            val tensors = r.number(8)
            val metadata = r.number(8)
            require(tensors in 1..200_000L && metadata in 1..131_072L) {
                "Nagłówek GGUF zawiera nieprawidłowe rozmiary."
            }
            return GgufHeader(format.toInt(), tensors, metadata)
        }

        fun validateStandalone(source: InputStream): GgufHeader {
            val r = Reader(source, METADATA_BUDGET)
            val header = readHeader(source)
            var architecture: String? = null
            repeat(header.metadataCount.toInt()) {
                val key = r.string(1024)
                val type = r.number(4).toInt()
                when (key) {
                    "split.count", "split.no", "split.tensors.count" ->
                        error("Aurora wymaga jednego pełnego pliku GGUF. Podzielone modele nie są obsługiwane.")
                    "general.type" -> {
                        require(type == 8) { "Nieprawidłowy typ modelu GGUF." }
                        val value = r.string(128)
                        require(value != "adapter" && value != "projector") {
                            "Wybierz cały model tekstowy, nie adapter ani projektor obrazu."
                        }
                    }
                    "general.architecture" -> {
                        require(type == 8) { "Nieprawidłowa architektura w nagłówku GGUF." }
                        architecture = r.string(128)
                    }
                    else -> r.skipValue(type)
                }
            }
            require(!architecture.isNullOrBlank() && architecture !in setOf("clip", "whisper", "t5encoder")) {
                "Wybierz samodzielny model tekstowy GGUF."
            }
            return header
        }

        private class Reader(private val source: InputStream, private var left: Long) {
            private fun charge(n: Long) {
                require(n in 0..left) { "Metadane GGUF są nieprawidłowe lub za duże." }
                left -= n
            }

            fun bytes(n: Int): ByteArray {
                charge(n.toLong())
                val output = ByteArray(n)
                var at = 0
                while (at < n) {
                    val read = source.read(output, at, n - at)
                    if (read <= 0) throw EOFException("Plik GGUF jest niepełny.")
                    at += read
                }
                return output
            }

            fun number(n: Int): Long {
                charge(n.toLong())
                var value = 0L
                repeat(n) { i ->
                    val b = source.read()
                    if (b < 0) throw EOFException("Plik GGUF jest niepełny.")
                    value = value or (b.toLong() shl (8 * i))
                }
                return value
            }

            fun string(max: Int): String {
                val n = number(8)
                require(n in 1..max.toLong()) { "Nieprawidłowy opis w metadanych GGUF." }
                return bytes(n.toInt()).toString(Charsets.UTF_8)
            }

            private fun skip(n: Long) {
                charge(n)
                var remaining = n
                while (remaining > 0) {
                    val got = source.skip(remaining)
                    if (got > 0) remaining -= got
                    else if (source.read() < 0) throw EOFException("Plik GGUF jest niepełny.")
                    else remaining--
                }
            }

            private fun fixedWidth(type: Int): Long? = when (type) {
                0, 1, 7 -> 1
                2, 3 -> 2
                4, 5, 6 -> 4
                10, 11, 12 -> 8
                8, 9 -> null
                else -> error("Nieznany typ danych w metadanych GGUF.")
            }

            fun skipValue(type: Int) {
                fixedWidth(type)?.let { skip(it); return }
                when (type) {
                    8 -> skip(number(8))
                    9 -> {
                        val element = number(4).toInt()
                        val count = number(8)
                        require(count in 0..MAX_ARRAY) { "Tablica metadanych GGUF jest za duża." }
                        fixedWidth(element)?.let { skip(it * count); return }
                        require(element == 8) { "Nieobsługiwany format metadanych GGUF." }
                        repeat(count.toInt()) { skip(number(8)) }
                    }
                }
            }
        }
    }
}
