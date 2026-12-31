package dev.ztnet.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.ztnet.mobile.R
import dev.ztnet.mobile.net.Link
import dev.ztnet.mobile.net.Member
import dev.ztnet.mobile.security.ControllerKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

inline fun <reified T : ViewModel> factoryOf(crossinline create: () -> T): ViewModelProvider.Factory =
    viewModelFactory { initializer { create() } }

// ---- Struttura delle schermate ----

/** Testata, contenuto e tasto in basso. `bottom` è lo spazio da lasciare in fondo agli elenchi. */
@Composable
fun ZtScreen(
    header: @Composable () -> Unit,
    floating: @Composable () -> Unit = {},
    snackbar: @Composable () -> Unit = {},
    content: @Composable (bottom: Dp) -> Unit,
) = Scaffold(topBar = header, floatingActionButton = floating, snackbarHost = snackbar) { p ->
    val dir = LocalLayoutDirection.current
    Box(
        Modifier
            .fillMaxSize()
            .padding(start = p.calculateStartPadding(dir), top = p.calculateTopPadding(), end = p.calculateEndPadding(dir)),
    ) { content(p.calculateBottomPadding()) }
}

@Composable
fun Header(content: @Composable ColumnScope.() -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
) {
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
fun TitleRow(
    title: String,
    onBack: () -> Unit,
    kind: ControllerKind? = null,
    subtitle: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, "Indietro", onBack)
    Column(Modifier.weight(1f)) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        subtitle?.invoke()
    }
    kind?.let { KindBadge(it) }
    actions()
}

/** Titolo tra due linee, come i divisori di ZTNET. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    HorizontalDivider(Modifier.weight(1f))
    Text(
        text,
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    HorizontalDivider(Modifier.weight(1f))
}

/** Scheda arrotondata con il bordo. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    border: BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    shape: Shape = MaterialTheme.shapes.medium,
    padding: PaddingValues = PaddingValues(16.dp),
    spacing: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) = CompositionLocalProvider(LocalContentColor provides contentColor) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color)
            .border(border, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Panel(modifier) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    content()
}

/** Sezione che si apre e si chiude toccando il titolo. */
@Composable
fun FoldingSection(title: String, startOpen: Boolean, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Panel(padding = PaddingValues(0.dp), spacing = 0.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Aperta" else "Chiusa" }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Icon(
                if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) {
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

/** Il pannello dal basso ha una finestra sua, che sceglierebbe le icone di sistema dal tema del telefono e non dell'app. */
@Composable
fun SheetBars() {
    val view = LocalView.current
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    LaunchedEffect(view, light) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}

// ---- Tasti e scelte ----

enum class Look { FILLED, OUTLINE, DANGER, DANGER_OUTLINE }

@Composable
fun ZtButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    look: Look = Look.FILLED,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
    height: Dp = 48.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val main = if (look == Look.DANGER || look == Look.DANGER_OUTLINE) scheme.error else scheme.primary
    val inner: @Composable RowScope.() -> Unit = {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        } else {
            if (icon != null) {
                Icon(icon, contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
            }
            // In maiuscolo come i tasti di ZTNET.
            Text(text.uppercase(Locale.ITALIAN), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
    }
    val padding = PaddingValues(horizontal = if (height < 48.dp) 14.dp else 20.dp, vertical = 8.dp)
    if (look == Look.OUTLINE || look == Look.DANGER_OUTLINE) {
        OutlinedButton(
            onClick, modifier.heightIn(min = height),
            enabled = enabled && !busy,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = main),
            border = BorderStroke(2.dp, if (enabled) main else scheme.outlineVariant),
            contentPadding = padding,
            content = inner,
        )
    } else {
        Button(
            onClick, modifier.heightIn(min = height),
            enabled = enabled && !busy,
            colors = ButtonDefaults.buttonColors(
                containerColor = main,
                contentColor = if (look == Look.DANGER) scheme.onError else scheme.onPrimary,
            ),
            contentPadding = padding,
            content = inner,
        )
    }
}

/** Tasto che resta sopra l'elenco, in basso a destra. */
@Composable
fun FloatingButton(text: String, icon: ImageVector, onClick: () -> Unit) = Surface(shape = CircleShape, shadowElevation = 6.dp) {
    ZtButton(text, onClick, icon = icon, height = 56.dp)
}

@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) = FilledIconButton(
    onClick,
    modifier.size(44.dp),
    colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ),
) { Icon(icon, contentDescription = label, Modifier.size(22.dp)) }

@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) = Row(
    modifier.background(zt.inset, CircleShape).padding(4.dp).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    options.forEachIndexed { i, label ->
        val on = i == selected
        Box(
            Modifier
                .weight(1f)
                .clip(CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                .selectable(on, role = Role.Tab) { onSelect(i) }
                .heightIn(min = 44.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun ChoicePill(text: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected, onClick,
    label = { Text(text, style = MaterialTheme.typography.labelMedium) },
    shape = CircleShape,
    colors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    ),
    border = null,
)

// ---- Etichette ----

@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surfaceVariant,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) = Text(
    text,
    modifier.background(background, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
    style = MaterialTheme.typography.labelMedium,
    color = color,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
fun IpPill(ip: String, modifier: Modifier = Modifier) =
    Pill(ip, modifier, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)

@Composable
fun TintPill(text: String, color: Color, modifier: Modifier = Modifier) = Pill(text, modifier, color.copy(alpha = 0.15f), color)

@Composable
fun PendingPill(count: Int) = TintPill("$count in attesa", zt.warn)

val ControllerKind.label: String get() = if (this == ControllerKind.CENTRAL) "ZeroTier Central" else "ZTNET"

/** Dice a colpo d'occhio che cosa c'è dall'altra parte: verde acqua ZTNET, ambra ZeroTier Central. */
@Composable
fun KindBadge(kind: ControllerKind, modifier: Modifier = Modifier) {
    val color = if (kind == ControllerKind.CENTRAL) zt.central else zt.ztnet
    Text(
        kind.label,
        modifier
            .background(color.copy(alpha = 0.13f), CircleShape)
            .border(1.dp, color.copy(alpha = 0.5f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
    )
}

/** Il logo dell'app. L'icona ha un margine per le maschere del launcher: qui si ingrandisce e si ritaglia. */
@Composable
fun Logo(size: Dp) = Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f))) {
    Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, Modifier.matchParentSize())
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.matchParentSize().scale(1.45f))
}

@Composable
fun InfoLine(label: String, value: String) = Row(
    Modifier.fillMaxWidth().heightIn(min = 32.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
}

@Composable
fun Mono(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.bodySmall,
    fontFamily = FontFamily.Monospace,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

// ---- Messaggi ----

@Composable
fun Message(text: String, action: String? = null, onAction: () -> Unit = {}, isError: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Panel(
        color = if (isError) scheme.errorContainer else scheme.primaryContainer,
        contentColor = if (isError) scheme.onErrorContainer else scheme.onPrimaryContainer,
        border = BorderStroke(1.dp, (if (isError) scheme.error else scheme.primary).copy(alpha = 0.5f)),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (action != null) ZtButton(action, onAction, look = if (isError) Look.DANGER else Look.FILLED, height = 44.dp)
    }
}

@Composable
fun EmptyHint(title: String, text: String) = Column(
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
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text)
            extra()
        }
    },
    confirmButton = {
        ZtButton(confirm, { onDismiss(); onConfirm() }, look = if (danger) Look.DANGER else Look.FILLED, enabled = enabled)
    },
    dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text("Annulla") } },
)

// ---- Stato dei membri ----

val Link.label: String
    get() = when (this) {
        Link.OFFLINE -> "Offline"
        Link.RELAYED -> "Online, via relay"
        Link.DIRECT_LAN -> "Online, diretto in LAN"
        Link.DIRECT_WAN -> "Online, diretto"
        Link.CONTROLLER -> "Controller"
        Link.ONLINE -> "Online"
    }

val Member.statusText: String
    get() = when {
        !authorized -> "In attesa"
        link.online -> link.label
        else -> "Offline, visto ${relativeTime(lastSeen)}"
    }

val Member.statusColor: Color
    @Composable @ReadOnlyComposable get() = when {
        !authorized || link == Link.RELAYED -> zt.warn
        link.online -> zt.ok
        else -> MaterialTheme.colorScheme.error
    }

/** Spunta piena se autorizzato, quadro vuoto se in attesa: si distingue anche senza guardare il colore. */
@Composable
fun MemberMark(authorized: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    if (authorized) {
        Box(Modifier.size(28.dp).background(zt.ok, shape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(20.dp), tint = zt.onOk)
        }
    } else {
        Box(Modifier.size(28.dp).border(2.dp, zt.warn, shape))
    }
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
