package dev.ztnet.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.AppLock
import dev.ztnet.mobile.BuildConfig
import dev.ztnet.mobile.ThemeChoice
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.net.CentralClient
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.ZtnetClient
import dev.ztnet.mobile.net.userMessage
import dev.ztnet.mobile.security.Biometric
import dev.ztnet.mobile.security.BiometricState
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
            app.watch.forget()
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
        Logo(120.dp)
        Spacer(Modifier.height(20.dp))
        Text("ZTnet!", style = MaterialTheme.typography.displaySmall, color = zt.ztnet)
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
            BiometricState.READY -> ZtButton(
                if (firstRun) "Attiva la protezione" else "Sblocca", ::ask,
                icon = Icons.Rounded.Fingerprint, enabled = !asking, height = 56.dp,
            )
            BiometricState.NOT_ENROLLED -> ZtButton("Apri impostazioni", { activity.startActivity(Biometric.enrollIntent()) }, height = 56.dp)
            BiometricState.UNAVAILABLE -> Unit
        }
        error?.let {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.widthIn(max = 420.dp)) { Message(it, isError = true) }
        }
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

    ZtScreen(header = { Header { TitleRow(if (existing == null) "Nuovo controller" else "Accedi a ${existing.name}", onBack, existing?.kind) } }) { bottom ->
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottom + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existing == null) {
                    Segmented(listOf("ZTNET", "ZeroTier Central"), if (central) 1 else 0, Modifier.fillMaxWidth()) {
                        if (!busy) { central = it == 1; error = null; movedTo = null }
                    }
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
                    Segmented(listOf("Email e password", "Token API"), if (ztnetToken) 1 else 0, Modifier.fillMaxWidth()) {
                        if (!busy) { ztnetToken = it == 1; error = null; movedTo = null }
                    }
                }
                if (byToken) {
                    SecretField("Token API", token, { token = it }, showPassword, { showPassword = it }, busy, ::submit)
                    Note(
                        if (central) {
                            "Per crearlo: my.zerotier.com, Account, API Access Tokens, Generate New Token. " +
                                "Vale per la versione Legacy, non per il nuovo Central."
                        } else {
                            "Per crearlo: nella pagina web di ZTNET, impostazioni dell'account, API Access Tokens. " +
                                "Scegli entrambi i tipi (Personal e Organization) e Never come scadenza: così non scade mai.\n\n" +
                                "Con il token ZTNET lascia gestire i membri di tutte le reti e la configurazione di quelle delle " +
                                "organizzazioni. Per la configurazione delle reti personali serve l'accesso con email e password."
                        },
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
                ZtButton(
                    if (byToken) "Collega" else if (askCode) "Verifica e accedi" else "Accedi",
                    ::submit, Modifier.fillMaxWidth(), busy = busy, height = 52.dp,
                )
                Note(
                    if (central) {
                        "Il token dà accesso a tutto il tuo account ZeroTier. L'app lo conserva cifrato con la tua biometria."
                    } else if (ztnetToken) {
                        "Il token vale senza password né 2FA. L'app lo conserva cifrato con la tua biometria."
                    } else {
                        "Password e codice non vengono salvati. L'app conserva solo la sessione, cifrata con la tua biometria."
                    },
                )
            }
        }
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
                if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                contentDescription = (if (visible) "Nascondi " else "Mostra ") + label.lowercase(),
            )
        }
    },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: ZtApp, onBack: () -> Unit) {
    val timeout by app.lock.timeoutSeconds.collectAsStateWithLifecycle()
    val theme by app.theme.choice.collectAsStateWithLifecycle()
    ZtScreen(header = { Header { TitleRow("Impostazioni", onBack) } }) { bottom ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottom + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Section("Blocca quando l'app va in secondo piano") {
                    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLock.CHOICES.forEach { (seconds, label) -> ChoicePill(label, timeout == seconds) { app.lock.setTimeout(seconds) } }
                    }
                    if (timeout == AppLock.NEVER) {
                        Note(
                            "L'impronta serve solo quando l'app riparte da zero: dopo un riavvio, un aggiornamento o se Android la chiude " +
                                "per liberare memoria. Per bloccarla subito c'è il lucchetto nell'elenco dei controller.",
                        )
                    }
                }
                Section("Tema") {
                    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeChoice.entries.forEach { choice -> ChoicePill(choice.label, theme == choice) { app.theme.set(choice) } }
                    }
                }
                WatchSection(app.watch)
                UpdateSection(app.updater)
                Section("Informazioni") {
                    Note(
                        "Client non ufficiale per ZTNET e ZeroTier Central. Non raccoglie dati: parla solo con i controller " +
                            "che aggiungi e con GitHub per gli aggiornamenti.",
                    )
                    Note("Carattere Inter, © The Inter Project Authors, licenza SIL Open Font 1.1.")
                }
            }
        }
    }
}
