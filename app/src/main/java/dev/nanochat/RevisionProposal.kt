package dev.nanochat

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal enum class RevisionKind(val label: String) {
    APPEND("dopisanie"),
    REPLACE("zamiana fragmentu"),
}

/** A proposed text never implies that the original was updated. Hashes refer to exact UTF-8 bytes. */
internal data class RevisionProposal(
    val kind: RevisionKind,
    val content: String,
    val sourceSha256: String,
    val proposalSha256: String,
) {
    fun sourceMatches(bytes: ByteArray): Boolean = sha256(bytes) == sourceSha256
    fun proposalMatches(bytes: ByteArray): Boolean = sha256(bytes) == proposalSha256

    fun receipt(source: String, proposal: String): String =
        "Utworzono propozycję: $proposal. Nie zmieniono oryginału $source.\n" +
            "Operacja: ${kind.label}. Przejrzyj obie wersje w Bibliotece → Pliki projektu.\n" +
            "SHA-256 źródła: $sourceSha256\nSHA-256 propozycji: $proposalSha256"

    companion object {
        fun append(source: ByteArray, addition: String, limit: Int): RevisionProposal {
            require(addition.isNotEmpty()) { "Podaj treść do dopisania." }
            return build(RevisionKind.APPEND, source, limit) { it + addition }
        }

        fun replace(source: ByteArray, old: String, replacement: String, limit: Int): RevisionProposal {
            require(old.isNotEmpty()) { "Podaj dokładny fragment do zmiany." }
            return build(RevisionKind.REPLACE, source, limit) { decoded ->
                val at = decoded.indexOf(old)
                require(at >= 0 && at == decoded.lastIndexOf(old)) {
                    "Fragment musi wystąpić dokładnie raz. Odczytaj plik i spróbuj ponownie."
                }
                decoded.replaceRange(at, at + old.length, replacement)
            }
        }

        private fun build(
            kind: RevisionKind,
            source: ByteArray,
            limit: Int,
            transform: (String) -> String,
        ): RevisionProposal {
            require(source.size <= limit) { "Dokument jest za duży." }
            val decoded = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(source)).toString()
            } catch (_: java.nio.charset.CharacterCodingException) {
                throw IllegalArgumentException("Dokument źródłowy nie jest poprawnym tekstem UTF-8.")
            }
            val result = transform(decoded)
            val bytes = try {
                val encoded = Charsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(result))
                ByteArray(encoded.remaining()).also(encoded::get)
            } catch (_: java.nio.charset.CharacterCodingException) {
                throw IllegalArgumentException("Treść propozycji zawiera niepoprawne znaki.")
            }
            require(bytes.size <= limit) { "Propozycja przekracza dopuszczalny rozmiar dokumentu." }
            require(!source.contentEquals(bytes)) { "Propozycja nie zmienia treści dokumentu." }
            return RevisionProposal(kind, result, sha256(source), sha256(bytes))
        }
    }
}

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
