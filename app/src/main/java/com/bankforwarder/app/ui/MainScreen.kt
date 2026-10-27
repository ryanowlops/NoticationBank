package com.bankforwarder.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import com.bankforwarder.app.core.UpdateChecker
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
    // Health-alert notifications need a runtime grant on Android 13+.
    val alertsGranted = remember(resumeTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val alertsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { resumeTick++ }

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
                    outboxCount = state.outboxCount,
                    lastForwardOkAt = state.lastForwardOkAt,
                    alertsGranted = alertsGranted,
                    onRetryOutbox = viewModel::retryOutboxNow,
                    onRequestAlerts = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            alertsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    context = context,
                )
            }

            item {
                UpdateCard(
                    currentVersion = remember { viewModel.currentVersionName() },
                    update = state.update,
                    checking = state.updateChecking,
                    onCheck = { viewModel.checkForUpdate(manual = true) },
                    context = context,
                )
            }

            item {
                WebhookCard(
                    savedUrl = state.settings.webhookUrl,
                    savedFallbackUrl = state.settings.fallbackWebhookUrl,
                    savedSecret = state.settings.webhookSecret,
                    testInFlight = state.testInFlight,
                    message = state.message,
                    onSave = { url, fallback, secret ->
                        viewModel.saveWebhookUrl(url)
                        viewModel.saveFallbackWebhookUrl(fallback)
                        viewModel.saveWebhookSecret(secret)
                    },
                    onTest = viewModel::sendTestWebhook,
                )
            }

            item {
                BankSelectionCard(
                    listenToAll = state.settings.listenToAllApps,
                    forwardAll = state.settings.forwardAllFromSelected,
                    selected = state.settings.selectedPackages,
                    custom = state.settings.customPackages,
                    onToggleAll = viewModel::setListenToAllApps,
                    onToggleForwardAll = viewModel::setForwardAllFromSelected,
                    onToggleBank = viewModel::setBankSelected,
                    onAddCustom = viewModel::addCustomPackage,
                    onRemoveCustom = viewModel::removeCustomPackage,
                )
            }

            item {
                LogCard(
                    entries = state.log,
                    onClear = viewModel::clearLog,
                    onResend = viewModel::resend,
                )
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun UpdateCard(
    currentVersion: String?,
    update: UpdateChecker.UpdateInfo?,
    checking: Boolean,
    onCheck: () -> Unit,
    context: Context,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("App version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Current version: v${currentVersion ?: "?"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (update != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "🎉 Update available: v${update.version}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { openExternalUrl(context, update.apkUrl ?: update.pageUrl) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Download APK v${update.version}") }
            } else {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCheck,
                    enabled = !checking,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (checking) "Checking…" else "Check for updates") }
            }
        }
    }
}

/** Opens [url] in the browser (used for the release APK / release page). */
private fun openExternalUrl(context: Context, url: String?) {
    if (url.isNullOrBlank()) return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

@Composable
private fun StatusCard(
    listenerEnabled: Boolean,
    batteryExempt: Boolean,
    outboxCount: Int,
    lastForwardOkAt: Long?,
    alertsGranted: Boolean,
    onRetryOutbox: () -> Unit,
    onRequestAlerts: () -> Unit,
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

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))

            // Delivery queue (v1.3): failed deliveries retry themselves,
            // this row is how the user SEES that the safety net exists —
            // and how long it has been since the last confirmed delivery.
            StatusRow(
                label = "Delivery queue",
                ok = outboxCount == 0,
                okText = "Empty — every deposit delivered",
                badText = "$outboxCount waiting — retrying automatically",
            )
            if (outboxCount > 0) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onRetryOutbox,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Retry now") }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Last delivered: " + (lastForwardOkAt?.let {
                    SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()).format(Date(it))
                } ?: "never"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(Modifier.height(16.dp))

                StatusRow(
                    label = "Health alerts",
                    ok = alertsGranted,
                    okText = "On — you'll be warned if forwarding breaks",
                    badText = "Off — the watchdog can't warn you if forwarding breaks",
                )
                if (!alertsGranted) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRequestAlerts,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Allow alerts") }
                }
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
    savedFallbackUrl: String,
    savedSecret: String,
    testInFlight: Boolean,
    message: String?,
    onSave: (String, String, String) -> Unit,
    onTest: () -> Unit,
) {
    // Local field state, re-seeded whenever the saved values change.
    var field by remember(savedUrl) { mutableStateOf(savedUrl) }
    var fallbackField by remember(savedFallbackUrl) { mutableStateOf(savedFallbackUrl) }
    var secretField by remember(savedSecret) { mutableStateOf(savedSecret) }
    val dirty = field.trim() != savedUrl ||
        fallbackField.trim() != savedFallbackUrl || secretField != savedSecret

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Webhook", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Deposit notifications are POSTed as JSON: {\"package\", \"title\", " +
                    "\"text\", \"timestamp\", \"amount\", \"balance\", \"rule\"}. " +
                    "Retried up to 3 times.",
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
            OutlinedTextField(
                value = fallbackField,
                onValueChange = { fallbackField = it },
                label = { Text("Fallback webhook URL (optional)") },
                placeholder = { Text("https://backup.example.com/webhook") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = secretField,
                onValueChange = { secretField = it },
                label = { Text("Signing secret (optional)") },
                placeholder = { Text("HMAC-SHA256 secret") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "With a secret set, each POST is signed in the header " +
                    "X-Bank-Forwarder-Signature: sha256=…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onSave(field, fallbackField, secretField) },
                    enabled = dirty,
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
    forwardAll: Boolean,
    selected: Set<String>,
    custom: Set<String>,
    onToggleAll: (Boolean) -> Unit,
    onToggleForwardAll: (Boolean) -> Unit,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Forward all notifications", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "From the listened apps — including spending, not only deposits",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = forwardAll, onCheckedChange = onToggleForwardAll)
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

private enum class LogFilter { ALL, SUCCESS, FAILED }

@Composable
private fun LogCard(
    entries: List<LogEntry>,
    onClear: () -> Unit,
    onResend: (LogEntry) -> Unit,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss dd/MM/yyyy", Locale.getDefault()) }
    var filter by remember { mutableStateOf(LogFilter.ALL) }
    val visible = when (filter) {
        LogFilter.ALL -> entries
        LogFilter.SUCCESS -> entries.filter { it.success }
        LogFilter.FAILED -> entries.filter { !it.success }
    }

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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(
                        selected = filter == LogFilter.ALL,
                        onClick = { filter = LogFilter.ALL },
                        label = { Text("All (${entries.size})") },
                    )
                    androidx.compose.material3.FilterChip(
                        selected = filter == LogFilter.SUCCESS,
                        onClick = { filter = LogFilter.SUCCESS },
                        label = { Text("Success (${entries.count { it.success }})") },
                    )
                    androidx.compose.material3.FilterChip(
                        selected = filter == LogFilter.FAILED,
                        onClick = { filter = LogFilter.FAILED },
                        label = { Text("Failed (${entries.count { !it.success }})") },
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (visible.isEmpty()) {
                    Text(
                        "Nothing in this filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visible.forEachIndexed { index, entry ->
                        if (index > 0) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(10.dp))
                        }
                        LogRow(entry = entry, timeFormat = timeFormat, onResend = onResend)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, timeFormat: SimpleDateFormat, onResend: (LogEntry) -> Unit) {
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
            buildString {
                append(timeFormat.format(Date(entry.timestamp)))
                append(" • ")
                append(entry.attempts)
                append(" attempt(s)")
                if (entry.note.isNotBlank()) {
                    append(" • ")
                    append(entry.note)
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!entry.success) {
            TextButton(onClick = { onResend(entry) }) { Text("Resend") }
        }
    }
}
