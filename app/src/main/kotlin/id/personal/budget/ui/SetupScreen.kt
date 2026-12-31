package id.personal.budget.ui

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.personal.budget.capture.NotificationRecorderService
import id.personal.budget.data.runEngineCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun hasNotificationAccess(context: Context) =
    context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(NotificationRecorderService.component(context))

private fun isBatteryExempt(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

private fun appInfo(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

private fun packageUri(context: Context) = Uri.fromParts("package", context.packageName, null)

/** Opens the first settings page this phone actually has. */
private fun Context.openFirst(vararg intents: Intent) {
    for (intent in intents) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}

@SuppressLint("BatteryLife") // Only a Play Store rule; this app is never published.
@Composable
fun SetupScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(hasNotificationAccess(context)) }
    var battery by remember { mutableStateOf(isBatteryExempt(context)) }
    val connected by NotificationRecorderService.connected.collectAsStateWithLifecycle()

    // Permissions change in Android's settings, so check again whenever the user comes back.
    LifecycleResumeEffect(Unit) {
        access = hasNotificationAccess(context)
        battery = isBatteryExempt(context)
        onPauseOrDispose { }
    }
    LaunchedEffect(access, connected) {
        if (access && !connected) {
            delay(2_000)
            NotificationRecorderService.requestReconnect(context)
        }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Notification recorder", style = MaterialTheme.typography.headlineMedium)

        val working = access && connected
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                if (working) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
            ),
        ) {
            Text(
                when {
                    working -> "Recording is on"
                    access -> "Not connected. Trying to reconnect. If this stays for a minute, turn notification access off and on again."
                    else -> "Not recording: notification access is off"
                },
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Step(
            "1. Notification access", access,
            "Lets the app read notifications. It opens only the ones from apps you choose.",
        ) {
            Button(onClick = {
                context.openFirst(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        NotificationRecorderService.component(context).flattenToString(),
                    ),
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                )
            }) { Text("Open notification access") }
            if (!access) {
                Text(
                    "If the switch is greyed out or Android says \"Restricted setting\": open App info below, " +
                        "tap the three-dot menu, choose \"Allow restricted settings\", then try again. " +
                        "The menu item appears only after Android has blocked you once.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { context.openFirst(appInfo(context)) }) { Text("Open App info") }
            }
        }

        Step(
            "2. Battery optimisation", battery,
            "Without this exemption, Android may stop the recorder in the background.",
        ) {
            Button(onClick = {
                context.openFirst(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context)),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                )
            }) { Text("Allow background use") }
        }

        Step(
            "3. Xiaomi autostart", null,
            "POCO phones have their own background limits, which this app cannot check. Turn on Autostart " +
                "for Budget. Then in App info, set the battery saver option to \"No restrictions\".",
        ) {
            Button(onClick = {
                context.openFirst(
                    Intent().setComponent(
                        ComponentName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity",
                        ),
                    ),
                    appInfo(context),
                )
            }) { Text("Open autostart") }
            OutlinedButton(onClick = { context.openFirst(appInfo(context)) }) { Text("Open App info") }
        }

        EngineCheckCard()
    }
}

/** Temporary: Phase 3 replaces this with the real screens. */
@Composable
private fun EngineCheckCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf(emptyList<String>()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Money engine check", style = MaterialTheme.typography.titleMedium)
            Text("Runs the example from your specification with made-up money. Nothing is saved.")
            Button(onClick = {
                results = emptyList()
                scope.launch { results = runEngineCheck(context.applicationContext) }
            }) { Text("Run check") }
            results.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun Step(title: String, done: Boolean?, explanation: String, actions: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                when (done) {
                    true -> "Done"
                    false -> "Needed"
                    null -> "Check this yourself"
                },
                color = if (done == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Text(explanation)
            actions()
        }
    }
}
