package dev.ztnet.mobile.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.AppLock
import dev.ztnet.mobile.BuildConfig
import dev.ztnet.mobile.R
import dev.ztnet.mobile.ThemeChoice
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.net.CentralClient
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.ZtnetClient
import dev.ztnet.mobile.net.userMessage
import dev.ztnet.mobile.security.Biometric
import dev.ztnet.mobile.security.BiometricState
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import dev.ztnet.mobile.security.MasterKey
import dev.ztnet.mobile.security.MasterKeyLostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun LockScreen(app: ZtApp, activity: FragmentActivity) {
    var error by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf(Biometric.state(activity)) }
    var asking by remember { mutableStateOf(false) }
    val firstRun = !app.vault.exists

    fun ask() {
        if (asking) return
        error = null
        val creating = !app.vault.exists
        val cipher = try {
            if (creating) MasterKey.createCipher() else MasterKey.unlockCipher(app.vault.wrapIv())
        } catch (_: MasterKeyLostException) {
            // Comportamento voluto: chi registra una nuova impronta non eredita l'accesso.
            app.vault.wipe()
            MasterKey.delete()
            error = "Le impronte o il volto registrati sul telefono sono cambiati. " +
                "Per sicurezza le sessioni salvate sono state cancellate: sblocca e accedi di nuovo ai controller."
            return
        } catch (e: Exception) {
            error = "Keystore non disponibile: ${e.message ?: e.javaClass.simpleName}"
            return
        }
        asking = true
        Biometric.authenticate(
            activity,
            cipher,
            title = if (creating) "Proteggi ZTnet!" else "Sblocca ZTnet!",
            subtitle = if (creating) "Collega l'app alla tua biometria" else "Accesso ai tuoi controller",
            onSuccess = {
                asking = false
                try {
                    if (creating) app.vault.create(it) else app.vault.unlock(it)
                } catch (e: Exception) {
                    error = "Archivio non leggibile: ${e.message ?: e.javaClass.simpleName}"
                }
            },
            onError = {
                asking = false
                error = it
            },
        )
    }

    // Al primo avvio si spiega prima cosa succede; poi il prompt parte da solo.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        state = Biometric.state(activity)
        if (!firstRun && state == BiometricState.READY && error == null) ask()
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // L'icona ha un margine per le maschere del launcher: qui si ingrandisce e si ritaglia.
        Box(Modifier.size(120.dp).clip(RoundedCornerShape(30.dp))) {
            Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, Modifier.matchParentSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.matchParentSize().scale(1.35f))
        }
        Spacer(Modifier.height(20.dp))
        Text(
            buildAnnotatedString {
                append("ZTnet")
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("!") }
            },
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        val text = when {
            state == BiometricState.UNAVAILABLE ->
                "Questo dispositivo non offre una biometria abbastanza sicura (classe 3): l'app non può proteggere le sessioni."
            state == BiometricState.NOT_ENROLLED ->
                "Per usare l'app registra prima un'impronta o il volto nelle impostazioni di Android."
            firstRun -> "Le sessioni dei controller saranno cifrate con una chiave che si apre solo con la tua biometria."
            else -> "Usa l'impronta o il volto per entrare."
        }
        Text(
            text,
            Modifier.widthIn(max = 420.dp),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        when (state) {
            BiometricState.READY -> Button(::ask, enabled = !asking) {
                Icon(Icons.Default.Fingerprint, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(if (firstRun) "Attiva la protezione" else "Sblocca")
            }
            BiometricState.NOT_ENROLLED -> Button({ activity.startActivity(Biometric.enrollIntent()) }) {
                Text("Apri impostazioni")
            }
            BiometricState.UNAVAILABLE -> Unit
        }
        error?.let {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.widthIn(max = 420.dp)) { Message(it, isError = true) }
        }
    }
}

@Composable
fun ControllersScreen(
    app: ZtApp,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onLogin: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val data by app.vault.data.collectAsStateWithLifecycle()
    val controllers = data?.controllers.orEmpty()
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<Controller?>(null) }

    LaunchedEffect(Unit) { app.updater.checkDaily() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Controller") },
                actions = {
                    IconButton(app.lock::lockNow) { Icon(Icons.Default.Lock, contentDescription = "Blocca ora") }
                    IconButton(onSettings) { Icon(Icons.Default.Settings, contentDescription = "Impostazioni") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("Aggiungi") },
                icon = { Icon(Icons.Default.Add, contentDescription = "Aggiungi") },
                onClick = onAdd,
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { UpdateBanner(app.updater) }
            if (controllers.isEmpty()) {
                item { EmptyHint("Nessun controller", "Aggiungi il primo: un controller ZTNET, con le tue credenziali e il codice 2FA, oppure il tuo account ZeroTier Central.") }
            }
            items(controllers, key = { it.id }) { c ->
                var menu by remember { mutableStateOf(false) }
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(c.id) },
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Mono(c.baseUrl.substringAfter("://"))
                            Text(
                                listOfNotNull(
                                    c.email.ifBlank { c.userName }.ifBlank { null },
                                    "amministratore".takeIf { c.isAdmin },
                                    "token API".takeIf { c.usesToken },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Altro per ${c.name}") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text(if (c.kind == ControllerKind.CENTRAL) "Cambia token" else "Cambia accesso") }, { menu = false; onLogin(c.id) })
                                DropdownMenuItem({ Text("Esci e rimuovi") }, { menu = false; removing = c })
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }

    removing?.let { c ->
        ConfirmDialog(
            title = "Rimuovere ${c.name}?",
            text = if (c.usesToken) {
                val where = if (c.kind == ControllerKind.CENTRAL) "my.zerotier.com" else "ZTNET"
                "Il token viene cancellato dal telefono, ma resta valido finché non lo elimini da $where. Le reti non vengono toccate."
            } else {
                "La sessione viene chiusa e il controller sparisce dall'app. Le reti su ZTNET non vengono toccate."
            },
            confirm = "Rimuovi",
            danger = true,
            onDismiss = { removing = null },
            onConfirm = { scope.launch { app.sessions.remove(c.id) } },
        )
    }
}

@Composable
fun LoginScreen(app: ZtApp, controllerId: String?, onBack: () -> Unit) {
    val existing = remember(controllerId) { controllerId?.let(app.sessions::controller) }
    var central by rememberSaveable { mutableStateOf(existing?.kind == ControllerKind.CENTRAL) }
    var ztnetToken by rememberSaveable { mutableStateOf(existing?.usesToken == true) }
    val byToken = central || ztnetToken
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var email by rememberSaveable { mutableStateOf(existing?.email.orEmpty()) }
    // Password, codice e token non finiscono nello stato salvato dal sistema.
    var token by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var askCode by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var movedTo by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val codeFocus = remember { FocusRequester() }

    // Durante l'invio i campi restano attivi (solo readOnly): disabilitarli sposterebbe il
    // focus sul tasto Indietro, che riceverebbe il rilascio di Invio da tastiera fisica.
    fun submit() {
        if (busy) return
        val base = if (central) CentralClient.WEB else ZtnetClient.normalizeUrl(url, BuildConfig.ALLOW_HTTP)
        val key = token.trim()
        error = when {
            base == null -> "Indirizzo non valido: serve un indirizzo https, per esempio https://ztnet.esempio.it"
            byToken -> "Incolla il token creato su ${if (central) "my.zerotier.com" else "ZTNET"}, senza spazi.".takeIf { !CentralClient.isToken(key) }
            email.isBlank() || password.isEmpty() -> "Inserisci email e password."
            askCode && code.length != 6 -> "Il codice 2FA ha 6 cifre."
            else -> null
        }
        if (error != null || base == null) return
        movedTo = null
        busy = true
        scope.launch {
            try {
                if (central) {
                    app.sessions.loginCentral(controllerId, name.trim(), key)
                } else if (ztnetToken) {
                    app.sessions.loginToken(controllerId, name.trim(), base, key)
                } else {
                    app.sessions.login(controllerId, name.trim(), base, email.trim(), password, code.takeIf { askCode })
                }
                password = ""
                token = ""
                onBack()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ZtException.SecondFactorRequired) {
                askCode = true
            } catch (e: Exception) {
                error = e.userMessage()
                if (e is ZtException.WrongSecondFactor) code = ""
                if (e is ZtException.Moved) movedTo = e.to
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(askCode) { if (askCode) codeFocus.requestFocus() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Nuovo controller" else "Accedi a ${existing.name}") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existing == null) {
                    Choice("ZTNET", "ZeroTier Central", central) { if (!busy) { central = it; error = null; movedTo = null } }
                }
                if (!central) {
                    OutlinedTextField(
                        url, { url = it },
                        Modifier.fillMaxWidth(),
                        enabled = existing == null,
                        readOnly = busy,
                        label = { Text("Indirizzo di ZTNET") },
                        placeholder = { Text("https://ztnet.esempio.it") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                    )
                }
                OutlinedTextField(
                    name, { name = it },
                    Modifier.fillMaxWidth(),
                    readOnly = busy,
                    label = { Text("Nome nell'app (facoltativo)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                if (!central) {
                    Choice("Email e password", "Token API", ztnetToken) { if (!busy) { ztnetToken = it; error = null; movedTo = null } }
                }
                if (byToken) {
                    SecretField("Token API", token, { token = it }, showPassword, { showPassword = it }, busy, ::submit)
                    Text(
                        if (central) {
                            "Per crearlo: my.zerotier.com, Account, API Access Tokens, Generate New Token. " +
                                "Vale per la versione Legacy, non per il nuovo Central."
                        } else {
                            "Per crearlo: nella pagina web di ZTNET, impostazioni dell'account, API Access Tokens. " +
                                "Scegli entrambi i tipi (Personal e Organization) e Never come scadenza: così non scade mai.\n\n" +
                                "Con il token ZTNET lascia gestire i membri di tutte le reti e la configurazione di quelle delle " +
                                "organizzazioni. Per la configurazione delle reti personali serve l'accesso con email e password."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedTextField(
                        email, { email = it },
                        Modifier.fillMaxWidth(),
                        readOnly = busy,
                        label = { Text("Email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                    )
                    SecretField("Password", password, { password = it }, showPassword, { showPassword = it }, busy, ::submit)
                }
                if (askCode && !byToken) {
                    OutlinedTextField(
                        code, { v -> code = v.filter(Char::isDigit).take(6); error = null },
                        Modifier.fillMaxWidth().focusRequester(codeFocus),
                        readOnly = busy,
                        label = { Text("Codice 2FA") },
                        supportingText = { Text("Le 6 cifre della tua app di autenticazione") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                    )
                }
                error?.let { Message(it, isError = true) }
                movedTo?.let { to ->
                    if (existing == null) TextButton({ url = to; movedTo = null; error = null }) { Text("Usa $to") }
                }
                Button(::submit, Modifier.fillMaxWidth(), enabled = !busy) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(if (byToken) "Collega" else if (askCode) "Verifica e accedi" else "Accedi")
                }
                Text(
                    if (central) {
                        "Il token dà accesso a tutto il tuo account ZeroTier. L'app lo conserva cifrato con la tua biometria."
                    } else if (ztnetToken) {
                        "Il token vale senza password né 2FA. L'app lo conserva cifrato con la tua biometria."
                    } else {
                        "Password e codice non vengono salvati. L'app conserva solo la sessione, cifrata con la tua biometria."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Scelta tra due voci; `second` dice se è selezionata la seconda. */
@Composable
private fun Choice(a: String, b: String, second: Boolean, onChange: (Boolean) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(a, b).forEachIndexed { i, label ->
            SegmentedButton(
                selected = second == (i == 1),
                onClick = { onChange(i == 1) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(label) }
        }
    }

@Composable
private fun SecretField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    visible: Boolean,
    onVisible: (Boolean) -> Unit,
    readOnly: Boolean,
    onDone: () -> Unit,
) = OutlinedTextField(
    value, onChange,
    Modifier.fillMaxWidth(),
    readOnly = readOnly,
    label = { Text(label) },
    singleLine = true,
    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
    trailingIcon = {
        IconButton({ onVisible(!visible) }) {
            Icon(
                if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                contentDescription = (if (visible) "Nascondi " else "Mostra ") + label.lowercase(),
            )
        }
    },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
)

@Composable
fun SettingsScreen(app: ZtApp, onBack: () -> Unit) {
    val timeout by app.lock.timeoutSeconds.collectAsStateWithLifecycle()
    val theme by app.theme.choice.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { TopAppBar(title = { Text("Impostazioni") }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Blocca quando l'app va in secondo piano") {
                AppLock.CHOICES.forEach { (seconds, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { app.lock.setTimeout(seconds) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = timeout == seconds, onClick = { app.lock.setTimeout(seconds) })
                        Text(label)
                    }
                }
                if (timeout == AppLock.NEVER) {
                    Text(
                        "L'impronta serve solo quando l'app riparte da zero: dopo un riavvio, un aggiornamento o se Android la chiude per liberare memoria. Per bloccarla subito c'è il lucchetto nell'elenco dei controller.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Section("Tema") {
                ThemeChoice.entries.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth().clickable { app.theme.set(choice) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = theme == choice, onClick = { app.theme.set(choice) })
                        Text(choice.label)
                    }
                }
            }
            UpdateSection(app.updater)
            Section("Informazioni") {
                Text(
                    "Client non ufficiale per ZTNET e ZeroTier Central. Non raccoglie dati: parla solo con i controller che aggiungi e con GitHub per gli aggiornamenti.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
