package com.wellsey.glimpse.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ui.theme.GridStyle
import com.wellsey.glimpse.ui.theme.Look
import com.wellsey.glimpse.ui.theme.Palette
import com.wellsey.glimpse.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Appearance") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            AppearancePicker()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Theme, colour and grid style pickers with a live preview. Used in Settings and the setup guide. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppearancePicker(modifier: Modifier = Modifier) {
    val mode by Look.mode.collectAsStateWithLifecycle()
    val palette by Look.palette.collectAsStateWithLifecycle()
    val grid by Look.grid.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hasSuiteAccent = com.wellsey.glimpse.Suite.accent(context) != 0
    val hasWallpaper = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Column(modifier) {
        Preview(grid)
        Spacer(Modifier.height(20.dp))

        Label("Theme")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { Look.setMode(m) },
                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                ) { Text(m.label) }
            }
        }
        Text(
            when (mode) {
                ThemeMode.System -> "Follows your phone's light or dark setting"
                ThemeMode.Light -> "Always light"
                ThemeMode.Dark -> "Always dark"
                ThemeMode.Black -> "Dark with true black, easy on OLED screens and battery"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(20.dp))
        Label("Colour")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Palette.entries
                .filter { it != Palette.Wallpaper || hasWallpaper }
                .forEach { p -> Swatch(p, selected = palette == p) { Look.setPalette(p) } }
        }
        Text(
            when (palette) {
                Palette.Auto -> if (hasSuiteAccent) "Uses the colour you picked in Knock-Off" else "Matches your wallpaper"
                Palette.Wallpaper -> "Matches your wallpaper"
                else -> palette.label
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )

        Spacer(Modifier.height(20.dp))
        Label("Photo grid")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            GridStyle.entries.forEachIndexed { i, g ->
                SegmentedButton(
                    selected = grid == g,
                    onClick = { Look.setGrid(g) },
                    shape = SegmentedButtonDefaults.itemShape(i, GridStyle.entries.size),
                ) { Text(g.label) }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
private fun Swatch(p: Palette, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(56.dp)) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    when {
                        p.argb != null -> Modifier.background(Color(p.argb))
                        else -> Modifier.background(
                            Brush.sweepGradient(listOf(Color(0xFF7C4DFF), Color(0xFF00897B), Color(0xFFE07A1F), Color(0xFFD0407A), Color(0xFF7C4DFF)))
                        )
                    }
                )
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected -> Icon(Icons.Filled.Check, null, tint = Color.White)
                p == Palette.Auto -> Icon(Icons.Outlined.AutoAwesome, null, tint = Color.White)
                p == Palette.Wallpaper -> Icon(Icons.Outlined.Wallpaper, null, tint = Color.White)
            }
        }
        Text(
            p.label,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** A small mock of the Photos screen in the chosen look. */
@Composable
private fun Preview(grid: GridStyle) {
    val rounded = grid == GridStyle.Rounded
    val gap = if (rounded) 4.dp else 2.dp
    val corner = if (rounded) 8.dp else 0.dp
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.background,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("Photos", style = MaterialTheme.typography.titleMedium, color = cs.onBackground)
            Text("Today", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
            val shades = listOf(0.35f, 0.55f, 0.25f, 0.45f, 0.65f, 0.3f, 0.5f, 0.4f)
            for (row in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.padding(bottom = gap)) {
                    for (col in 0 until 4) {
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(corner))
                                .background(androidx.compose.ui.graphics.lerp(cs.surfaceVariant, cs.primary, shades[row * 4 + col]))
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    Box(Modifier.size(width = 44.dp, height = 22.dp).clip(RoundedCornerShape(11.dp)).background(cs.secondaryContainer))
                    repeat(3) { Box(Modifier.size(14.dp).clip(CircleShape).background(cs.onSurfaceVariant.copy(alpha = 0.5f))) }
                }
            }
        }
    }
}
