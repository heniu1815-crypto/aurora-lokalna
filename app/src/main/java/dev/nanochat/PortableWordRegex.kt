package dev.nanochat

/**
 * The Android regex engine rejects inline (?U). Defining word transitions explicitly
 * keeps Polish letters and combining marks part of words on Android and desktop Java.
 * Use only for app-owned patterns whose \b tokens are outside character classes.
 */
internal fun portableWordRegex(pattern: String): Regex {
    val word = """[\p{L}\p{M}\p{N}\p{Pc}\u200C\u200D]"""
    val boundary = "(?:(?<!$word)(?=$word)|(?<=$word)(?!$word))"
    return Regex(pattern.replace("\\b", boundary), RegexOption.IGNORE_CASE)
}
