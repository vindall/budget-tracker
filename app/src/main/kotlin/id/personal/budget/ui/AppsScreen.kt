package id.personal.budget.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.personal.budget.budgetApp
import id.personal.budget.data.MonitoredApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun installedApps(context: Context): List<MonitoredApp> = withContext(Dispatchers.IO) {
    val packages = context.packageManager
    packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { MonitoredApp(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun AppsScreen(modifier: Modifier = Modifier) {
    val app = LocalContext.current.budgetApp
    val dao = remember { app.database.recorder() }
    val installed by produceState<List<MonitoredApp>?>(null) { value = installedApps(app) }
    val monitored by remember { dao.monitoredApps() }.collectAsStateWithLifecycle(emptyList())
    var search by rememberSaveable { mutableStateOf("") }

    val chosen = monitored.map { it.packageName }.toSet()
    val shown = installed.orEmpty()
        .filter { it.label.contains(search.trim(), ignoreCase = true) }
        .sortedByDescending { it.packageName in chosen }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Apps to record", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineMedium)
        Text("${chosen.size} chosen. Notifications from all other apps are ignored and never stored.")
        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
            label = { Text("Search") }, singleLine = true,
        )
        if (installed == null) Text("Loading apps…")
        LazyColumn {
            items(shown, key = { it.packageName }) { item ->
                val checked = item.packageName in chosen
                Row(
                    Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) { on ->
                        app.scope.launch {
                            if (on) dao.monitor(item) else dao.stopMonitoring(item.packageName)
                        }
                    }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, onCheckedChange = null)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(item.label)
                        Text(item.packageName, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
