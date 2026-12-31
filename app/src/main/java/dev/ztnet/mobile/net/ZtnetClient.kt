package dev.ztnet.mobile.net

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Errori che l'interfaccia deve distinguere. Il messaggio è già adatto all'utente. */
sealed class ZtException(message: String) : IOException(message) {
    class SecondFactorRequired : ZtException("Serve il codice di verifica in due passaggi.")
    class WrongSecondFactor : ZtException("Codice di verifica errato.")
    class WrongCredentials : ZtException("Email o password errati.")
    class TooManyAttempts : ZtException("Troppi tentativi. Aspetta un minuto e riprova.")
    class AccountExpired : ZtException("Account scaduto o disattivato.")
    class SessionExpired : ZtException("Sessione scaduta: accedi di nuovo.")
    class TokenRejected(where: String = "su my.zerotier.com") : ZtException("Token non valido o revocato. Creane uno nuovo $where.")
    class SetupRequired(message: String) : ZtException(message)
    class Moved(val to: String) : ZtException("Il controller risponde a un altro indirizzo: $to")
    class WrongOrigin : ZtException("Il controller accetta accessi solo dal suo indirizzo ufficiale (NEXTAUTH_URL). Usa quello.")
    class NotZtnet(detail: String) : ZtException("Questo indirizzo non risponde come ZTNET ($detail).")
    class Server(message: String) : ZtException(message)
}

/** L'accesso salvato non vale più: serve rifarlo. */
val Throwable.needsLogin: Boolean get() = this is ZtException.SessionExpired || this is ZtException.TokenRejected

fun Throwable.userMessage(): String = when (this) {
    is ZtException -> message.orEmpty()
    is UnknownHostException -> "Indirizzo non trovato. Controlla il nome o la connessione."
    is ConnectException -> "Connessione rifiutata o rete non raggiungibile."
    is SocketTimeoutException -> "Il controller non risponde (tempo scaduto)."
    is SSLException -> "Certificato HTTPS non valido o non attendibile."
    is IOException -> "Errore di rete: ${message ?: javaClass.simpleName}"
    else -> message ?: javaClass.simpleName
}

/**
 * Client di un singolo controller ZTNET.
 *
 * Usa le stesse chiamate dell'interfaccia web (Better Auth per l'accesso, tRPC per il
 * resto), quindi valgono il 2FA e i permessi configurati sul server e si può fare tutto.
 * Per entrare con un token API, che non scade ma fa di meno, c'è [ZtnetApiClient].
 */
class ZtnetClient(
    baseUrl: String,
    initialCookies: Map<String, String>,
    http: OkHttpClient,
    private val userAgent: String,
    private val onCookies: (Map<String, String>) -> Unit = {},
) : ControllerClient {
    private val base: HttpUrl = baseUrl.toHttpUrl()
    private val origin = originOf(base)
    // I redirect non si seguono: porterebbero sessione e password a un altro indirizzo.
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val cookies = LinkedHashMap(initialCookies)
    private val json = Json { ignoreUnknownKeys = true }

    fun cookieSnapshot(): Map<String, String> = synchronized(cookies) { cookies.toMap() }

    // ---- Accesso ----

    suspend fun signIn(email: String, password: String, totp: String?) {
        // La sessione vecchia non deve accompagnare un nuovo accesso; il cookie del
        // dispositivo invece resta, così ZTNET non lo segnala ogni volta come nuovo.
        synchronized(cookies) { cookies.keys.removeAll { it.endsWith(SESSION_COOKIE) } }
        val body = buildJsonObject {
            put("email", email)
            put("password", password)
            put("rememberMe", true)
        }
        val reply = send(
            request("api/auth/sign-in/email").post(body.toString().toRequestBody(JSON)).apply {
                if (!totp.isNullOrBlank()) header("x-totp-code", totp)
            }.build(),
        )
        if (reply.code == 200) {
            if (synchronized(cookies) { cookies.keys.none { it.endsWith(SESSION_COOKIE) } }) {
                throw ZtException.NotZtnet("nessuna sessione ricevuta")
            }
            return
        }
        throw signInError(reply)
    }

    private fun signInError(reply: Reply): ZtException {
        val o = reply.json().obj()
        val message = o.str("message").orEmpty()
        val code = o.str("code").orEmpty()
        return when {
            message == "second-factor-required" -> ZtException.SecondFactorRequired()
            message == "incorrect-two-factor-code" -> ZtException.WrongSecondFactor()
            message == "account-expired" || code == "account-expired" -> ZtException.AccountExpired()
            code == "INVALID_ORIGIN" || message.contains("invalid origin", ignoreCase = true) -> ZtException.WrongOrigin()
            reply.code == 429 -> ZtException.TooManyAttempts()
            reply.code == 401 -> ZtException.WrongCredentials()
            o.isEmpty() -> ZtException.NotZtnet("HTTP ${reply.code}")
            else -> ZtException.Server(message.ifBlank { "Accesso rifiutato (HTTP ${reply.code})." })
        }
    }

    override suspend fun signOut() {
        send(request("api/auth/sign-out").post("{}".toRequestBody(JSON)).build())
    }

    override suspend fun me(): Me = Me.from(query("auth.me").obj())

    // ---- Lettura ----

    override suspend fun organizations(): List<Org> = query("org.getOrgIdbyUserid").arr().map { it.obj() }
        .mapNotNull { o -> o.str("id")?.let { Org(it, o.str("orgName").orEmpty()) } }

    override suspend fun personalNetworks(): List<NetworkSummary> =
        query("network.getUserNetworks", buildJsonObject { put("central", false) }).arr()
            .map { it.obj() }
            .filter { it.str("organizationId") == null }
            .map { NetworkSummary.from(it, null) }

    override suspend fun organizationNetworks(org: Org): List<NetworkSummary> =
        query("org.getOrgById", buildJsonObject { put("organizationId", org.id) }).obj()["networks"].arr()
            .map { NetworkSummary.from(it.obj(), org) }

    override suspend fun network(nwid: String): NetworkDetail =
        NetworkDetail.from(query("network.getNetworkById", buildJsonObject { put("nwid", nwid) }).obj())

    override suspend fun members(nwid: String): List<Member> =
        query(
            "network.getNetworkMembers",
            buildJsonObject {
                put("nwid", nwid)
                put("page", 0)
                put("pageSize", 5000)
            },
        ).obj()["members"].arr().map { Member.from(it.obj()) }

    // ---- Reti ----

    override suspend fun createNetwork(org: Org?, name: String) {
        if (org != null) {
            mutate("org.createOrgNetwork", buildJsonObject {
                put("organizationId", org.id)
                put("orgName", org.name)
                if (name.isNotBlank()) put("networkName", name)
            })
        } else {
            // Per le reti personali ZTNET sceglie un nome casuale: si rinomina subito dopo.
            val created = mutate("network.createNetwork", buildJsonObject { put("central", false) }).obj()
            val nwid = created.str("nwid") ?: created.str("id")
            if (name.isNotBlank() && nwid != null) updateNetwork("networkName", nwid, null) { put("name", name) }
        }
    }

    override suspend fun deleteNetwork(n: NetworkDetail) {
        mutate("network.deleteNetwork", networkInput(n.nwid, n.organizationId))
    }

    override suspend fun setName(n: NetworkDetail, name: String) =
        updateNetwork("networkName", n.nwid, n.organizationId) { put("name", name) }

    override suspend fun setDescription(n: NetworkDetail, text: String) =
        updateNetwork("networkDescription", n.nwid, n.organizationId) { put("description", text) }

    override suspend fun setPrivate(n: NetworkDetail, private: Boolean) =
        updateNetwork("privatePublicNetwork", n.nwid, n.organizationId) { put("private", private) }

    override suspend fun setAutoAssignV4(n: NetworkDetail, on: Boolean) =
        updateNetwork("enableIpv4AutoAssign", n.nwid, n.organizationId) {
            putJsonObject("v4AssignMode") { put("zt", on) }
        }

    override suspend fun setRoutes(n: NetworkDetail, routes: List<Route>) =
        updateNetwork("managedRoutes", n.nwid, n.organizationId) {
            put("routes", buildJsonArray {
                routes.forEach { r ->
                    add(buildJsonObject {
                        put("target", r.target)
                        put("via", r.via)
                    })
                }
            })
        }

    override suspend fun setPools(n: NetworkDetail, pools: List<IpPool>) =
        updateNetwork("advancedIpAssignment", n.nwid, n.organizationId) {
            put("ipAssignmentPools", buildJsonArray {
                pools.forEach { p ->
                    add(buildJsonObject {
                        put("ipRangeStart", p.start)
                        put("ipRangeEnd", p.end)
                    })
                }
            })
        }

    override suspend fun setDns(n: NetworkDetail, domain: String, servers: List<String>) =
        updateNetwork("dns", n.nwid, n.organizationId) {
            if (domain.isBlank()) {
                put("clearDns", true)
            } else {
                putJsonObject("dns") {
                    put("domain", domain)
                    putJsonArray("servers") { servers.forEach { add(it) } }
                }
            }
        }

    // ---- Membri ----

    override suspend fun setAuthorized(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("authorized", on) }

    override suspend fun renameMember(n: NetworkDetail, memberId: String, name: String) =
        updateMember(n, memberId) { put("name", name) }

    override suspend fun setMemberIps(n: NetworkDetail, memberId: String, ips: List<String>) =
        updateMember(n, memberId) { putJsonArray("ipAssignments") { ips.forEach { add(it) } } }

    override suspend fun setActiveBridge(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("activeBridge", on) }

    override suspend fun setNoAutoAssign(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("noAutoAssignIps", on) }

    override suspend fun setMemberDescription(n: NetworkDetail, memberId: String, text: String) =
        updateMemberRow(n, memberId) { put("description", text) }

    override suspend fun stashMember(n: NetworkDetail, memberId: String) {
        mutate("networkMember.stash", buildJsonObject {
            put("nwid", n.nwid)
            put("id", memberId)
            n.organizationId?.let { put("organizationId", it) }
        })
    }

    override suspend fun restoreMember(n: NetworkDetail, memberId: String) =
        updateMemberRow(n, memberId) { put("deleted", false) }

    override suspend fun addMember(n: NetworkDetail, memberId: String) {
        mutate("networkMember.create", memberRowInput(n, memberId))
    }

    // ---- Interni ----

    private fun networkInput(nwid: String, orgId: String?, params: (JsonObjectBuilder.() -> Unit)? = null) =
        buildJsonObject {
            put("nwid", nwid)
            put("central", false)
            orgId?.let { put("organizationId", it) }
            params?.let { putJsonObject("updateParams", it) }
        }

    private suspend fun updateNetwork(proc: String, nwid: String, orgId: String?, params: JsonObjectBuilder.() -> Unit) {
        mutate("network.$proc", networkInput(nwid, orgId, params))
    }

    private suspend fun updateMember(n: NetworkDetail, memberId: String, params: JsonObjectBuilder.() -> Unit) {
        val input = networkInput(n.nwid, n.organizationId, params)
        mutate("networkMember.Update", JsonObject(input + ("memberId" to JsonPrimitive(memberId))))
    }

    private fun memberRowInput(n: NetworkDetail, memberId: String, params: (JsonObjectBuilder.() -> Unit)? = null) =
        JsonObject(networkInput(n.nwid, n.organizationId, params) + ("id" to JsonPrimitive(memberId)))

    private suspend fun updateMemberRow(n: NetworkDetail, memberId: String, params: JsonObjectBuilder.() -> Unit) {
        mutate("networkMember.UpdateDatabaseOnly", memberRowInput(n, memberId, params))
    }

    private suspend fun query(path: String, input: JsonObject? = null): JsonElement {
        val url = base.newBuilder().addPathSegments("api/trpc/$path").apply {
            if (input != null) addQueryParameter("input", wrap(input))
        }.build()
        return unwrap(send(headers(Request.Builder().url(url)).get().build()))
    }

    private suspend fun mutate(path: String, input: JsonObject): JsonElement =
        unwrap(send(request("api/trpc/$path").post(wrap(input).toRequestBody(JSON)).build()))

    /** Busta superjson: i nostri valori sono JSON semplice, quindi basta `json`. */
    private fun wrap(input: JsonObject) = buildJsonObject { put("json", input) }.toString()

    private fun unwrap(reply: Reply): JsonElement {
        val root = reply.json() as? JsonObject ?: throw ZtException.NotZtnet("HTTP ${reply.code}")
        val error = root["error"] as? JsonObject
        if (error != null) throw trpcError((error["json"] ?: error).obj())
        val data = root["result"].obj()["data"] ?: throw ZtException.NotZtnet("HTTP ${reply.code}")
        return data.obj()["json"] ?: JsonNull
    }

    private fun trpcError(e: JsonObject): ZtException {
        val message = e.str("message").orEmpty()
        val data = e["data"].obj()
        // Senza sessione tRPC usa il codice anche come messaggio; un ruolo
        // insufficiente porta invece una spiegazione, che va mostrata.
        if (data.str("code") == "UNAUTHORIZED" && message == "UNAUTHORIZED") return ZtException.SessionExpired()
        val fields = data["zodError"].obj()["fieldErrors"].obj().values
            .flatMap { (it as? JsonArray).orEmpty() }
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        return ZtException.Server(
            fields.firstOrNull() ?: message.ifBlank { "Errore del controller (${data.str("code") ?: "sconosciuto"})." },
        )
    }

    private fun request(path: String) =
        headers(Request.Builder().url(base.newBuilder().addPathSegments(path).build()))

    private fun headers(b: Request.Builder): Request.Builder = b.apply {
        header("Accept", "application/json")
        // Better Auth accetta l'accesso solo se Origin coincide con NEXTAUTH_URL.
        header("Origin", origin)
        header("User-Agent", userAgent)
        val line = synchronized(cookies) { cookies.entries.joinToString("; ") { "${it.key}=${it.value}" } }
        if (line.isNotEmpty()) header("Cookie", line)
    }

    private inner class Reply(val code: Int, val body: String) {
        fun json(): JsonElement? = runCatching { json.parseToJsonElement(body) }.getOrNull()
    }

    private suspend fun send(request: Request): Reply = runInterruptible(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (response.isRedirect) {
                val to = response.header("Location")?.let { request.url.resolve(it) }
                if (to != null && originOf(to) != origin) throw ZtException.Moved(originOf(to))
                throw ZtException.NotZtnet("reindirizzamento inatteso, forse un accesso SSO davanti a ZTNET")
            }
            storeCookies(request.url, response.headers.let { Cookie.parseAll(request.url, it) })
            Reply(response.code, response.body?.string().orEmpty())
        }
    }

    private fun storeCookies(url: HttpUrl, received: List<Cookie>) {
        if (received.isEmpty()) return
        val now = System.currentTimeMillis()
        val changed = synchronized(cookies) {
            val before = cookies.toMap()
            received.filter { it.matches(url) || it.path == "/" }.forEach {
                if (it.expiresAt <= now || it.value.isEmpty()) cookies.remove(it.name) else cookies[it.name] = it.value
            }
            cookies.toMap().takeIf { it != before }
        }
        changed?.let(onCookies)
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        const val SESSION_COOKIE = "better-auth.session_token"

        fun originOf(url: HttpUrl): String {
            val host = if (url.host.contains(':')) "[${url.host}]" else url.host
            val port = if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":${url.port}"
            return "${url.scheme}://$host$port"
        }

        /** Porta quello che scrive l'utente a `https://host[:porta]`; null se non valido. */
        fun normalizeUrl(input: String, allowHttp: Boolean): String? {
            val text = input.trim()
            if (text.isEmpty()) return null
            val withScheme = if (text.contains("://")) text else "https://$text"
            val url = runCatching { withScheme.toHttpUrl() }.getOrNull() ?: return null
            if (!url.isHttps && !allowHttp) return null
            return originOf(url)
        }
    }
}
