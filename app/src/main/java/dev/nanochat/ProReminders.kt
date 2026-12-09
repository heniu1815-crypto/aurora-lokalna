package dev.nanochat

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.*
import java.util.UUID

private const val REMINDER_ACTION = "dev.aurora.local.REMIND"
private const val REMINDER_CHANNEL = "aurora_reminders"
private const val MAX_TASKS = 250

data class ProTask(val id: String, val title: String, val atMillis: Long?, val done: Boolean, val notified: Boolean)

class ProReminders(context: Context) {
    private val app = context.applicationContext
    private val store = AtomicFile(File(File(app.filesDir, "pro_features").apply { mkdirs() }, "reminders.json"))
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    fun list(): List<ProTask> = synchronized(lock) {
        val bytes = try { store.readFully() } catch (_: FileNotFoundException) { return@synchronized emptyList() }
        require(bytes.size <= 1_000_000) { "Lista zadań jest zbyt duża." }
        val array = JSONArray(bytes.decodeToString())
        require(array.length() <= MAX_TASKS)
        (0 until array.length()).map {
            val row = array.getJSONObject(it)
            ProTask(UUID.fromString(row.getString("id")).toString(), row.getString("title").take(300),
                if (row.isNull("at")) null else row.getLong("at"),
                row.getBoolean("done"), row.optBoolean("notified"))
        }
    }

    private fun save(all: List<ProTask>) {
        require(all.size <= MAX_TASKS) { "Limit 250 zadań. Usuń ukończone pozycje." }
        val data = JSONArray()
        all.forEach { task ->
            data.put(JSONObject().put("id", task.id).put("title", task.title).put("at", task.atMillis ?: JSONObject.NULL)
                .put("done", task.done).put("notified", task.notified))
        }
        val stream = store.startWrite()
        try {
            stream.write(data.toString().encodeToByteArray()); store.finishWrite(stream)
        } catch (e: Exception) { store.failWrite(stream); throw e }
    }

    fun canNotify(): Boolean = notifications.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        (notifications.getNotificationChannel(REMINDER_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private fun intent(id: String) = Intent(app, ProReminderReceiver::class.java)
        .setAction(REMINDER_ACTION).setData(Uri.Builder().scheme("aurora-reminder").authority("task").appendPath(id).build())

    private fun pending(id: String, flags: Int) = PendingIntent.getBroadcast(app, 0, intent(id), flags or PendingIntent.FLAG_IMMUTABLE)

    private fun schedule(task: ProTask) {
        val trigger = task.atMillis ?: return
        if (task.done || task.notified) return
        val pi = checkNotNull(pending(task.id, PendingIntent.FLAG_UPDATE_CURRENT))
        val at = trigger.coerceAtLeast(System.currentTimeMillis() + 500L)
        if (canScheduleExact()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                return
            } catch (_: SecurityException) { /* Exact alarm permission can be revoked between check and use. */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun cancelAlarm(task: ProTask) {
        pending(task.id, PendingIntent.FLAG_NO_CREATE)?.let { pi -> alarms.cancel(pi); pi.cancel() }
        notifications.cancel(task.id, 0)
    }

    fun add(title: String, atMillis: Long? = null): ProTask = synchronized(lock) {
        val clean = title.trim()
        require(clean.length in 1..300) { "Wpisz treść zadania (maks. 300 znaków)." }
        require(atMillis == null || atMillis > System.currentTimeMillis()) { "Termin już minął." }
        val old = list()
        val task = ProTask(UUID.randomUUID().toString(), clean, atMillis, false, false)
        save(old + task)
        try { schedule(task) }
        catch (e: Exception) { save(old); throw e }
        task
    }

    fun setDone(id: String, done: Boolean) = synchronized(lock) {
        val all = list()
        val task = all.firstOrNull { it.id == id } ?: return@synchronized
        val changed = task.copy(done = done, notified = task.notified || task.atMillis?.let { it <= System.currentTimeMillis() } == true)
        save(all.map { if (it.id == id) changed else it })
        if (done) cancelAlarm(changed) else schedule(changed)
    }

    fun remove(id: String) = synchronized(lock) {
        val all = list()
        all.firstOrNull { it.id == id }?.let {
            save(all.filterNot { task -> task.id == id })
            cancelAlarm(it)
        }
    }

    fun cancelAllAlarms() = synchronized(lock) { list().forEach(::cancelAlarm) }

    fun reschedule() = synchronized(lock) {
        // Alarms do not survive reboot. Do not send old archival notifications on restore.
        val now = System.currentTimeMillis()
        list().filter { !it.done && !it.notified && it.atMillis != null && it.atMillis >= now - 86_400_000L }.forEach(::schedule)
    }

    internal fun fire(id: String) = synchronized(lock) {
        val all = list()
        val task = all.firstOrNull { it.id == id } ?: return@synchronized
        val at = task.atMillis ?: return@synchronized
        if (task.done || task.notified) return@synchronized
        if (at > System.currentTimeMillis()) { schedule(task); return@synchronized }
        if (!canNotify()) return@synchronized
        notifications.createNotificationChannel(NotificationChannel(REMINDER_CHANNEL, "Przypomnienia Aurory", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(app, MainActivity::class.java).setAction(ProEntryActions.REMINDERS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val appIntent = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(app, REMINDER_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Przypomnienie Aurory")
            .setContentText(task.title).setStyle(Notification.BigTextStyle().bigText(task.title))
            .setContentIntent(appIntent).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_REMINDER).build()
        notifications.notify(id, 0, notification)
        save(all.map { if (it.id == id) it.copy(notified = true) else it })
    }

    fun describe(task: ProTask): String {
        val due = task.atMillis ?: return "Dodano zadanie: ${task.title}."
        val date = ProReminderDates.format.format(Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault()))
        return "Zapisano przypomnienie: ${task.title} · $date." + when {
            !canNotify() -> " Powiadomienia są wyłączone. Włącz je w panelu Zadania i przypomnienia."
            !canScheduleExact() -> " Android może opóźnić powiadomienie. Dokładne alarmy włączysz w panelu."
            else -> ""
        }
    }

    fun handleChat(input: String): String? {
        val command = ProReminderCommand.parse(input) ?: return null
        return try {
            when (command) {
                is ProReminderCommand.Task -> describe(add(command.title))
                is ProReminderCommand.Remind -> describe(add(command.title, ProReminderDates.parse(command.whenText).toInstant().toEpochMilli()))
                ProReminderCommand.NeedDetails -> "Podaj termin i treść, np. „Przypomnij mi jutro o 18 zadzwonić” albo /przypomnij 24.12.2026 18:00 | odebrać paczkę."
            }
        } catch (_: DateTimeException) {
            "Niepoprawna data lub godzina. Użyj dd.MM.rrrr GG:mm, „jutro o 18” albo „za 15 minut”."
        } catch (e: Exception) { "Nie udało się dodać zadania: ${e.message ?: "błąd zapisu"}." }
    }

    companion object { private val lock = Any() }
}

class ProReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = ProReminders(context)
        // Only explicit local notifications and manifest-declared system broadcasts are allowed.
        runCatching {
            when (intent.action) {
                REMINDER_ACTION -> intent.data?.takeIf { it.scheme == "aurora-reminder" && it.host == "task" }?.lastPathSegment?.let(store::fire)
                Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> store.reschedule()
            }
        }.onFailure { android.util.Log.w("AuroraReminders", "Nie udało się obsłużyć przypomnienia", it) }
    }
}

@Composable
fun ProRemindersPanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val reminders = remember(context) { ProReminders(context) }
    var tasks by remember { mutableStateOf(emptyList<ProTask>()) }
    var title by remember { mutableStateOf("") }
    var whenText by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<ProTask?>(null) }
    var notificationAllowed by remember { mutableStateOf(reminders.canNotify()) }
    var exactAllowed by remember { mutableStateOf(reminders.canScheduleExact()) }
    fun refresh() {
        tasks = try { reminders.list() } catch (_: Exception) { info = "Nie można odczytać zadań."; emptyList() }
        notificationAllowed = reminders.canNotify()
        exactAllowed = reminders.canScheduleExact()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) reminders.reschedule()
        refresh()
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        reminders.reschedule()
        refresh()
    }
    LaunchedEffect(reminders) { refresh() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.85f), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Zadania i przypomnienia", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(title, { title = it.take(300) }, label = { Text("Co zrobić?") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(whenText, { whenText = it.take(40) }, label = { Text("Termin (opcjonalny)") },
                        supportingText = { Text("Jutro o 18, za 15 minut lub dd.MM.rrrr GG:mm") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        try {
                            val at = whenText.trim().takeIf(String::isNotBlank)?.let { ProReminderDates.parse(it).toInstant().toEpochMilli() }
                            info = reminders.describe(reminders.add(title, at))
                            title = ""; whenText = ""; refresh()
                        } catch (_: DateTimeException) { info = "Niepoprawny termin." }
                        catch (e: Exception) { info = e.message ?: "Nie udało się zapisać." }
                    }, enabled = title.isNotBlank()) { Text("Dodaj") }
                    if (!notificationAllowed) TextButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }) { Text("Zezwól na powiadomienia") }
                    if (!notificationAllowed) TextButton(onClick = {
                        settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }) { Text("Otwórz ustawienia powiadomień") }
                    if (Build.VERSION.SDK_INT >= 31 && !exactAllowed) TextButton(onClick = {
                        settings.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                    }) { Text("Włącz dokładne godziny") }
                    if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                }
                items(tasks.sortedWith(compareBy<ProTask> { it.done }.thenBy { it.atMillis ?: Long.MAX_VALUE }), key = { it.id }) { task ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(task.done, onCheckedChange = { done -> runCatching { reminders.setDone(task.id, done) }.onFailure { info = "Nie udało się zmienić zadania." }; refresh() })
                        Column(Modifier.weight(1f)) {
                            Text(task.title)
                            task.atMillis?.let { at ->
                                val date = ProReminderDates.format.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
                                val state = when { task.done -> "ukończone"; task.notified -> "powiadomiono"; at <= System.currentTimeMillis() -> "po terminie"; else -> "zaplanowane" }
                                Text("$date · $state", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = { remove = task }) { Text("Usuń") }
                    }
                }
                item { TextButton(onClick = onDismiss) { Text("Zamknij") } }
            }
        }
    }
    remove?.let { task ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("Usunąć zadanie?") },
            text = { Text("„${task.title}”. Powiązane powiadomienie zostanie anulowane.") },
            confirmButton = { TextButton(onClick = { runCatching { reminders.remove(task.id) }.onFailure { info = "Nie udało się usunąć zadania." }; remove = null; refresh() }) { Text("Usuń") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Anuluj") } })
    }
}
