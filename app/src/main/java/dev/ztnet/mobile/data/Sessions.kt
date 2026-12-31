package dev.ztnet.mobile.data

import dev.ztnet.mobile.net.CentralClient
import dev.ztnet.mobile.net.ControllerClient
import dev.ztnet.mobile.net.Me
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.ZtnetApiClient
import dev.ztnet.mobile.net.ZtnetClient
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import dev.ztnet.mobile.security.Vault
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** L'app si è bloccata mentre una richiesta era in corso: non è un errore da mostrare. */
class LockedException : CancellationException("Bloccato")

/** Tiene un client per controller e salva nell'archivio cifrato i cookie che cambiano. */
class Sessions(private val vault: Vault, private val userAgent: String, private val centralApi: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    private val clients = HashMap<String, ControllerClient>()
    private val renewedAt = ConcurrentHashMap<String, Long>()

    fun controller(id: String): Controller? = vault.data.value?.controllers?.firstOrNull { it.id == id }

    @Synchronized
    fun client(id: String): ControllerClient = clients.getOrPut(id) {
        val c = controller(id) ?: throw LockedException()
        when {
            c.kind == ControllerKind.CENTRAL -> centralClient(c.token)
            c.usesToken -> apiClient(c.baseUrl, c.token)
            else -> ZtnetClient(c.baseUrl, c.cookies, http, userAgent) { fresh -> saveCookies(id, fresh) }
        }
    }

    // Con un token basta il nome dell'app: il modello del telefono serve solo all'elenco
    // dei dispositivi collegati di ZTNET, che riguarda le sessioni.
    private val shortAgent = userAgent.substringAfterLast(' ')

    private fun centralClient(token: String) = CentralClient(centralApi, token, http, shortAgent)

    private fun apiClient(baseUrl: String, token: String) = ZtnetApiClient(baseUrl, token, http, shortAgent)

    /**
     * Accede e salva il controller. La password e il codice restano solo in memoria
     * per la durata della chiamata.
     */
    suspend fun login(
        existingId: String?,
        name: String,
        baseUrl: String,
        email: String,
        password: String,
        totp: String?,
    ): String {
        val existing = existingId?.let(::controller)
        val client = ZtnetClient(
            baseUrl,
            existing?.takeIf { it.baseUrl == baseUrl }?.cookies.orEmpty(),
            http,
            userAgent,
        )
        client.signIn(email, password, totp)
        val me = client.me()
        setupProblem(me)?.let { problem ->
            runCatching { client.signOut() }
            throw ZtException.SetupRequired(problem)
        }
        val saved = Controller(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = name.ifBlank { baseUrl.toHttpUrl().host },
            baseUrl = baseUrl,
            email = email,
            cookies = client.cookieSnapshot(),
            userName = me.name,
            isAdmin = me.isAdmin,
        )
        return store(saved)
    }

    /** Controlla il token con ZeroTier Central e lo salva cifrato. */
    suspend fun loginCentral(existingId: String?, name: String, token: String): String {
        val existing = existingId?.let(::controller)
        val me = centralClient(token).me()
        return store(
            Controller(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.ifBlank { "ZeroTier Central" },
                baseUrl = CentralClient.WEB,
                email = me.email,
                userName = me.name,
                kind = ControllerKind.CENTRAL,
                token = token,
            ),
        )
    }

    /** Collega un controller ZTNET con un token API: non c'è una sessione che scade. */
    suspend fun loginToken(existingId: String?, name: String, baseUrl: String, token: String): String {
        val existing = existingId?.let(::controller)
        apiClient(baseUrl, token).me()
        val saved = store(
            Controller(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.ifBlank { baseUrl.toHttpUrl().host },
                baseUrl = baseUrl,
                // L'API non dice di chi è il token: se si sapeva già, si tiene.
                email = existing?.email.orEmpty(),
                userName = existing?.userName.orEmpty(),
                token = token,
            ),
        )
        // La sessione di prima non serve più: lasciarla aperta sul server sarebbe un accesso dimenticato.
        if (existing != null && existing.cookies.isNotEmpty()) {
            try {
                ZtnetClient(existing.baseUrl, existing.cookies, http, userAgent).signOut()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Il token è già salvato e funziona: la vecchia sessione scadrà da sola.
            }
        }
        return saved
    }

    private fun store(saved: Controller): String {
        val stored = vault.update { data ->
            if (data.controllers.none { it.id == saved.id }) {
                data.copy(controllers = data.controllers + saved)
            } else {
                data.copy(controllers = data.controllers.map { if (it.id == saved.id) saved else it })
            }
        }
        if (!stored) throw LockedException()
        synchronized(this) { clients.remove(saved.id) }
        return saved.id
    }

    /**
     * Tiene vive le sessioni di tutti i controller. ZTNET sposta in avanti la scadenza
     * solo quando la sessione si usa: senza questo, un controller che non si apre da un
     * mese chiederebbe di nuovo password e 2FA. Un controller spento non ferma gli altri.
     * Un token non ha una sessione da rinnovare.
     */
    suspend fun renewAll(now: Long = System.currentTimeMillis()) = coroutineScope {
        vault.data.value?.controllers.orEmpty()
            .filter { !it.usesToken && now - (renewedAt[it.id] ?: 0L) >= RENEW_EVERY_MS }
            .forEach { c ->
                launch {
                    try {
                        client(c.id).me()
                        renewedAt[c.id] = now
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Si riprova al prossimo sblocco; gli errori si vedono aprendo il controller.
                    }
                }
            }
    }

    /** Chiude la sessione sul server (se raggiungibile) e dimentica il controller. */
    suspend fun remove(id: String) {
        try {
            client(id).signOut()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Il server può essere spento: la rimozione dal telefono deve riuscire comunque.
        }
        vault.update { d -> d.copy(controllers = d.controllers.filterNot { it.id == id }) }
        synchronized(this) { clients.remove(id) }
    }

    @Synchronized
    fun clear() {
        clients.clear()
        http.dispatcher.cancelAll()
    }

    private fun saveCookies(id: String, fresh: Map<String, String>) {
        vault.update { d ->
            d.copy(controllers = d.controllers.map { if (it.id == id) it.copy(cookies = fresh) else it })
        }
    }

    private fun setupProblem(me: Me): String? = when {
        me.twoFactorSetupRequired ->
            "Questo controller richiede la verifica in due passaggi, ma il tuo account non l'ha ancora attivata. " +
                "Attivala dalla pagina web di ZTNET (Impostazioni account), poi accedi da qui."
        me.mustChangePassword ->
            "ZTNET chiede di cambiare la password. Fallo dalla pagina web, poi accedi da qui."
        else -> null
    }

    private companion object {
        const val RENEW_EVERY_MS = 12 * 60 * 60 * 1000L
    }
}
