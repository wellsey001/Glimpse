package com.wellsey.glimpse.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.R
import com.wellsey.glimpse.data.immich.Immich
import com.wellsey.glimpse.ui.immich.ImmichConnectForm

object Onboarding {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun isDone(c: Context) = prefs(c).getBoolean("onboarded", false)
    fun setDone(c: Context) = prefs(c).edit().putBoolean("onboarded", true).apply()
}

private const val STEPS = 5

/**
 * First-run guide: what Glimpse does, photo access, connecting Immich (optional), done.
 * [access] is the current photo permission; [onRequestAccess] shows the system prompt.
 */
@Composable
fun OnboardingScreen(
    access: Access,
    onRequestAccess: () -> Unit,
    onFinish: () -> Unit,
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = step > 0) { step-- }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        // Header: back arrow and progress dots
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
        ) {
            if (step > 0) {
                IconButton(onClick = { step-- }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until STEPS) {
                    Box(
                        Modifier
                            .size(width = if (i == step) 22.dp else 8.dp, height = 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (i <= step) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
        }

        AnimatedContent(
            targetState = step,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "onboarding",
            modifier = Modifier.weight(1f),
        ) { s ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
            ) {
                when (s) {
                    0 -> Welcome()
                    1 -> PhotosStep(access, onRequestAccess)
                    2 -> ImmichStep(onConnected = { step = 3 })
                    3 -> LookStep()
                    else -> DoneStep()
                }
            }
        }

        // Footer buttons
        val connected by Immich.account.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxWidth().padding(24.dp)) {
            when (step) {
                0 -> Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Get started") }
                1 -> if (access == Access.None) {
                    Button(onClick = onRequestAccess, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Allow access") }
                    TextButton(onClick = { step = 2 }, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
                } else {
                    Button(onClick = { step = 2 }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Continue") }
                }
                2 -> if (connected != null) {
                    Button(onClick = { step = 3 }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Continue") }
                } else {
                    TextButton(onClick = { step = 3 }, modifier = Modifier.fillMaxWidth()) { Text("Skip for now") }
                }
                3 -> Button(onClick = { step = 4 }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Continue") }
                else -> Button(onClick = onFinish, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Open Glimpse") }
            }
        }
    }
}

@Composable
private fun Welcome() {
    Spacer(Modifier.height(24.dp))
    Box(
        Modifier.size(112.dp).clip(RoundedCornerShape(30.dp)).background(Color(0xFF1B0E33)),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
    }
    Spacer(Modifier.height(24.dp))
    Text("Welcome to Glimpse", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    Text(
        "A fast, private gallery for the photos on your phone and on your Immich server.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(28.dp))
    Feature(Icons.Outlined.PhotoLibrary, "Your phone's photos", "Browse, edit, tidy up and hide folders — nothing leaves your phone.")
    Feature(Icons.Outlined.Cloud, "Your Immich library", "See everything already backed up, in its own tab.")
    Feature(Icons.Outlined.Place, "Places and search", "A map of where photos were taken, and quick search by name or date.")
}

@Composable
private fun PhotosStep(access: Access, onRequestAccess: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    StepTitle(Icons.Outlined.PhotoLibrary, "Photos and videos", "Glimpse needs permission to show the photos and videos on your phone.")
    Spacer(Modifier.height(20.dp))
    Feature(Icons.Outlined.Videocam, "Photos and videos", "To show your gallery. Choose \"Allow all\" so nothing is missed.")
    Feature(Icons.Outlined.Place, "Photo locations", "Reads the location saved in photos, for the map and photo info.")
    Spacer(Modifier.height(12.dp))
    when (access) {
        Access.Full -> Status("Access allowed", ok = true)
        Access.Partial -> Status("Glimpse can only see the photos you picked. Tap \"Continue\", or allow all from the Photos tab later.", ok = false, action = "Allow all" to onRequestAccess)
        Access.None -> Unit
    }
}

@Composable
private fun ImmichStep(onConnected: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    StepTitle(Icons.Outlined.Cloud, "Connect to Immich", "Optional. You can do this later from Settings.")
    Spacer(Modifier.height(20.dp))
    ImmichConnectForm(onConnected = onConnected)
}

@Composable
private fun LookStep() {
    Spacer(Modifier.height(24.dp))
    StepTitle(Icons.Outlined.Palette, "Make it yours", "Pick a theme and colour. You can change these any time in Settings → Appearance.")
    Spacer(Modifier.height(20.dp))
    AppearancePicker()
}

@Composable
private fun DoneStep() {
    Spacer(Modifier.height(48.dp))
    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(72.dp))
    Spacer(Modifier.height(20.dp))
    Text("You're all set", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    val connected = Immich.isConnected
    Text(
        if (connected) "Your phone's photos are in the Photos tab, and your Immich library is in the Immich tab."
        else "Your phone's photos are in the Photos tab. Connect Immich any time from Settings or the Immich tab.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StepTitle(icon: ImageVector, title: String, body: String) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
    Spacer(Modifier.height(16.dp))
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Status(text: String, ok: Boolean, action: Pair<String, () -> Unit>? = null) {
    Surface(
        color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ok) {
                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
            action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
        }
    }
}
