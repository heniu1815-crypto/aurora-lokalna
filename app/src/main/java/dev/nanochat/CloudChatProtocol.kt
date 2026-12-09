package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject

internal enum class CloudTextProvider(val label: String, val url: String, val id: String) {
    NANOGPT("NanoGPT", "https://api.nano-gpt.com/api/v1/chat/completions", "nano"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "or"),
    ;
    val host get() = java.net.URI(url).host
}

internal object CloudChatProtocol {
    const val MAX_CHARS = 12_000
    const val MAX_RESPONSE_BYTES = 512 * 1024
    private val regularId = Regex("[A-Za-z0-9][A-Za-z0-9_.:/+@-]{0,159}")
    fun validModel(id: String) = regularId.matches(id) &&
        id.lowercase(java.util.Locale.ROOT) !in setOf("auto", "openrouter/auto", "openrouter/free") &&
        !id.startsWith("@") && !id.startsWith("presets/") && !id.contains(":online", true) && !id.contains(":extended", true)
    fun validKey(key: String) = key.length in 10..512 && key.all { it in '!'..'~' }

    fun request(provider: CloudTextProvider, model: String, text: String, cap: Int, zdr: Boolean, english: Boolean = false): String {
        require(validModel(model) && text.isNotBlank() && text.length <= MAX_CHARS && cap in 64..2048)
        return JSONObject().put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", if (english)
                    "You are Aurora. Reply briefly in English by default. Follow the language explicitly requested. You have no tools or access to files."
                else "Jesteś Aurorą. Domyślnie odpowiadaj po polsku, zwięźle i jasno. Nie masz narzędzi ani dostępu do plików."))
                .put(JSONObject().put("role", "user").put("content", text)))
            .put("stream", false)
            .put("max_completion_tokens", cap)
            .also {
                if (provider == CloudTextProvider.OPENROUTER) {
                    it.put("provider", JSONObject().put("data_collection", "deny")
                        .put("require_parameters", true).put("allow_fallbacks", false)
                        .also { p -> if (zdr) p.put("zdr", true) })
                }
            }.toString()
    }

    data class Result(val text: String, val truncated: Boolean, val tokens: Int?)

    fun response(raw: String): Result {
        val root = JSONObject(raw)
        require(root.isNull("error") && root.optJSONArray("choices")?.length() == 1) { "Dostawca nie zwrócił jednej odpowiedzi tekstowej." }
        val choice = root.getJSONArray("choices").getJSONObject(0)
        val why = choice.optString("finish_reason")
        require(why == "stop" || why == "length") { "Dostawca nie ukończył odpowiedzi tekstowej." }
        val message = choice.getJSONObject("message")
        require(message.isNull("tool_calls") && message.isNull("function_call")) { "W tym trybie odpowiedzi narzędziowe są niedozwolone." }
        val content = (message.opt("content") as? String)?.trim().orEmpty()
        require(content.isNotEmpty()) { "Dostawca nie zwrócił treści tekstowej." }
        return Result(content, why == "length",
            root.optJSONObject("usage")?.optInt("total_tokens", -1)?.takeIf { it >= 0 })
    }

    fun httpError(status: Int) = when (status) {
        400, 404, 422 -> "Dostawca odrzucił model lub ustawienia (HTTP $status). Sprawdź dokładne ID i dostępność modelu."
        401, 403 -> "Brak dostępu (HTTP $status). Sprawdź klucz lub jego uprawnienia."
        402 -> "Brak salda lub limit klucza (HTTP 402)."
        429 -> "Limit dostawcy (HTTP 429). Aurora nie ponowi automatycznie."
        in 300..399 -> "Dostawca przekierował połączenie. Aurora nie przesyła klucza dalej."
        else -> "Dostawca nie ukończył żądania (HTTP $status). Aurora nie ponowi automatycznie."
    }
}
