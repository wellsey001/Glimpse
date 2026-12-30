package com.wellsey.glimpse.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.wellsey.glimpse.Opening
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onImmich: () -> Unit = {}, onBackup: () -> Unit = {}, onAppearance: () -> Unit = {}, onSmartFeatures: () -> Unit = {}) {
    val context = LocalContext.current
    var opening by remember { mutableStateOf(Opening.isOn(context)) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            val themeMode by com.wellsey.glimpse.ui.theme.Look.mode.collectAsStateWithLifecycle()
            val themePalette by com.wellsey.glimpse.ui.theme.Look.palette.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Appearance") },
                supportingContent = { Text("Theme ${themeMode.label} · Colour ${themePalette.label}") },
                modifier = Modifier.clickable(onClick = onAppearance),
            )
            ListItem(
                headlineContent = { Text("Smart features") },
                supportingContent = { Text("Categories, search by description, subject cutout, faces — on your phone") },
                modifier = Modifier.clickable(onClick = onSmartFeatures),
            )
            val immichAccount by com.wellsey.glimpse.data.immich.Immich.account.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Immich server") },
                supportingContent = {
                    Text(immichAccount?.let { "Connected to ${it.server.substringAfter("://")}" } ?: "Not connected")
                },
                modifier = Modifier.clickable(onClick = onImmich),
            )
            val backup by com.wellsey.glimpse.data.immich.Backup.settings.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Backup") },
                supportingContent = {
                    Text(if (backup.enabled) "On · ${backup.folders.size} folder${if (backup.folders.size == 1) "" else "s"}" else "Off")
                },
                modifier = Modifier.clickable(onClick = onBackup),
            )
            com.wellsey.glimpse.SeasonalSetting(androidx.compose.ui.Modifier.padding(horizontal = androidx.compose.ui.unit.Dp(16f), vertical = androidx.compose.ui.unit.Dp(8f)))
            ListItem(
                headlineContent = { Text("Opening animation") },
                supportingContent = { Text("Plays when you open Glimpse") },
                trailingContent = { Switch(checked = opening, onCheckedChange = null) },
                modifier = Modifier.toggleable(opening, role = Role.Switch) {
                    opening = it
                    Opening.setOn(context, it)
                },
            )
            ListItem(
                headlineContent = { Text("Version $version") },
                supportingContent = { Text("See what's new on GitHub") },
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/wellsey001/Glimpse/releases/latest")))
                    }
                },
            )
        }
    }
}
