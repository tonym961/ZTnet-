package dev.ztnet.mobile.net

/** Quello che le schermate chiedono a un controller, qualunque sia il suo tipo. */
interface ControllerClient {
    suspend fun me(): Me
    suspend fun signOut()

    suspend fun organizations(): List<Org>
    suspend fun personalNetworks(): List<NetworkSummary>
    suspend fun organizationNetworks(org: Org): List<NetworkSummary>
    suspend fun network(nwid: String): NetworkDetail
    suspend fun members(nwid: String): List<Member>

    suspend fun createNetwork(org: Org?, name: String)
    suspend fun deleteNetwork(n: NetworkDetail)
    suspend fun setName(n: NetworkDetail, name: String)
    suspend fun setDescription(n: NetworkDetail, text: String)
    suspend fun setPrivate(n: NetworkDetail, private: Boolean)
    suspend fun setAutoAssignV4(n: NetworkDetail, on: Boolean)
    suspend fun setRoutes(n: NetworkDetail, routes: List<Route>)
    suspend fun setPools(n: NetworkDetail, pools: List<IpPool>)

    /** Dominio vuoto = togli il DNS dalla rete. */
    suspend fun setDns(n: NetworkDetail, domain: String, servers: List<String>)

    suspend fun setAuthorized(n: NetworkDetail, memberId: String, on: Boolean)
    suspend fun renameMember(n: NetworkDetail, memberId: String, name: String)
    suspend fun setMemberDescription(n: NetworkDetail, memberId: String, text: String)
    suspend fun setMemberIps(n: NetworkDetail, memberId: String, ips: List<String>)
    suspend fun setActiveBridge(n: NetworkDetail, memberId: String, on: Boolean)
    suspend fun setNoAutoAssign(n: NetworkDetail, memberId: String, on: Boolean)

    /** Toglie accesso e indirizzi e sposta il membro tra i rimossi (recuperabile). */
    suspend fun stashMember(n: NetworkDetail, memberId: String)
    suspend fun restoreMember(n: NetworkDetail, memberId: String)
    suspend fun addMember(n: NetworkDetail, memberId: String)
}
