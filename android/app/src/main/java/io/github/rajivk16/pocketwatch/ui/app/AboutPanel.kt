package io.github.rajivk16.pocketwatch.ui.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.ui.parts.Panel
import io.github.rajivk16.pocketwatch.ui.parts.SectionTitle
import io.github.rajivk16.pocketwatch.ui.state.About

/** Laptop tab, last: the version and licence, the source, and the licences of the fonts and symbols bundled. */
@Composable
fun AboutPanel() {
    val ctx = LocalContext.current
    var licences by remember { mutableStateOf(false) }
    val version = remember { About.version(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.sec_about))
        Panel {
            Text(stringResource(R.string.about_line, version), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(About.SOURCE))) }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.about_source)) }
                OutlinedButton(onClick = { licences = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.about_licences)) }
            }
        }
    }
    if (licences) {
        val texts = remember {
            About.LICENCES.map { l -> l to runCatching { ctx.assets.open(l.file).bufferedReader().use { it.readText() } }.getOrDefault("") }
        }
        AlertDialog(
            onDismissRequest = { licences = false },
            confirmButton = { TextButton(onClick = { licences = false }) { Text(stringResource(R.string.about_licences_close)) } },
            title = { Text(stringResource(R.string.about_licences)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(texts, key = { it.first.file }) { (l, body) ->
                        Text(l.name, style = MaterialTheme.typography.titleSmall)
                        Text(l.licence, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
        )
    }
}
