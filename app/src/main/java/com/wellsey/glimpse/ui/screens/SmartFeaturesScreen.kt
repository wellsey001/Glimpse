package com.wellsey.glimpse.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ai.AiFeature
import com.wellsey.glimpse.ai.ModelState
import com.wellsey.glimpse.ai.Models
import com.wellsey.glimpse.ai.SmartIndex
import com.wellsey.glimpse.ai.People
import com.wellsey.glimpse.util.formatSize

/** Settings → Smart features: the on-device AI, each an optional one-time download. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartFeaturesScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart features") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SmartFeaturesList()
        }
    }
}

@Composable
fun SmartFeaturesList() {
    val context = LocalContext.current
    val states by Models.state.collectAsStateWithLifecycle()
    val progress by SmartIndex.progress.collectAsStateWithLifecycle()
    val version by SmartIndex.version.collectAsStateWithLifecycle()
    val chargingOnly by SmartIndex.chargingOnly.collectAsStateWithLifecycle()

    Card {
        Feature(Icons.Outlined.Lock, "Private & on your phone", "Everything runs on the phone. Your photos never leave it for these features.")
    }

    Card {
        Feature(Icons.Outlined.Category, "Smart categories", "Photos sorted into groups like food, pets, beaches and documents — in the Search tab.")
        Feature(Icons.Outlined.ImageSearch, "Search by description", "Find photos by what's in them: \"dog in the snow\", \"birthday cake\".")
        Download(states[AiFeature.Search], AiFeature.Search, onDone = { SmartIndex.start(context) }, onRemove = { SmartIndex.stop(context); SmartIndex.clear() })
        if (states[AiFeature.Search] == ModelState.Ready) {
            val count = androidx.compose.runtime.remember(version) { SmartIndex.count() }
            Spacer(Modifier.height(10.dp))
            if (progress.running) {
                Text("Getting photos ready… ${progress.done} of ${progress.total}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            } else {
                Text("$count photos and videos ready to search", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { SmartIndex.start(context) }) { Text("Check for new photos") }
            }
            ListItem(
                headlineContent = { Text("Only while charging") },
                supportingContent = { Text("Prepare new photos only when plugged in") },
                trailingContent = { Switch(checked = chargingOnly, onCheckedChange = null) },
                modifier = Modifier.toggleable(chargingOnly, role = Role.Switch) { SmartIndex.setChargingOnly(context, it) },
            )
        }
    }

    Card {
        Feature(Icons.Outlined.ContentCut, "Subject cutout", "Tap a subject in a photo to lift it out, then copy, share or save it. Powered by MobileSAM.")
        Download(states[AiFeature.Cutout], AiFeature.Cutout)
    }

    Card {
        Feature(Icons.Outlined.Face, "Blur faces", "Find and blur faces in the photo editor. Built in — nothing to download.")
        Feature(Icons.Outlined.Groups, "People grouping", "Group your phone's photos by the people in them, fully on your phone.")
        Download(states[AiFeature.People], AiFeature.People, onDone = { People.start(context) }, onRemove = { People.stop(context); People.clear() })
        if (states[AiFeature.People] == ModelState.Ready) {
            val peopleProgress by People.progress.collectAsStateWithLifecycle()
            Spacer(Modifier.height(10.dp))
            if (peopleProgress.running) {
                Text("Finding people… ${peopleProgress.done} of ${peopleProgress.total} photos", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { peopleProgress.done.toFloat() / peopleProgress.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            } else {
                Text("People appear at the top of the Search tab.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { People.start(context) }) { Text("Check for new photos") }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Download(state: ModelState?, feature: AiFeature, onDone: () -> Unit = {}, onRemove: () -> Unit = {}) {
    Spacer(Modifier.height(8.dp))
    when (state) {
        is ModelState.Downloading -> Column {
            Text(
                "Downloading… ${formatSize(state.done)} of ${formatSize(state.total)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { state.done.toFloat() / state.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { Models.cancel(feature) }) { Text("Cancel") }
        }
        ModelState.Ready -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Installed", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onRemove(); Models.remove(feature) }) { Text("Remove") }
        }
        else -> Column {
            if (state is ModelState.Failed) {
                Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
            }
            Button(onClick = { Models.download(feature, onDone) }, modifier = Modifier.fillMaxWidth()) {
                Text("Add ${feature.title} · ${formatSize(feature.totalBytes)}")
            }
            Text(
                "One-time download. Wi-Fi recommended.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
