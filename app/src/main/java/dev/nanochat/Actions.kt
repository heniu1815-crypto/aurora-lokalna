package dev.nanochat

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONObject
import java.net.URI
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Phone actions the model can propose. The Prompt API (beta4) has no native tool calling, so the
 * model emits `<action>{json}</action>` and we parse it here. Model output is untrusted: every field
 * is validated, anything malformed is dropped, and nothing runs until the user taps the button.
 */
sealed interface Action {
    data class Timer(val seconds: Int, val label: String) : Action
    data class Alarm(val hour: Int, val minute: Int, val label: String) : Action
    data class Event(val title: String, val start: LocalDateTime, val minutes: Int) : Action
    data class Search(val query: String) : Action
    data class Place(val query: String) : Action
    data class Dial(val number: String) : Action
    data class Sms(val number: String, val text: String) : Action
    data class Email(val to: String, val subject: String, val body: String) : Action
    data class Open(val url: String) : Action
    data class Share(val text: String) : Action
}

enum class ActionState { Pending, Done, Dismissed, Failed }

private val TAG = Regex("<action>(.*?)</action>", RegexOption.DOT_MATCHES_ALL)
private val PHONE = Regex("^[+0-9 ()\\-]{3,20}$")
private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/** Text to show while streaming or after: the action tag (complete or still arriving) is hidden. */
fun visibleText(raw: String): String {
    val open = raw.indexOf("<action>")
    if (open < 0) return raw.trim()
    val close = raw.indexOf("</action>", open)
    return if (close < 0) raw.substring(0, open).trim()
    else (raw.substring(0, open) + raw.substring(close + "</action>".length)).trim()
}

/** Extracts and validates the action from a finished reply, or null. */
fun parseAction(raw: String): Action? {
    val json = TAG.find(raw)?.groupValues?.get(1)
        ?: raw.trim().takeIf { it.startsWith("{") && it.contains("\"type\"") }
        ?: return null
    return runCatching { fromJson(JSONObject(json.trim().removePrefix("```json").removePrefix("```").removeSuffix("```"))) }.getOrNull()
}

private fun JSONObject.str(key: String, max: Int = 500, required: Boolean = true): String {
    val v = optString(key, "").trim()
    require(!required || v.isNotEmpty()) { "missing $key" }
    return v.take(max)
}

private fun fromJson(o: JSONObject): Action? = when (o.optString("type")) {
    "timer" -> o.getInt("seconds").takeIf { it in 1..86_400 }?.let { Action.Timer(it, o.str("label", 80, false)) }
    "alarm" -> {
        val h = o.getInt("hour"); val m = o.optInt("minute", 0)
        if (h in 0..23 && m in 0..59) Action.Alarm(h, m, o.str("label", 80, false)) else null
    }
    "event" -> Action.Event(
        o.str("title", 200),
        LocalDateTime.parse(o.str("start", 32).replace(' ', 'T').let { if (it.length == 16) "$it:00" else it }),
        o.optInt("minutes", 60).coerceIn(5, 1440),
    )
    "search" -> Action.Search(o.str("query"))
    "map" -> Action.Place(o.str("query"))
    "dial" -> o.str("number", 20).takeIf { PHONE.matches(it) }?.let { Action.Dial(it) }
    "sms" -> o.str("number", 20).takeIf { PHONE.matches(it) }?.let { Action.Sms(it, o.str("text", 1000, false)) }
    "email" -> o.str("to", 254).takeIf { EMAIL.matches(it) }
        ?.let { Action.Email(it, o.str("subject", 200, false), o.str("body", 2000, false)) }
    "open" -> o.str("url", 2000).takeIf { u ->
        runCatching { URI(u).let { it.scheme in setOf("http", "https") && !it.host.isNullOrEmpty() } }.getOrDefault(false)
    }?.let { Action.Open(it) }
    "share" -> Action.Share(o.str("text", 2000))
    else -> null
}

/** Card copy: title, detail, button verb, and the line shown after it ran. */
data class ActionCopy(val icon: Int, val title: String, val detail: String, val verb: String, val done: String)

private val WHEN = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.forLanguageTag("pl-PL"))

fun Action.describe(): ActionCopy = when (this) {
    is Action.Timer -> ActionCopy(R.drawable.ic_timer, "Ustaw minutnik",
        listOf(duration(seconds), label).filter { it.isNotEmpty() }.joinToString(", "), "Ustaw minutnik", "Minutnik przekazano do zegara")
    is Action.Alarm -> ActionCopy(R.drawable.ic_alarm, "Ustaw budzik",
        listOf("%02d:%02d".format(hour, minute), label).filter { it.isNotEmpty() }.joinToString(", "), "Ustaw budzik", "Budzik przekazano do zegara")
    is Action.Event -> ActionCopy(R.drawable.ic_event, "Dodaj do kalendarza",
        "$title, ${start.format(WHEN)}, ${duration(minutes * 60)}", "Dodaj wydarzenie", "Otwarto kalendarz")
    is Action.Search -> ActionCopy(R.drawable.ic_search, "Szukaj w internecie", query, "Szukaj", "Otwarto wyszukiwarkę")
    is Action.Place -> ActionCopy(R.drawable.ic_map, "Otwórz w Mapach", query, "Otwórz Mapy", "Otwarto Mapy")
    is Action.Dial -> ActionCopy(R.drawable.ic_call, "Zadzwoń: $number",
        "Aplikacja otworzy wybieranie numeru. Nie zadzwoni bez Twojej akcji.", "Otwórz telefon", "Otwarto wybieranie numeru")
    is Action.Sms -> ActionCopy(R.drawable.ic_sms, "SMS: $number", text.ifEmpty { "Pusta wiadomość" }, "Otwórz Wiadomości", "Otwarto Wiadomości")
    is Action.Email -> ActionCopy(R.drawable.ic_mail, "E-mail: $to", subject.ifEmpty { body.take(120) }, "Otwórz pocztę", "Otwarto pocztę")
    is Action.Open -> ActionCopy(R.drawable.ic_link, "Otwórz link", url, "Otwórz link", "Otwarto link")
    is Action.Share -> ActionCopy(R.drawable.ic_share, "Udostępnij tekst", text.take(200), "Udostępnij", "Otwarto udostępnianie")
}

private fun duration(seconds: Int): String {
    val h = seconds / 3600; val m = seconds % 3600 / 60; val s = seconds % 60
    return listOfNotNull(h.takeIf { it > 0 }?.let { "$it h" }, m.takeIf { it > 0 }?.let { "$it min" },
        s.takeIf { it > 0 }?.let { "$it s" }).joinToString(" ").ifEmpty { "0 s" }
}

/** Intents to try in order; the first one an installed app handles wins. */
fun Action.intents(): List<Intent> = when (this) {
    is Action.Timer -> listOf(Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_MESSAGE, label)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    is Action.Alarm -> listOf(Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    is Action.Event -> {
        val begin = start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        listOf(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + minutes * 60_000L))
    }
    is Action.Search -> listOf(
        Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))),
    )
    is Action.Place -> listOf(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))
    is Action.Dial -> listOf(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))))
    is Action.Sms -> listOf(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", text))
    is Action.Email -> listOf(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to)))
        .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body))
    is Action.Open -> listOf(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    is Action.Share -> listOf(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

/** Tool spec for the system instruction. Kept short: the on-device model's context is ~4k tokens. */
fun actionInstructions(now: LocalDateTime): String = """
You are Nano, a helpful assistant running on the user's phone. Be concise and accurate.
Current local time: ${now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH))}.
When the user asks you to do something on the phone, reply with exactly one tag, then one short sentence:
<action>{"type":"timer","seconds":300,"label":"Pasta"}</action>
Action types and fields:
timer: seconds, label | alarm: hour (0-23), minute, label | event: title, start (YYYY-MM-DDTHH:MM), minutes
search: query | map: query | dial: number | sms: number, text | email: to, subject, body
open: url (https only) | share: text
Use dial, sms and email only with a number or address the user gave. Use search for news, prices or facts you are unsure of.
For everything else, answer normally without a tag.
""".trim()
