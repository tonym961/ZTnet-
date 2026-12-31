package dev.ztnet.mobile.net

import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client di ZeroTier Central Legacy (my.zerotier.com), API v1 con token dell'account.
 *
 * Le modifiche sono parziali: si manda solo il campo che cambia, il resto resta com'è.
 */
class CentralClient(
    apiUrl: String,
    private val token: String,
    http: OkHttpClient,
    private val userAgent: String,
) : ControllerClient {
    private val base = apiUrl.toHttpUrl()
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var userId: String? = null

    /** Con un token sbagliato `/status` risponde comunque 200, ma senza utente. */
    override suspend fun me(): Me {
        val user = call("GET", "status").obj()["user"].obj()
        userId = user.str("id")?.ifBlank { null } ?: throw ZtException.TokenRejected()
        return Me(
            name = user.str("displayName").orEmpty(),
            email = user.str("email").orEmpty(),
            isAdmin = false,
            twoFactorEnabled = false,
            twoFactorSetupRequired = false,
            mustChangePassword = false,
        )
    }

    /** Il token non ha una sessione da chiudere: si elimina dalla pagina web dell'account. */
    override suspend fun signOut() = Unit

    // ---- Lettura ----

    /** L'elenco delle reti comprende già quelle condivise dall'organizzazione. */
    override suspend fun organizations(): List<Org> = emptyList()

    override suspend fun organizationNetworks(org: Org): List<NetworkSummary> = emptyList()

    override suspend fun personalNetworks(): List<NetworkSummary> = call("GET", "network").arr().map { item ->
        val o = item.obj()
        NetworkSummary(
            nwid = o.str("id").orEmpty(),
            name = o["config"].obj().str("name").orEmpty(),
            description = o.str("description").orEmpty(),
            authorized = o.int("authorizedMemberCount") ?: 0,
            total = o.int("totalMemberCount") ?: 0,
            org = null,
            subnet = subnetFrom(o["config"].obj()),
        )
    }

    override suspend fun network(nwid: String): NetworkDetail {
        if (userId == null) me()
        val o = call("GET", "network/$nwid").obj()
        val config = o["config"].obj()
        val dns = config["dns"].obj()
        // Una rete condivisa può dare solo alcuni permessi. Se non sono indicati decide il server.
        val mine = o["permissions"].obj()[userId.orEmpty()].obj().takeIf { o.str("ownerId") != userId } ?: JsonObject(emptyMap())
        return NetworkDetail(
            nwid = o.str("id") ?: nwid,
            name = config.str("name").orEmpty(),
            description = o.str("description").orEmpty(),
            organizationId = null,
            isPrivate = config.bool("private"),
            autoAssignV4 = config["v4AssignMode"].obj().bool("zt"),
            routes = routesFrom(config),
            pools = poolsFrom(config),
            dnsDomain = dns.str("domain").orEmpty(),
            dnsServers = dns.strings("servers"),
            mtu = config.int("mtu"),
            memberCount = o.int("totalMemberCount") ?: 0,
            authorizedCount = o.int("authorizedMemberCount") ?: 0,
            memberLimit = null,
            removedMembers = emptyList(),
            canConfigure = mine.allowed("m"),
            canManage = mine.allowed("m"),
            canAuthorize = mine.allowed("a"),
        )
    }

    override suspend fun members(nwid: String): List<Member> =
        call("GET", "network/$nwid/member").arr().map { member(it.obj()) }

    private fun member(o: JsonObject): Member {
        val config = o["config"].obj()
        val seen = o.long("lastSeen")?.takeIf { it > 0 } ?: o.long("lastOnline")?.takeIf { it > 0 }
        // Si confronta con l'orologio del server, non con quello del telefono.
        val clock = o.long("clock")?.takeIf { it > 0 } ?: System.currentTimeMillis()
        val major = config.int("vMajor") ?: -1
        return Member(
            id = o.str("nodeId") ?: config.str("id").orEmpty(),
            name = o.str("name").orEmpty(),
            description = o.str("description").orEmpty(),
            authorized = config.bool("authorized"),
            ips = config.strings("ipAssignments"),
            link = if (seen != null && clock - seen < ONLINE_WINDOW_MS) Link.ONLINE else Link.OFFLINE,
            physicalAddress = o.str("physicalAddress").orEmpty(),
            lastSeen = seen?.let(::iso),
            created = config.long("creationTime")?.let(::iso),
            version = o.str("clientVersion")?.takeIf { it.isNotBlank() && !it.startsWith("-") }
                ?: if (major < 0) "" else "$major.${config.int("vMinor") ?: 0}.${config.int("vRev") ?: 0}",
            activeBridge = config.bool("activeBridge"),
            noAutoAssignIps = config.bool("noAutoAssignIps"),
            removed = o.bool("hidden"),
        )
    }

    // ---- Reti ----

    override suspend fun createNetwork(org: Org?, name: String) {
        // Central non assegna da solo rotta e indirizzi: se ne sceglie una /24 che l'account non usa già.
        val used = call("GET", "network").arr().flatMap { routesFrom(it.obj()["config"].obj()) }.map { it.target }.toSet()
        val prefix = generateSequence { "10.${Random.nextInt(1, 255)}.${Random.nextInt(0, 255)}" }.first { "$it.0/24" !in used }
        call("POST", "network", config {
            if (name.isNotBlank()) put("name", name)
            put("private", true)
            putJsonObject("v4AssignMode") { put("zt", true) }
            putRoutes(listOf(Route(null, "$prefix.0/24", null, "")))
            putPools(listOf(IpPool("$prefix.1", "$prefix.254")))
        })
    }

    override suspend fun deleteNetwork(n: NetworkDetail) {
        call("DELETE", "network/${n.nwid}")
    }

    override suspend fun setName(n: NetworkDetail, name: String) = updateNetwork(n, config { put("name", name) })

    override suspend fun setDescription(n: NetworkDetail, text: String) =
        updateNetwork(n, buildJsonObject { put("description", text) })

    override suspend fun setPrivate(n: NetworkDetail, private: Boolean) =
        updateNetwork(n, config { put("private", private) })

    override suspend fun setAutoAssignV4(n: NetworkDetail, on: Boolean) =
        updateNetwork(n, config { putJsonObject("v4AssignMode") { put("zt", on) } })

    override suspend fun setRoutes(n: NetworkDetail, routes: List<Route>) = updateNetwork(n, config { putRoutes(routes) })

    override suspend fun setPools(n: NetworkDetail, pools: List<IpPool>) = updateNetwork(n, config { putPools(pools) })

    override suspend fun setDns(n: NetworkDetail, domain: String, servers: List<String>) = updateNetwork(n, config {
        putJsonObject("dns") {
            put("domain", domain)
            putJsonArray("servers") { if (domain.isNotBlank()) servers.forEach { add(it) } }
        }
    })

    // ---- Membri ----

    override suspend fun setAuthorized(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId, config { put("authorized", on) })

    override suspend fun renameMember(n: NetworkDetail, memberId: String, name: String) =
        updateMember(n, memberId, buildJsonObject { put("name", name) })

    override suspend fun setMemberDescription(n: NetworkDetail, memberId: String, text: String) =
        updateMember(n, memberId, buildJsonObject { put("description", text) })

    override suspend fun setMemberIps(n: NetworkDetail, memberId: String, ips: List<String>) =
        updateMember(n, memberId, config { putJsonArray("ipAssignments") { ips.forEach { add(it) } } })

    override suspend fun setActiveBridge(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId, config { put("activeBridge", on) })

    override suspend fun setNoAutoAssign(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId, config { put("noAutoAssignIps", on) })

    /** Nascosto invece che cancellato: così si può ripristinare, come con ZTNET. */
    override suspend fun stashMember(n: NetworkDetail, memberId: String) = updateMember(n, memberId, buildJsonObject {
        put("hidden", true)
        putJsonObject("config") {
            put("authorized", false)
            putJsonArray("ipAssignments") {}
        }
    })

    override suspend fun restoreMember(n: NetworkDetail, memberId: String) =
        updateMember(n, memberId, buildJsonObject { put("hidden", false) })

    override suspend fun addMember(n: NetworkDetail, memberId: String) {
        // Aggiungere e modificare sono la stessa chiamata: su un membro che c'è già toglierebbe l'accesso.
        if (members(n.nwid).any { it.id == memberId }) throw ZtException.Server("Questo membro è già nella rete.")
        updateMember(n, memberId, config { put("authorized", false) })
    }

    // ---- Interni ----

    private fun config(fields: JsonObjectBuilder.() -> Unit) = buildJsonObject { putJsonObject("config", fields) }

    private fun JsonObjectBuilder.putRoutes(routes: List<Route>) = putJsonArray("routes") {
        routes.forEach { r ->
            addJsonObject {
                put("target", r.target)
                put("via", r.via)
            }
        }
    }

    private fun JsonObjectBuilder.putPools(pools: List<IpPool>) = putJsonArray("ipAssignmentPools") {
        pools.forEach { p ->
            addJsonObject {
                put("ipRangeStart", p.start)
                put("ipRangeEnd", p.end)
            }
        }
    }

    private suspend fun updateNetwork(n: NetworkDetail, body: JsonObject) {
        call("POST", "network/${n.nwid}", body)
    }

    private suspend fun updateMember(n: NetworkDetail, memberId: String, body: JsonObject) {
        call("POST", "network/${n.nwid}/member/$memberId", body)
    }

    private suspend fun call(method: String, path: String, body: JsonObject? = null): JsonElement {
        val request = Request.Builder()
            .url(base.newBuilder().addPathSegments(path).build())
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .header("Authorization", "token $token")
            .method(method, body?.toString()?.toRequestBody(JSON))
            .build()
        val (code, text) = runInterruptible(Dispatchers.IO) {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        }
        return when (code) {
            200 -> if (text.isBlank()) JsonNull else runCatching { json.parseToJsonElement(text) }
                .getOrElse { if (method == "GET") throw ZtException.Server("Risposta inattesa da ZeroTier Central.") else JsonNull }
            401 -> throw ZtException.TokenRejected()
            // Central risponde 403 sia per un token non valido sia per un permesso che manca.
            403 -> {
                if (path == "status") throw ZtException.TokenRejected()
                me()
                throw ZtException.Server("Il tuo account ZeroTier non ha il permesso per questa operazione.")
            }
            404 -> throw ZtException.Server("Rete o membro non trovato su ZeroTier Central.")
            429 -> throw ZtException.TooManyAttempts()
            else -> throw ZtException.Server("ZeroTier Central ha risposto con un errore (HTTP $code).")
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Pagina dell'account: è l'indirizzo che si mostra, le API stanno altrove. */
        const val WEB = "https://my.zerotier.com"

        /** Un membro contatta il controller ogni pochi minuti: oltre questo tempo è offline. */
        private const val ONLINE_WINDOW_MS = 5 * 60_000L

        /** Il token finisce in un header: niente spazi o caratteri che lo romperebbero. */
        fun isToken(text: String) = text.isNotEmpty() && text.all { it in '!'..'~' }

        private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
    }
}
