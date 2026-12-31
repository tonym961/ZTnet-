package dev.ztnet.mobile.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

// Le risposte di ZTNET mescolano righe del database e oggetti grezzi del controller:
// campi assenti, null o di tipo diverso (dns vuoto arriva come []) sono normali.
// Si legge campo per campo, senza far fallire tutto per un valore inatteso.

internal fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonElement?.arr(): JsonArray = this as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

internal fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
/** Permessi: le versioni di ZTNET fino alla 0.8.8 non li dicono tutti. Se il campo manca
 *  il comando resta visibile e decide il server, che i ruoli li controlla sempre. */
internal fun JsonObject.allowed(key: String): Boolean = if (key in this) bool(key) else true
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.strings(key: String): List<String> =
    this[key].arr().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

data class Me(
    val name: String,
    val email: String,
    val isAdmin: Boolean,
    val twoFactorEnabled: Boolean,
    val twoFactorSetupRequired: Boolean,
    val mustChangePassword: Boolean,
) {
    companion object {
        fun from(o: JsonObject) = Me(
            name = o.str("name").orEmpty(),
            email = o.str("email").orEmpty(),
            isAdmin = o.str("role") == "ADMIN",
            twoFactorEnabled = o.bool("twoFactorEnabled"),
            twoFactorSetupRequired = o.bool("twoFactorSetupRequired"),
            mustChangePassword = o.bool("requestChangePassword"),
        )
    }
}

data class Org(val id: String, val name: String)

data class NetworkSummary(
    val nwid: String,
    val name: String,
    val description: String,
    /** `null` se il controller non lo dice (ZTNET con token API). */
    val authorized: Int?,
    val total: Int,
    val org: Org?,
    /** `null` se l'elenco del controller non la dice (ZTNET con email e password). */
    val subnet: String? = null,
) {
    val pending: Int get() = if (authorized == null) 0 else (total - authorized).coerceAtLeast(0)

    companion object {
        fun from(o: JsonObject, org: Org?): NetworkSummary {
            val counts = o["memberCounts"].obj()
            return NetworkSummary(
                nwid = o.str("nwid").orEmpty(),
                name = o.str("name").orEmpty(),
                description = o.str("description").orEmpty(),
                authorized = counts.int("authorized") ?: 0,
                total = counts.int("total") ?: 0,
                org = org,
                subnet = subnetFrom(o),
            )
        }
    }
}

data class Route(val id: String?, val target: String, val via: String?, val notes: String)

data class IpPool(val start: String, val end: String)

// Rotte e intervalli hanno la stessa forma in ZTNET e in ZeroTier Central.
internal fun routesFrom(config: JsonObject): List<Route> = config["routes"].arr().map { it.obj() }.mapNotNull { r ->
    r.str("target")?.let { Route(r.str("id"), it, r.str("via")?.ifBlank { null }, r.str("notes").orEmpty()) }
}

/** La rete IPv4 principale: la prima rotta che non passa da un membro. */
internal fun subnetFrom(config: JsonObject): String? = routesFrom(config).firstOrNull { it.via == null && '.' in it.target }?.target

internal fun poolsFrom(config: JsonObject): List<IpPool> = config["ipAssignmentPools"].arr().map { it.obj() }.mapNotNull { p ->
    val start = p.str("ipRangeStart") ?: return@mapNotNull null
    IpPool(start, p.str("ipRangeEnd") ?: return@mapNotNull null)
}

data class NetworkDetail(
    val nwid: String,
    val name: String,
    val description: String,
    val organizationId: String?,
    val isPrivate: Boolean,
    val autoAssignV4: Boolean,
    val routes: List<Route>,
    val pools: List<IpPool>,
    val dnsDomain: String,
    val dnsServers: List<String>,
    val mtu: Int?,
    val memberCount: Int,
    /** `null` se il controller non lo dice: si conta dall'elenco dei membri. */
    val authorizedCount: Int?,
    val memberLimit: Int?,
    val removedMembers: List<Member>,
    val canConfigure: Boolean,
    val canManage: Boolean,
    val canAuthorize: Boolean,
    /** Aggiungere, rimuovere e ripristinare membri. */
    val canManageMembers: Boolean = canManage,
    val canDescribeMembers: Boolean = canManageMembers,
    /** Falso se i rimossi non compaiono: per riaverli si aggiungono di nuovo per ID. */
    val removedAreListed: Boolean = true,
    /** Perché la configurazione è in sola lettura, quando non dipende dal ruolo. */
    val readOnlyReason: String? = null,
) {
    companion object {
        fun from(o: JsonObject): NetworkDetail {
            val n = o["network"].obj()
            val dns = n["dns"].obj()
            return NetworkDetail(
                nwid = n.str("nwid") ?: n.str("id").orEmpty(),
                name = n.str("name").orEmpty(),
                description = n.str("description").orEmpty(),
                organizationId = n.str("organizationId"),
                isPrivate = n.bool("private"),
                autoAssignV4 = n["v4AssignMode"].obj().bool("zt"),
                routes = routesFrom(n),
                pools = poolsFrom(n),
                dnsDomain = dns.str("domain").orEmpty(),
                dnsServers = dns.strings("servers"),
                mtu = n.int("mtu"),
                memberCount = o.int("memberCount") ?: 0,
                authorizedCount = o.int("authorizedMemberCount") ?: 0,
                memberLimit = o.int("memberLimit"),
                removedMembers = o["zombieMembers"].arr().map { Member.from(it.obj()) },
                canConfigure = o.allowed("canChangeNetworkConfig"),
                canManage = o.allowed("canManageNetwork"),
                canAuthorize = o.allowed("canAuthorizeMembers"),
            )
        }
    }
}

/** Stessi valori di `ConnectionStatus` in ZTNET. ZeroTier Central dice solo se il membro è in linea. */
enum class Link(val code: Int, val online: Boolean) {
    OFFLINE(0, false),
    RELAYED(1, true),
    DIRECT_LAN(2, true),
    DIRECT_WAN(3, true),
    CONTROLLER(4, true),
    ONLINE(-1, true);

    companion object {
        fun of(code: Int?) = entries.firstOrNull { it.code == code } ?: OFFLINE
    }
}

data class Member(
    val id: String,
    val name: String,
    val description: String,
    val authorized: Boolean,
    val ips: List<String>,
    val link: Link,
    val physicalAddress: String,
    val lastSeen: String?,
    val created: String?,
    val version: String,
    val activeBridge: Boolean,
    val noAutoAssignIps: Boolean,
    /** Con i token (Central e API di ZTNET) i rimossi arrivano nello stesso elenco degli altri. */
    val removed: Boolean = false,
) {
    val title: String get() = name.ifBlank { id }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return id.contains(q, true) || name.contains(q, true) || description.contains(q, true) ||
            physicalAddress.contains(q, true) || ips.any { it.contains(q, true) }
    }

    companion object {
        fun from(o: JsonObject): Member {
            val major = o.int("vMajor") ?: -1
            return Member(
                id = o.str("id").orEmpty(),
                name = o.str("name").orEmpty(),
                description = o.str("description").orEmpty(),
                authorized = o.bool("authorized"),
                ips = o.strings("ipAssignments"),
                // L'API a token delle reti personali dice solo se il membro è in linea.
                link = o.int("conStatus")?.let(Link::of) ?: if (o.bool("online")) Link.ONLINE else Link.OFFLINE,
                physicalAddress = o.str("physicalAddress").orEmpty(),
                lastSeen = o.str("lastSeen"),
                created = o.str("creationTime"),
                version = if (major < 0) "" else "$major.${o.int("vMinor") ?: 0}.${o.int("vRev") ?: 0}",
                activeBridge = o.bool("activeBridge"),
                noAutoAssignIps = o.bool("noAutoAssignIps"),
            )
        }
    }
}
