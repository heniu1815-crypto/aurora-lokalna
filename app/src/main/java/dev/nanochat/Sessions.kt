package dev.nanochat

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Role { USER, ASSISTANT, TOOL, NOTICE }

data class SessionInfo(val id: String, val title: String, val updated: Long, val projectId: String = ProjectStore.DEFAULT)

class Session(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "Nowa rozmowa",
    var updated: Long = System.currentTimeMillis(),
    val messages: MutableList<Msg> = mutableListOf(),
    var summary: String = "",
    var compactedThrough: Long = -1,
    var running: Boolean = false,
    val queued: MutableList<String> = mutableListOf(),
    var projectId: String = ProjectStore.DEFAULT,
) {
    fun add(role: Role, text: String, tool: String? = null, artifact: String? = null, artifactDraft: Boolean = false): Msg =
        Msg((messages.maxOfOrNull { it.id } ?: -1) + 1, role == Role.USER, text,
            role = role, tool = tool, artifact = artifact, artifactDraft = artifactDraft).also { messages += it }

    fun context(): List<Msg> = messages.filter {
        it.id > compactedThrough && !(it.role == Role.NOTICE && it.tool == NanoChatRecovery.NOTICE_TOOL)
    }
}

/** One atomic file per conversation. Compaction changes context, never deletes the transcript. */
class SessionStore(private val root: File) {
    init { check(root.exists() || root.mkdirs()) }
    private fun file(id: String): File {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        return File(root, "$id.json")
    }
    fun list(projectId: String? = null): List<SessionInfo> = root.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { f ->
        runCatching {
            val o = JSONObject(AtomicFile(f).readFully().toString(Charsets.UTF_8))
            SessionInfo(o.getString("id"), o.getString("title"), o.getLong("updated"), ProjectStore.safeId(o.optString("projectId")))
        }.getOrNull() // A damaged session is retained on disk, never overwritten by listing.
    }.filter { projectId == null || it.projectId == projectId }.sortedByDescending { it.updated }

    // ponytail: whole-session checkpoints; use incremental SQLite records if very long histories make saves slow.
    fun save(s: Session) {
        s.updated = System.currentTimeMillis()
        val o = JSONObject().put("version", 1).put("id", s.id).put("title", s.title)
            .put("projectId", ProjectStore.safeId(s.projectId)).put("updated", s.updated).put("summary", s.summary).put("compactedThrough", s.compactedThrough)
            .put("running", s.running).put("queued", JSONArray(s.queued))
            .put("messages", JSONArray(s.messages.map { m ->
                JSONObject().put("id", m.id).put("role", m.role.name).put("text", m.text)
                    .put("error", m.error).put("tool", m.tool).put("artifact", m.artifact)
                    .put("actionState", m.actionState.name).put("artifactDraft", m.artifactDraft)
            }))
        val atomic = AtomicFile(file(s.id))
        val stream = atomic.startWrite()
        try { stream.write(o.toString().toByteArray()); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }

    fun load(id: String): Session {
        val o = JSONObject(AtomicFile(file(id)).readFully().toString(Charsets.UTF_8))
        require(o.getInt("version") == 1) { "Unsupported conversation version" }
        val messages = o.getJSONArray("messages")
        val s = Session(id, o.getString("title"), o.getLong("updated"),
            summary = o.optString("summary"), compactedThrough = o.optLong("compactedThrough", -1),
            projectId = ProjectStore.safeId(o.optString("projectId")))
        repeat(messages.length()) { i ->
            val m = messages.getJSONObject(i)
            val role = Role.valueOf(m.getString("role"))
            val text = m.getString("text")
            s.messages += Msg(m.getLong("id"), role == Role.USER, text,
                error = if (m.has("error")) m.getString("error") else null,
                action = if (role == Role.ASSISTANT) parseAction(text) else null,
                actionState = ActionState.valueOf(m.optString("actionState", "Pending")),
                role = role, tool = if (m.has("tool")) m.getString("tool") else null,
                artifact = if (m.has("artifact")) m.getString("artifact") else null,
                artifactDraft = role == Role.TOOL && m.optBoolean("artifactDraft", false))
        }
        val queue = o.optJSONArray("queued") ?: JSONArray()
        repeat(queue.length()) { s.queued += queue.getString(it) }
        if (o.optBoolean("running")) {
            s.messages.indices.forEach { i ->
                if (s.messages[i].role == Role.TOOL && s.messages[i].text in setOf("Running…", "Wykonuję…", "Przygotowuję obraz…")) {
                    s.messages[i] = s.messages[i].copy(text = "Działanie zostało przerwane. Sprawdź zapisane pliki, zanim uruchomisz je ponownie.")
                }
            }
            s.add(Role.NOTICE, "Poprzednie zadanie przerwano. Zakończone operacje na plikach zachowano.")
            // An incomplete streamed tool/action request must never run after restart.
            val last = s.messages.indexOfLast { it.role == Role.ASSISTANT }
            if (last >= 0 && s.messages.drop(last + 1).none { it.role == Role.TOOL }) {
                s.messages[last] = s.messages[last].copy(action = null, actionState = ActionState.Dismissed,
                    error = "Interrupted. Tap Continue to resume deliberately.")
            }
            save(s)
        }
        return s
    }

    internal fun hasOriginal(id: String): Boolean {
        val f = file(id)
        return f.exists() || File(f.path + ".bak").exists()
    }
    fun delete(id: String) = AtomicFile(file(id)).delete()
    fun fork(s: Session, through: Long): Session {
        val copy = Session(title = "${s.title.take(60)} (odgałęzienie)", projectId = s.projectId)
        copy.messages += s.messages.filter { it.id <= through }.map {
            // A branch is history, never a request to execute a phone action again.
            if (it.actionState == ActionState.Pending) it.copy(actionState = ActionState.Dismissed) else it
        }
        if (s.compactedThrough <= through) { copy.summary = s.summary; copy.compactedThrough = s.compactedThrough }
        save(copy)
        return copy
    }
}
