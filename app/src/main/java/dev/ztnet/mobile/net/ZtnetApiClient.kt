package dev.ztnet.mobile.net

import java.util.concurrent.ConcurrentHashMap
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
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client di un controller ZTNET con un token API: non c'è una sessione che scade.
 *
 * L'API di ZTNET fa meno dell'interfaccia web. Nelle reti delle organizzazioni si può
 * cambiare quasi tutto; in quelle personali solo i membri, non la configurazione né gli
 * indirizzi. [network] lo dice alle schermate, che nascondono quello che non si può fare.
 */
class ZtnetApiClient(
    baseUrl: String,
    private val token: String,
    http: OkHttpClient,
    private val userAgent: String,
) : ControllerClient {
    private val base = baseUrl.toHttpUrl()
    // Un redirect porterebbe il token a un altro indirizzo.
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }

    /** Organizzazione di ogni rete vista, "" se personale: gli indirizzi dell'API sono diversi. */
    private val owners = ConcurrentHashMap<String, String>()

    /** L'API non dice di chi è il token: qui si controlla solo che valga. */
    override suspend fun me(): Me {
        personalNetworks()
        organizations()
        return Me("", "", isAdmin = false, twoFactorEnabled = false, twoFactorSetupRequired = false, mustChangePassword = false)
    }

    /** Il token non ha una sessione da chiudere: si elimina dalle impostazioni di ZTNET. */
    override suspend fun signOut() = Unit

    // ---- Lettura ----

    override suspend fun organizations(): List<Org> = ifAllowed { call("GET", "org") }.map { it.obj() }
        .mapNotNull { o -> o.str("id")?.let { Org(it, o.str("orgName").orEmpty()) } }

    override suspend fun personalNetworks(): List<NetworkSummary> =
        ifAllowed { call("GET", "network") }.map { summary(it.obj(), null) }

    override suspend fun organizationNetworks(org: Org): List<NetworkSummary> =
        call("GET", "org", org.id, "network").arr().map { summary(it.obj(), org) }

    private fun summary(o: JsonObject, org: Org?): NetworkSummary {
        val nwid = o.str("nwid") ?: o.str("id").orEmpty()
        owners[nwid] = org?.id.orEmpty()
        return NetworkSummary(
            nwid = nwid,
            name = o.str("name").orEmpty(),
            description = o.str("description").orEmpty(),
            authorized = null,
            total = o.int("memberCount") ?: 0,
            org = org,
            subnet = subnetFrom(o),
        )
    }

    override suspend fun network(nwid: String): NetworkDetail {
        val orgId = owner(nwid)
        val n = call("GET", *networkPath(nwid, orgId)).obj()
        val dns = n["dns"].obj()
        val inOrg = orgId != null
        return NetworkDetail(
            nwid = nwid,
            name = n.str("name").orEmpty(),
            description = n.str("description").orEmpty(),
            organizationId = orgId,
            isPrivate = n.bool("private"),
            autoAssignV4 = n["v4AssignMode"].obj().bool("zt"),
            routes = routesFrom(n),
            pools = poolsFrom(n),
            dnsDomain = dns.str("domain").orEmpty(),
            dnsServers = dns.strings("servers"),
            mtu = n.int("mtu"),
            memberCount = n.int("memberCount") ?: 0,
            authorizedCount = null,
            memberLimit = null,
            removedMembers = emptyList(),
            canConfigure = inOrg,
            canManage = inOrg,
            canAuthorize = true,
            canManageMembers = true,
            canDescribeMembers = !inOrg,
            removedAreListed = !inOrg,
            readOnlyReason = PERSONAL_READ_ONLY.takeIf { !inOrg },
        )
    }

    override suspend fun members(nwid: String): List<Member> =
        call("GET", *networkPath(nwid, owner(nwid)), "member").arr()
            .map { it.obj() }
            .filterNot { it.bool("permanentlyDeleted") }
            .map { Member.from(it).copy(removed = it.bool("deleted")) }

    // ---- Reti ----

    override suspend fun createNetwork(org: Org?, name: String) {
        val path = if (org == null) arrayOf("network") else arrayOf("org", org.id, "network")
        call("POST", *path, body = buildJsonObject { if (name.isNotBlank()) put("name", name) })
    }

    override suspend fun deleteNetwork(n: NetworkDetail) {
        call("DELETE", *configurable(n))
    }

    override suspend fun setName(n: NetworkDetail, name: String) = updateNetwork(n) { put("name", name) }

    override suspend fun setDescription(n: NetworkDetail, text: String) = updateNetwork(n) { put("description", text) }

    override suspend fun setPrivate(n: NetworkDetail, private: Boolean) = updateNetwork(n) { put("private", private) }

    override suspend fun setAutoAssignV4(n: NetworkDetail, on: Boolean) =
        updateNetwork(n) { putJsonObject("v4AssignMode") { put("zt", on) } }

    override suspend fun setRoutes(n: NetworkDetail, routes: List<Route>) = updateNetwork(n) {
        putJsonArray("routes") {
            routes.forEach { r ->
                addJsonObject {
                    put("target", r.target)
                    put("via", r.via)
                }
            }
        }
    }

    override suspend fun setPools(n: NetworkDetail, pools: List<IpPool>) = updateNetwork(n) {
        putJsonArray("ipAssignmentPools") {
            pools.forEach { p ->
                addJsonObject {
                    put("ipRangeStart", p.start)
                    put("ipRangeEnd", p.end)
                }
            }
        }
    }

    override suspend fun setDns(n: NetworkDetail, domain: String, servers: List<String>) = updateNetwork(n) {
        putJsonObject("dns") {
            put("domain", domain)
            putJsonArray("servers") { if (domain.isNotBlank()) servers.forEach { add(it) } }
        }
    }

    // ---- Membri ----

    override suspend fun setAuthorized(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("authorized", on) }

    override suspend fun renameMember(n: NetworkDetail, memberId: String, name: String) =
        updateMember(n, memberId) { put("name", name) }

    override suspend fun setMemberDescription(n: NetworkDetail, memberId: String, text: String) =
        updateMember(n, memberId) { put("description", text) }

    override suspend fun setMemberIps(n: NetworkDetail, memberId: String, ips: List<String>) =
        updateMember(n, memberId) { putJsonArray("ipAssignments") { ips.forEach { add(it) } } }

    override suspend fun setActiveBridge(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("activeBridge", on) }

    override suspend fun setNoAutoAssign(n: NetworkDetail, memberId: String, on: Boolean) =
        updateMember(n, memberId) { put("noAutoAssignIps", on) }

    override suspend fun stashMember(n: NetworkDetail, memberId: String) {
        call("DELETE", *networkPath(n.nwid, n.organizationId), "member", memberId)
    }

    override suspend fun restoreMember(n: NetworkDetail, memberId: String) =
        updateMember(n, memberId) { put("deleted", false) }

    override suspend fun addMember(n: NetworkDetail, memberId: String) {
        // Aggiungere e modificare sono la stessa chiamata: su un membro che c'è già toglierebbe l'accesso.
        if (members(n.nwid).any { it.id == memberId && !it.removed }) throw ZtException.Server("Questo membro è già nella rete.")
        updateMember(n, memberId) {
            put("authorized", false)
            // Nelle organizzazioni i rimossi non si vedono: aggiungerli per ID è il modo di riaverli.
            put("deleted", false)
        }
    }

    // ---- Interni ----

    /** `null` = rete personale. Una rete aperta senza passare dall'elenco si cerca lì. */
    private suspend fun owner(nwid: String): String? {
        if (!owners.containsKey(nwid)) {
            personalNetworks()
            organizations().forEach { organizationNetworks(it) }
        }
        val id = owners[nwid] ?: throw ZtException.Server("Rete non trovata, o il token non può vederla.")
        return id.ifEmpty { null }
    }

    private fun networkPath(nwid: String, orgId: String?) =
        if (orgId == null) arrayOf("network", nwid) else arrayOf("org", orgId, "network", nwid)

    private fun configurable(n: NetworkDetail): Array<String> {
        if (n.organizationId == null) throw ZtException.Server(PERSONAL_READ_ONLY)
        return networkPath(n.nwid, n.organizationId)
    }

    private suspend fun updateNetwork(n: NetworkDetail, fields: JsonObjectBuilder.() -> Unit) {
        call("POST", *configurable(n), body = buildJsonObject(fields))
    }

    private suspend fun updateMember(n: NetworkDetail, memberId: String, fields: JsonObjectBuilder.() -> Unit) {
        call("POST", *networkPath(n.nwid, n.organizationId), "member", memberId, body = buildJsonObject(fields))
    }

    /** Un token può valere solo per le reti personali o solo per le organizzazioni: l'altra parte resta vuota. */
    private suspend fun ifAllowed(block: suspend () -> JsonElement): JsonArray = try {
        block() as? JsonArray ?: throw ZtException.NotZtnet("risposta inattesa")
    } catch (_: OutOfScope) {
        JsonArray(emptyList())
    }

    private class OutOfScope : Exception()

    private suspend fun call(method: String, vararg path: String, body: JsonObject? = null): JsonElement {
        val url = base.newBuilder().addPathSegments("api/v1").apply { path.forEach(::addPathSegment) }.build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .header("x-ztnet-auth", token)
            .method(method, body?.toString()?.toRequestBody(JSON))
            .build()
        return runInterruptible(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val to = response.header("Location")?.let(url::resolve)?.let(ZtnetClient::originOf)
                    if (to != null && to != ZtnetClient.originOf(url)) throw ZtException.Moved(to)
                    throw ZtException.NotZtnet("reindirizzamento inatteso, forse un accesso SSO davanti a ZTNET")
                }
                val text = response.body?.string().orEmpty()
                val data = if (text.isBlank()) JsonNull else runCatching { json.parseToJsonElement(text) }.getOrNull()
                when {
                    response.code == 429 -> throw ZtException.TooManyAttempts()
                    !response.isSuccessful -> throw apiError(response.code, data.obj())
                    // Una modifica riuscita può rispondere senza contenuto, una lettura no.
                    data == null || (method == "GET" && data is JsonNull) -> throw ZtException.NotZtnet("HTTP ${response.code}")
                    else -> data
                }
            }
        }
    }

    private fun apiError(code: Int, o: JsonObject): Exception {
        val validation = o["error"].obj()["fieldErrors"].obj().values.firstNotNullOfOrNull { it.arr().firstOrNull() }
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
        val message = o.str("error") ?: o.str("message") ?: validation.orEmpty()
        return when {
            message == "Invalid Authorization Type" -> OutOfScope()
            message in REFUSED -> ZtException.TokenRejected("nelle impostazioni del tuo account ZTNET")
            message.isBlank() && code == 404 -> ZtException.NotZtnet("HTTP 404")
            else -> ZtException.Server(message.ifBlank { "Errore del controller (HTTP $code)." })
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()

        /** Le risposte di ZTNET quando rifiuta il token. */
        val REFUSED = setOf("API key missing", "Invalid token", "Token expired", "Unauthorized", "Invalid or expired token")

        const val PERSONAL_READ_ONLY = "Con il token API, ZTNET lascia gestire i membri delle reti personali ma non " +
            "configurazione e indirizzi. Per cambiarli accedi con email e password."
    }
}
