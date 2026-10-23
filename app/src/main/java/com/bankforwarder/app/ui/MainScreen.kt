package com.bankforwarder.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bankforwarder.app.core.BankApps
import com.bankforwarder.app.data.LogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    // Permission states live outside DataStore — re-read them every time the
    // user comes back to the app (e.g. after toggling system settings).
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val listenerEnabled = remember(resumeTick) { isNotificationListenerEnabled(context) }
    val batteryExempt = remember(resumeTick) { isIgnoringBatteryOptimizations(context) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Bank Webhook Forwarder") })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            item {
                StatusCard(
                    listenerEnabled = listenerEnabled,
                    batteryExempt = batteryExempt,
                    context = context,
                )
            }

            item {
                WebhookCard(
                    savedUrl = state.settings.webhookUrl,
                    testInFlight = state.testInFlight,
                    message = state.message,
                    onSave = viewModel::saveWebhookUrl,
                    onTest = viewModel::sendTestWebhook,
                )
            }

            item {
                BankSelectionCard(
                    listenToAll = state.settings.listenToAllApps,
                    selected = state.settings.selectedPackages,
                    custom = state.settings.customPackages,
                    onToggleAll = viewModel::setListenToAllApps,
                    onToggleBank = viewModel::setBankSelected,
                    onAddCustom = viewModel::addCustomPackage,
                    onRemoveCustom = viewModel::removeCustomPackage,
                )
            }

            item {
                LogCard(
                    entries = state.log,
                    onClear = viewModel::clearLog,
                )
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun StatusCard(
    listenerEnabled: Boolean,
    batteryExempt: Boolean,
    context: Context,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))

            StatusRow(
                label = "Notification access",
                ok = listenerEnabled,
                okText = "Granted — listener is active",
                badText = "Not granted — deposits cannot be detected",
            )
            if (!listenerEnabled) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { openNotificationListenerSettings(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Grant notification access") }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))

            StatusRow(
                label = "Battery optimisation",
                ok = batteryExempt,
                okText = "Exempt — the listener can run in the background",
                badText = "Optimised — Android may kill the listener in the background",
            )
            if (!batteryExempt) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { requestIgnoreBatteryOptimizations(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Ignore battery optimisation") }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, okText: String, badText: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(
                text = if (ok) " ON " else " OFF ",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                if (ok) okText else badText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WebhookCard(
    savedUrl: String,
    testInFlight: Boolean,
    message: String?,
    onSave: (String) -> Unit,
    onTest: () -> Unit,
) {
    // Local field state, re-seeded whenever the saved value changes.
    var field by remember(savedUrl) { mutableStateOf(savedUrl) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Webhook", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Deposit notifications (NAP …) are POSTed to this URL as JSON: " +
                    "{\"package\", \"title\", \"text\", \"timestamp\"}. Retried up to 3 times.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                label = { Text("Webhook URL") },
                placeholder = { Text("https://your-server.example.com/webhook") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onSave(field) },
                    enabled = field.trim() != savedUrl,
                ) { Text("Save") }
                OutlinedButton(
                    onClick = onTest,
                    enabled = !testInFlight && savedUrl.isNotBlank(),
                ) { Text(if (testInFlight) "Sending…" else "Test webhook") }
            }
            if (message != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun BankSelectionCard(
    listenToAll: Boolean,
    selected: Set<String>,
    custom: Set<String>,
    onToggleAll: (Boolean) -> Unit,
    onToggleBank: (String, Boolean) -> Unit,
    onAddCustom: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
) {
    var customField by remember { mutableStateOf("") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Bank apps to listen to",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Listen to all apps", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Forward deposits from any app, not just banks",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = listenToAll, onCheckedChange = onToggleAll)
            }

            if (!listenToAll) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                BankApps.KNOWN.forEach { bank ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = bank.packageName in selected,
                            onCheckedChange = { onToggleBank(bank.packageName, it) },
                        )
                        Column {
                            Text(bank.displayName, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                bank.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (custom.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Custom packages",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    custom.sorted().forEach { pkg ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                pkg,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onRemoveCustom(pkg) }) { Text("Remove") }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = customField,
                        onValueChange = { customField = it },
                        label = { Text("Add package name") },
                        placeholder = { Text("com.example.bank") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (customField.isNotBlank()) {
                                onAddCustom(customField)
                                customField = ""
                            }
                        },
                    ) { Text("Add") }
                }
            }
        }
    }
}

@Composable
private fun LogCard(entries: List<LogEntry>, onClear: () -> Unit) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss dd/MM/yyyy", Locale.getDefault()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Activity log (last ${LogEntry.MAX_ENTRIES})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (entries.isNotEmpty()) {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
            }
            Spacer(Modifier.height(8.dp))

            if (entries.isEmpty()) {
                Text(
                    "No forwarded notifications yet. Grant notification access, save a " +
                        "webhook URL, then tap “Test webhook”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))
                    }
                    LogRow(entry = entry, timeFormat = timeFormat)
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, timeFormat: SimpleDateFormat) {
    val statusText: String
    val statusOk: Boolean
    when {
        entry.success -> {
            statusText = "HTTP ${entry.httpStatus}"
            statusOk = true
        }
        entry.attempts == 0 -> {
            statusText = "NO WEBHOOK URL"
            statusOk = false
        }
        entry.httpStatus != null -> {
            statusText = "HTTP ${entry.httpStatus} — FAILED"
            statusOk = false
        }
        else -> {
            statusText = "NO RESPONSE — FAILED"
            statusOk = false
        }
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = BankApps.displayNameFor(entry.packageName) + if (entry.isTest) " (test)" else "",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                color = if (statusOk) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.error,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    statusText,
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
        if (entry.title.isNotBlank()) {
            Text(entry.title, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            entry.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${timeFormat.format(Date(entry.timestamp))} • ${entry.attempts} attempt(s)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
