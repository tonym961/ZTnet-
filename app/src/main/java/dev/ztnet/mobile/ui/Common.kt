package dev.ztnet.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.ztnet.mobile.net.Link
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB547),
    onPrimary = Color(0xFF3A2500),
    primaryContainer = Color(0xFF4A3410),
    onPrimaryContainer = Color(0xFFFFDDAE),
    secondary = Color(0xFF7FD1C2),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF1E3F3A),
    onSecondaryContainer = Color(0xFFBDEFE4),
    background = Color(0xFF10151F),
    onBackground = Color(0xFFE4E8F0),
    surface = Color(0xFF10151F),
    onSurface = Color(0xFFE4E8F0),
    surfaceVariant = Color(0xFF253043),
    onSurfaceVariant = Color(0xFFB4BED0),
    surfaceContainerLow = Color(0xFF171E2B),
    surfaceContainer = Color(0xFF1B2331),
    surfaceContainerHigh = Color(0xFF222B3B),
    surfaceContainerHighest = Color(0xFF2A3446),
    outline = Color(0xFF76829A),
    outlineVariant = Color(0xFF333F54),
)

private val Light = lightColorScheme(
    primary = Color(0xFF8A5100),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDDB5),
    onPrimaryContainer = Color(0xFF2C1600),
    secondary = Color(0xFF1E6B5E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC5EDE4),
    onSecondaryContainer = Color(0xFF00201A),
    background = Color(0xFFF6F7FA),
    onBackground = Color(0xFF161C27),
    surface = Color(0xFFF6F7FA),
    onSurface = Color(0xFF161C27),
    surfaceVariant = Color(0xFFDFE4EE),
    onSurfaceVariant = Color(0xFF434D60),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEDF0F6),
    surfaceContainerHighest = Color(0xFFE4E8F1),
    outline = Color(0xFF737E93),
    outlineVariant = Color(0xFFCBD2DF),
)

@Composable
fun ZtTheme(dark: Boolean, content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    shapes = Shapes(medium = RoundedCornerShape(16.dp)),
    content = content,
)

inline fun <reified T : ViewModel> factoryOf(crossinline create: () -> T): ViewModelProvider.Factory =
    viewModelFactory { initializer { create() } }

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro") }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            Modifier.weight(0.4f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Mono(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.bodySmall,
    fontFamily = FontFamily.Monospace,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun Message(text: String, action: String? = null, onAction: () -> Unit = {}, isError: Boolean = false) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (action != null) Button(onAction) { Text(action) }
        }
    }
}

@Composable
fun EmptyHint(title: String, text: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    danger: Boolean = false,
    enabled: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                extra()
            }
        },
        confirmButton = {
            Button(
                onClick = { onDismiss(); onConfirm() },
                enabled = enabled,
                colors = if (danger) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } },
    )
}

val Link.label: String
    get() = when (this) {
        Link.OFFLINE -> "Offline"
        Link.RELAYED -> "Online, via relay"
        Link.DIRECT_LAN -> "Online, diretto in LAN"
        Link.DIRECT_WAN -> "Online, diretto"
        Link.CONTROLLER -> "Controller"
        Link.ONLINE -> "Online"
    }

@Composable
fun StatusDot(link: Link, authorized: Boolean = true) {
    // In attesa = anello vuoto: si distingue dal pieno anche senza guardare il colore.
    if (!authorized) {
        Box(Modifier.size(10.dp).border(2.dp, MaterialTheme.colorScheme.primary, CircleShape))
        return
    }
    val color = when {
        link == Link.OFFLINE -> MaterialTheme.colorScheme.outline
        link == Link.RELAYED -> Color(0xFFE0A33A)
        else -> Color(0xFF3FB984)
    }
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

/** In italiano come il resto dell'app, qualunque sia la lingua del telefono. */
fun relativeTime(iso: String?, now: Long = System.currentTimeMillis()): String {
    val at = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return "mai"
    if (at <= 0) return "mai"
    val minutes = (now - at) / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "adesso"
        minutes < 60 -> if (minutes == 1L) "un minuto fa" else "$minutes minuti fa"
        hours < 24 -> if (hours == 1L) "un'ora fa" else "$hours ore fa"
        days < 30 -> if (days == 1L) "ieri" else "$days giorni fa"
        else -> "il " + DATE.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
    }
}

private val DATE = DateTimeFormatter.ofPattern("d/M/yyyy")
