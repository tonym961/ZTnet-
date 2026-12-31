package dev.ztnet.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.ztnet.mobile.data.indexOfFolded
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class Pull { NONE, SEARCH, REFRESH }

/**
 * Trascinando giù dalla cima di un elenco: poco apre la ricerca, di più aggiorna.
 * Con [onSearch] `null` (ricerca già aperta, o che non c'è) basta poco per aggiornare.
 */
@Composable
fun PullBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onSearch: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val near = with(LocalDensity.current) { 48.dp.toPx() }
    val far = with(LocalDensity.current) { 116.dp.toPx() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val refresh by rememberUpdatedState(onRefresh)
    val search by rememberUpdatedState(onSearch)
    var offset by remember { mutableFloatStateOf(0f) }
    val stage by remember(near, far) {
        derivedStateOf {
            when {
                offset >= far -> Pull.REFRESH
                offset < near -> Pull.NONE
                search == null -> Pull.REFRESH
                else -> Pull.SEARCH
            }
        }
    }
    LaunchedEffect(stage) { if (stage != Pull.NONE) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    val connection = remember(near, far) {
        object : NestedScrollConnection {
            private var closing: Job? = null

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Tornando su, prima si richiude lo spazio aperto e poi scorre l'elenco.
                if (source != NestedScrollSource.UserInput || available.y >= 0 || offset <= 0f) return Offset.Zero
                closing?.cancel()
                val used = (available.y * RESISTANCE).coerceAtLeast(-offset)
                offset += used
                return Offset(0f, used / RESISTANCE)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                closing?.cancel()
                offset = (offset + available.y * RESISTANCE).coerceAtMost(far * 1.25f)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offset <= 0f) return Velocity.Zero
                when (stage) {
                    Pull.SEARCH -> search?.invoke()
                    Pull.REFRESH -> refresh()
                    Pull.NONE -> Unit
                }
                closing = scope.launch {
                    animate(offset, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> offset = v.coerceAtLeast(0f) }
                }
                return Velocity(0f, available.y)
            }
        }
    }

    Box(modifier.fillMaxSize().clipToBounds().nestedScroll(connection)) {
        PullLabel(
            stage,
            Modifier.graphicsLayer {
                // Dove si può cercare lo dice già SearchHint: qui si aspetta la soglia.
                alpha = if (stage == Pull.NONE && search != null) 0f else (offset / near).coerceIn(0f, 1f)
                translationY = (offset - size.height) / 2
            },
        )
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = offset }, content = content)
        if (refreshing) {
            LinearProgressIndicator(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 28.dp, vertical = 3.dp).height(3.dp).clip(CircleShape),
            )
        }
    }
}

@Composable
private fun PullLabel(stage: Pull, modifier: Modifier) = Row(
    modifier.fillMaxWidth().height(32.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
) {
    val tint = if (stage == Pull.NONE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
    Icon(
        when (stage) {
            Pull.NONE -> Icons.Rounded.KeyboardArrowDown
            Pull.SEARCH -> Icons.Rounded.Search
            Pull.REFRESH -> Icons.Rounded.Refresh
        },
        contentDescription = null,
        Modifier.size(20.dp),
        tint = tint,
    )
    Text(
        when (stage) {
            Pull.NONE -> "Trascina giù per aggiornare"
            Pull.SEARCH -> "Lascia per cercare, continua per aggiornare"
            Pull.REFRESH -> "Lascia per aggiornare"
        },
        style = MaterialTheme.typography.labelMedium,
        color = tint,
    )
}

/** Ricorda il gesto in cima all'elenco. Si può anche toccare: il gesto non è per tutti. */
@Composable
fun SearchHint(onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
) {
    Icon(Icons.Rounded.Search, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Trascina giù per cercare", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Campo di ricerca nella testata. Il tasto Indietro lo chiude. */
@Composable
fun SearchField(query: String, placeholder: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // La tastiera si apre una volta sola, non a ogni ritorno sulla schermata.
    var focused by rememberSaveable { mutableStateOf(query.isNotEmpty()) }
    LaunchedEffect(Unit) {
        if (!focused) {
            focused = true
            focus.requestFocus()
        }
    }
    BackHandler(onBack = onClose)
    OutlinedTextField(
        query, onQuery,
        Modifier.fillMaxWidth().focusRequester(focus),
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            IconButton({ if (query.isEmpty()) onClose() else onQuery("") }) {
                Icon(Icons.Rounded.Close, contentDescription = if (query.isEmpty()) "Chiudi la ricerca" else "Cancella la ricerca")
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = zt.inset,
            unfocusedContainerColor = zt.inset,
            unfocusedBorderColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

/** Il testo con la parte trovata in evidenza. */
@Composable
fun highlighted(text: String, query: String) = buildAnnotatedString {
    val at = indexOfFolded(text, query)
    append(text)
    if (at >= 0) addStyle(SpanStyle(color = MaterialTheme.colorScheme.primary), at, at + query.trim().length)
}

private const val RESISTANCE = 0.5f
