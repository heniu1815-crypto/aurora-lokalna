package dev.nanochat

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

const val MAX_SKILL_BYTES = 8 * 1024

data class LocalSkill(val name: String, val body: String)

fun parseLocalSkill(bytes: ByteArray): LocalSkill {
    require(bytes.size <= MAX_SKILL_BYTES) { "Limit skilla to 8 KiB." }
    val raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    val lines = raw.removePrefix("\uFEFF").lines()
    require(lines.firstOrNull()?.trim() == "---") { "Brak nagłówka SKILL.md." }
    val end = lines.indexOfFirstAfterFirstDelimiter()
    require(end > 1) { "Nagłówek nie jest zamknięty." }
    val header = lines.subList(1, end)
    val name = header.singleOrNull { it.startsWith("name:") }?.substringAfter(':')?.trim()
        ?.removeSurrounding("\"")?.removeSurrounding("'").orEmpty()
    require(Regex("[a-z0-9]+(?:-[a-z0-9]+)*").matches(name) && name.length <= 64) { "Nieprawidłowa nazwa skilla." }
    require(header.any { it.startsWith("description:") && it.substringAfter(':').isNotBlank() }) { "Brak opisu skilla." }
    require(header.none { it.startsWith("allowed-tools:") }) { "Import obsługuje wyłącznie skille tekstowe." }
    val body = lines.drop(end + 1).joinToString("\n").trim()
    require(body.isNotBlank()) { "Skill nie ma treści." }
    return LocalSkill(name, body)
}
private fun List<String>.indexOfFirstAfterFirstDelimiter() = indices.firstOrNull { it > 0 && this[it].trim() == "---" } ?: -1

class LocalSkillStore(private val directory: File) {
    init { check(directory.exists() || directory.mkdirs()) }
    @Synchronized fun add(bytes: ByteArray): String {
        val skill = parseLocalSkill(bytes)
        val file = File(directory, "${skill.name}.md")
        require(file.createNewFile()) { "Skill o tej nazwie już istnieje." }
        try { file.writeBytes(bytes) } catch (e: Exception) { file.delete(); throw e }
        return skill.name
    }
    fun list(): List<LocalSkill> = directory.listFiles().orEmpty().filter {
        it.isFile && it.extension == "md" && it.length() <= MAX_SKILL_BYTES
    }.mapNotNull { runCatching { parseLocalSkill(it.readBytes()) }.getOrNull() }.sortedBy { it.name }
}

fun boundedSkillRead(input: java.io.InputStream): ByteArray {
    val result = ByteArray(MAX_SKILL_BYTES + 1)
    var length = 0
    while (length < result.size) {
        val n = input.read(result, length, result.size - length)
        if (n <= 0) break
        length += n
    }
    return result.copyOf(length)
}
