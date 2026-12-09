package dev.nanochat

import android.os.Bundle
import android.content.Context
import androidx.compose.ui.res.stringResource
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.nanochat.ui.NanoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: ChatViewModel by viewModels()
    private var startupReady by mutableStateOf(false)
    private var pendingEntry: ProEntryRequest? = null
    private var pendingNotice: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AuroraLanguage.current(newBase).localizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PrivacyMode.initialize(this)
        if (savedInstanceState == null) handleEntry(intent)
        val language = AuroraLanguage.current(this)
        val languageControl = AuroraLanguageControl(language) { chosen ->
            if (chosen != language && !vm.busy) {
                chosen.select(this)
                recreate()
            }
        }
        setContent {
            CompositionLocalProvider(LocalAuroraLanguage provides languageControl) {
                NanoTheme {
                    var attempt by remember { mutableIntStateOf(0) }
                    var failure by remember { mutableStateOf(false) }
                    LaunchedEffect(attempt) {
                        if (!startupReady) {
                            failure = false
                            try {
                                withContext(Dispatchers.IO) { ProVault(applicationContext).recoverInterruptedRestore() }
                                pendingEntry?.let(vm::acceptProEntry)
                                pendingEntry = null
                                pendingNotice?.let(vm::showNotice)
                                pendingNotice = null
                                startupReady = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failure = true
                            }
                        }
                    }
                    if (startupReady) ChatScreen(vm)
                    else Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (!failure) {
                                    CircularProgressIndicator()
                                    Text(stringResource(R.string.restore_preparing))
                                } else {
                                    Text(stringResource(R.string.restore_error), style = MaterialTheme.typography.titleMedium)
                                    Text(stringResource(R.string.restore_preserved))
                                    Button(onClick = { attempt++ }) { Text(stringResource(R.string.retry_check)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleEntry(intent)
    }

    private fun handleEntry(intent: Intent) {
        if (ShareWorkInbox.isShareIntent(intent)) {
            lifecycleScope.launch {
                val staged = try {
                    ShareWorkInbox(applicationContext).stage(intent)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = e.message?.take(220) ?: "Nie udało się dodać danych do skrzynki."
                    if (startupReady) vm.showNotice(message) else pendingNotice = message
                    false
                }
                if (staged) {
                    val entry = ProEntryRequest(ShareWorkInbox.ROUTE)
                    if (startupReady) vm.acceptProEntry(entry) else pendingEntry = entry
                }
            }
            return
        }
        val entry = ProEntryActions.parse(intent)
        if (startupReady) vm.acceptProEntry(entry) else pendingEntry = entry
    }
}
