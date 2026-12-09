package dev.nanochat

import org.json.JSONObject
import java.util.UUID

enum class MemoryProposalOrigin { MANUAL, USER_MESSAGE }

@ConsistentCopyVisibility
data class MemoryProposalSource private constructor(
    val origin: MemoryProposalOrigin,
    val conversationId: String? = null,
    val messageId: Long? = null,
    val truncated: Boolean = false,
) {
    val label: String get() = when (origin) {
        MemoryProposalOrigin.MANUAL -> "Ręcznie przygotowana propozycja"
        MemoryProposalOrigin.USER_MESSAGE -> "Twoja wiadomość nr " + messageId +
            (if (truncated) " (fragment)" else "")
    }
    val reference: String? get() = conversationId?.let { "Rozmowa: " + it.take(8) }

    internal fun encode(): JSONObject = JSONObject().put("kind", origin.name).apply {
        conversationId?.let { put("conversationId", it) }
        messageId?.let { put("messageId", it) }
        if (truncated) put("truncated", true)
    }

    companion object {
        fun manual() = MemoryProposalSource(MemoryProposalOrigin.MANUAL)

        fun userMessage(conversationId: String, messageId: Long, truncated: Boolean = false): MemoryProposalSource {
            require(UUID.fromString(conversationId).toString() == conversationId && messageId >= 0) {
                "Nie znaleziono źródłowej wiadomości w bieżącej rozmowie."
            }
            return MemoryProposalSource(MemoryProposalOrigin.USER_MESSAGE, conversationId, messageId, truncated)
        }

        internal fun decode(json: JSONObject): MemoryProposalSource = when (MemoryProposalOrigin.valueOf(json.getString("kind"))) {
            MemoryProposalOrigin.MANUAL -> manual()
            MemoryProposalOrigin.USER_MESSAGE -> userMessage(json.getString("conversationId"), json.getLong("messageId"),
                json.optBoolean("truncated"))
        }
    }
}

data class MemoryProposal(val id: String, val text: String, val source: MemoryProposalSource, val createdAt: Long) {
    internal fun encode() = JSONObject().put("id", id).put("text", text).put("source", source.encode()).put("createdAt", createdAt)

    companion object {
        internal fun decode(json: JSONObject): MemoryProposal {
            val id = json.getString("id")
            val text = validateProposalText(json.getString("text"))
            val time = json.getLong("createdAt")
            require(UUID.fromString(id).toString() == id && time > 0) { "Nieprawidłowa propozycja pamięci." }
            return MemoryProposal(id, text, MemoryProposalSource.decode(json.getJSONObject("source")), time)
        }
    }
}

internal fun validateProposalText(raw: String): String = raw.trim().also {
    require(it.length in 3..AuroraMemory.MAX_TEXT) {
        "Propozycja może zawierać od 3 do " + AuroraMemory.MAX_TEXT + " znaków."
    }
    require(it.none { char -> (char.isISOControl() && char !in "\n\r\t") ||
        char in '\u202A'..'\u202E' || char in '\u2066'..'\u2069' }) { "Propozycja zawiera niewidoczne znaki sterujące." }
}
