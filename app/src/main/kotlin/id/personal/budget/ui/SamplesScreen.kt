package id.personal.budget.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.personal.budget.budgetApp
import id.personal.budget.capture.exportSamples
import id.personal.budget.capture.toFieldJson
import id.personal.budget.capture.toFieldMap
import id.personal.budget.core.SampleMasker
import id.personal.budget.data.CapturedNotification
import id.personal.budget.data.Setting
import id.personal.budget.data.SettingNames
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm:ss")

private fun formatTime(millis: Long) =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timeFormat)

@Composable
fun SamplesScreen(modifier: Modifier = Modifier) {
    val app = LocalContext.current.budgetApp
    val dao = remember { app.database.recorder() }
    val captured by remember { dao.captured() }.collectAsStateWithLifecycle(emptyList())
    val savedWords by remember { dao.setting(SettingNames.ALWAYS_MASK) }.collectAsStateWithLifecycle(null)
    val discarded by remember { dao.setting(SettingNames.DISCARDED_OTPS) }.collectAsStateWithLifecycle(null)
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }

    val words = savedWords.orEmpty().split(',')
    val open = captured.find { it.id == openId }
    if (open != null) {
        BackHandler { openId = null }
        ReviewScreen(
            open, words, modifier,
            onSave = { fields ->
                app.scope.launch { dao.setReviewed(open.id, fields.toFieldJson()) }
                openId = null
            },
            onDelete = {
                app.scope.launch { dao.delete(open.id) }
                openId = null
            },
            onBack = { openId = null },
        )
    } else {
        SampleList(captured, savedWords, discarded ?: "0", modifier, onOpen = { openId = it })
    }
}

@Composable
private fun SampleList(
    captured: List<CapturedNotification>,
    savedWords: String?,
    discarded: String,
    modifier: Modifier,
    onOpen: (Long) -> Unit,
) {
    val app = LocalContext.current.budgetApp
    val dao = remember { app.database.recorder() }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var editingWords by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    val reviewed = captured.count { it.reviewedJson != null }

    // Opens Android's own file picker. It grants access to just the one file the user creates.
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.scope.launch {
            message = try {
                val samples = dao.reviewed()
                val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                output.use { it.write(exportSamples(samples).toByteArray()) }
                "Exported ${samples.size} samples. The file is not encrypted."
            } catch (_: IOException) {
                "Export failed: the file could not be written."
            }
        }
    }

    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Samples", style = MaterialTheme.typography.headlineMedium)
                Text("${captured.size} captured, $reviewed reviewed, $discarded OTPs discarded")
                Text(
                    "Only reviewed samples are exported. Raw notifications are deleted after 30 days.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saveFile.launch("budget-samples.json") }, enabled = reviewed > 0) {
                        Text("Export reviewed")
                    }
                    OutlinedButton(onClick = { editingWords = true }) { Text("Words to mask") }
                }
                TextButton(onClick = { confirmingDelete = true }, enabled = captured.isNotEmpty()) {
                    Text("Delete all samples")
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (captured.isEmpty()) Text("Nothing yet. New notifications from your chosen apps will appear here.")
            }
        }
        items(captured, key = { it.id }) { sample ->
            val fields = remember(sample.fieldsJson) { sample.fieldsJson.toFieldMap() }
            Card(Modifier.fillMaxWidth().clickable { onOpen(sample.id) }) {
                Column(Modifier.padding(12.dp)) {
                    val status = if (sample.reviewedJson != null) "Reviewed" else "Not reviewed"
                    Text(
                        "${sample.appLabel} · ${formatTime(sample.postedAt)} · $status",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        fields.values.distinct().joinToString("\n"),
                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (editingWords) {
        var text by rememberSaveable { mutableStateOf(savedWords.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editingWords = false },
            title = { Text("Words to always mask") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your name and people you often send money to, separated by commas. Stays on this phone.")
                    OutlinedTextField(text, { text = it })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    app.scope.launch { dao.put(Setting(SettingNames.ALWAYS_MASK, text)) }
                    editingWords = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingWords = false }) { Text("Cancel") } },
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete all ${captured.size} samples?") },
            text = { Text("This cannot be undone. Files you already exported are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    app.scope.launch { dao.deleteAll() }
                    confirmingDelete = false
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ReviewScreen(
    sample: CapturedNotification,
    alwaysMask: List<String>,
    modifier: Modifier,
    onSave: (Map<String, String>) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val fields = remember(sample.id) { sample.fieldsJson.toFieldMap() }
    // Apps often repeat the same text in several fields, so each distinct text is reviewed once.
    val edits = remember(sample.id, alwaysMask) {
        val reviewed = sample.reviewedJson?.toFieldMap().orEmpty()
        mutableStateMapOf<String, String>().apply {
            fields.forEach { (name, raw) -> put(raw, reviewed[name] ?: SampleMasker.mask(raw, alwaysMask)) }
        }
    }

    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Review sample", style = MaterialTheme.typography.headlineMedium)
        Text("${sample.appLabel} · ${formatTime(sample.postedAt)}")
        Text(
            "Check the boxes for names, account numbers and balances. Replace letters with X and digits with 0. " +
                "Leave the transaction amount and shop names. Only the text in the boxes is exported.",
            style = MaterialTheme.typography.bodySmall,
        )
        fields.entries.groupBy({ it.value }, { it.key }).forEach { (raw, names) ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Original (stays on this phone)", style = MaterialTheme.typography.labelMedium)
                    Text(raw)
                    OutlinedTextField(
                        edits.getValue(raw), { edits[raw] = it }, Modifier.fillMaxWidth(),
                        label = { Text("Export: ${names.joinToString()}") },
                    )
                    TextButton(onClick = { edits[raw] = raw }) { Text("Undo all masking") }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(fields.mapValues { edits.getValue(it.value) }) }) { Text("Mark reviewed") }
            OutlinedButton(onClick = onBack) { Text("Back") }
            TextButton(onClick = onDelete) { Text("Delete") }
        }
    }
}
