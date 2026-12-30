package com.wellsey.glimpse.ui.immich

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.data.immich.Backup
import com.wellsey.glimpse.data.immich.Immich
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.util.formatDateTime

/** Backup settings: on/off, which folders, when, and keeping the phone from stopping it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(gallery: GalleryViewModel, onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val account by Immich.account.collectAsStateWithLifecycle()
    val settings by Backup.settings.collectAsStateWithLifecycle()
    val status by Backup.status.collectAsStateWithLifecycle()
    val albums by gallery.albums.collectAsStateWithLifecycle()
    var done by remember { mutableIntStateOf(-1) }
    var total by remember { mutableIntStateOf(0) }

    // Recount after each run, after changing folders, and while a run is going.
    LaunchedEffect(settings.folders, status.running, status.lastRun, status.done) {
        val (d, t) = runCatching { Backup.summary(context) }.getOrDefault(0 to 0)
        done = d; total = t
    }

    var batteryOk by remember { mutableStateOf(ignoresBattery(context)) }
    var notificationsOk by remember { mutableStateOf(canNotify(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryOk = ignoresBattery(context)
        notificationsOk = canNotify(context)
    }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsOk = canNotify(context)
    }

    fun setEnabled(on: Boolean) {
        Backup.update(context) { s ->
            // First time on: start with the camera folder.
            val folders = if (on && s.folders.isEmpty())
                albums.filter { it.relativePath.startsWith("DCIM/Camera", true) || it.name.equals("Camera", true) }
                    .map { it.bucketId }.toSet()
            else s.folders
            s.copy(enabled = on, folders = folders)
        }
        if (on && !notificationsOk && Build.VERSION.SDK_INT >= 33) {
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        if (account == null) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Connect to your Immich server first", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onConnect) { Text("Connect") }
            }
            return@Scaffold
        }

        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text("Back up to Immich", fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text("New photos and videos in the folders below upload automatically") },
                    trailingContent = { Switch(checked = settings.enabled, onCheckedChange = null) },
                    modifier = Modifier.toggleable(settings.enabled, role = Role.Switch) { setEnabled(it) },
                )
            }
            item {
                StatusCard(
                    enabled = settings.enabled,
                    running = status.running,
                    progressDone = status.done,
                    progressTotal = status.total,
                    current = status.current,
                    backedUp = done,
                    total = total,
                    lastRun = status.lastRun,
                    lastUploaded = status.lastUploaded,
                    error = status.lastError,
                    onRun = { Backup.runNow(context) },
                    canRun = settings.enabled && settings.folders.isNotEmpty(),
                )
            }

            // Keep it running
            if (settings.enabled && (!batteryOk || !notificationsOk)) {
                item { SectionTitle("Keep backup running") }
                if (!batteryOk) item {
                    Hint(
                        icon = { Icon(Icons.Outlined.BatteryAlert, null, tint = MaterialTheme.colorScheme.tertiary) },
                        title = "Let Glimpse run in the background",
                        body = "Your phone may stop backups to save battery. Allow Glimpse to run without battery restrictions." +
                            if (isColorOs()) " On ColorOS also check Settings → Apps → Glimpse → Battery usage → Allow background activity." else "",
                        primary = "Allow" to { requestBattery(context) },
                        secondary = "App settings" to { openAppSettings(context) },
                    )
                }
                if (!notificationsOk && Build.VERSION.SDK_INT >= 33) item {
                    Hint(
                        icon = { Icon(Icons.Outlined.Notifications, null, tint = MaterialTheme.colorScheme.tertiary) },
                        title = "Show backup progress",
                        body = "Android needs a notification while a backup is running, or it may stop it.",
                        primary = "Allow" to { notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
            }

            item { SectionTitle("When") }
            item {
                ListItem(
                    headlineContent = { Text("Only on Wi-Fi") },
                    supportingContent = { Text("Don't use mobile data") },
                    trailingContent = { Switch(checked = settings.wifiOnly, onCheckedChange = null) },
                    modifier = Modifier.toggleable(settings.wifiOnly, role = Role.Switch) { v ->
                        Backup.update(context) { it.copy(wifiOnly = v) }
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Only while charging") },
                    supportingContent = { Text("\"Back up now\" still works any time") },
                    trailingContent = { Switch(checked = settings.chargingOnly, onCheckedChange = null) },
                    modifier = Modifier.toggleable(settings.chargingOnly, role = Role.Switch) { v ->
                        Backup.update(context) { it.copy(chargingOnly = v) }
                    },
                )
            }

            item { SectionTitle("Folders to back up") }
            if (albums.isEmpty()) item {
                Text("No folders found", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val sorted = albums.sortedWith(compareByDescending<com.wellsey.glimpse.data.Album> { it.bucketId in settings.folders }.thenBy { it.name.lowercase() })
            items(sorted, key = { it.bucketId }) { album ->
                val checked = album.bucketId in settings.folders
                ListItem(
                    headlineContent = { Text(album.name) },
                    supportingContent = { Text("${album.count} · ${album.relativePath.trimEnd('/')}") },
                    leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                    modifier = Modifier.toggleable(checked, role = Role.Checkbox) { on ->
                        Backup.update(context) {
                            it.copy(folders = if (on) it.folders + album.bucketId else it.folders - album.bucketId)
                        }
                    },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(top = 8.dp))
                TextButton(
                    onClick = { Backup.forget(context); if (settings.enabled) Backup.runNow(context) },
                    modifier = Modifier.padding(8.dp),
                ) { Text("Check everything with the server again") }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun StatusCard(
    enabled: Boolean,
    running: Boolean,
    progressDone: Int,
    progressTotal: Int,
    current: String,
    backedUp: Int,
    total: Int,
    lastRun: Long,
    lastUploaded: Int,
    error: String?,
    onRun: () -> Unit,
    canRun: Boolean,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val allDone = total > 0 && backedUp >= total
                Icon(
                    when {
                        error != null && !running -> Icons.Outlined.ErrorOutline
                        allDone && !running -> Icons.Outlined.CloudDone
                        else -> Icons.Outlined.CloudUpload
                    },
                    null,
                    tint = if (error != null && !running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    when {
                        running -> "Backing up…"
                        !enabled -> "Backup is off"
                        total == 0 -> "Choose folders to back up"
                        allDone -> "Everything's backed up"
                        backedUp < 0 -> "Counting…"
                        else -> "${total - backedUp} waiting to back up"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(Modifier.height(10.dp))
            if (running && progressTotal > 0) {
                LinearProgressIndicator(
                    progress = { progressDone.toFloat() / progressTotal },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "$progressDone of $progressTotal" + if (current.isNotBlank()) " · $current" else "",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            } else if (total > 0 && backedUp >= 0) {
                LinearProgressIndicator(progress = { backedUp.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("$backedUp of $total on Immich", style = MaterialTheme.typography.bodySmall)
            }
            if (lastRun > 0 && !running) {
                Text(
                    "Last checked ${formatDateTime(lastRun)}" + if (lastUploaded > 0) " · $lastUploaded uploaded" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (error != null && !running) {
                Spacer(Modifier.height(4.dp))
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRun, enabled = canRun && !running, modifier = Modifier.fillMaxWidth()) {
                Text("Back up now")
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = primary.second) { Text(primary.first) }
                secondary?.let { (label, action) -> OutlinedButton(onClick = action) { Text(label) } }
            }
        }
    }
}

private fun ignoresBattery(c: Context): Boolean =
    c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

private fun canNotify(c: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun isColorOs(): Boolean =
    Build.MANUFACTURER.lowercase().let { it.contains("oppo") || it.contains("oneplus") || it.contains("realme") }

private fun requestBattery(c: Context) {
    runCatching {
        c.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
        )
    }.onFailure { openAppSettings(c) }
}

private fun openAppSettings(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    }
}
