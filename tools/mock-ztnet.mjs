// Server ZTNET simulato per provare l'app in emulatore, senza toccare controller veri.
// Imita le risposte lette nel sorgente upstream (0.8.8 - 0.8.11): Better Auth con TOTP
// nell'header, controllo dell'Origin, tRPC con busta superjson. Dati inventati.
//
//   node tools/mock-ztnet.mjs            avvia su 127.0.0.1:1313
//   PORT=1314 SUFFIX=-due node tools/mock-ztnet.mjs   secondo controller
//   node tools/mock-ztnet.mjs code       stampa il codice 2FA corrente
//   curl -X POST localhost:1313/__expire fa scadere le sessioni e revoca i token
//   curl -X POST "localhost:1313/__join?nwid=c0ffee0000000001&id=1234567890"  un dispositivo chiede di entrare
// L'API a token di ZTNET sta sotto /api/v1: il token è "token-ztnet".
// Sotto /central/api/v1 imita ZeroTier Central Legacy: il token è "token-di-prova".
//   curl -X POST "localhost:1313/__update?v=0.1.1"  pubblica tools/update.apk come release finta
import http from "node:http";
import crypto from "node:crypto";
import fs from "node:fs";

const PORT = Number(process.env.PORT || 1313);
const SUFFIX = process.env.SUFFIX || ""; // distingue i dati di un secondo controller
const ORIGIN = `http://10.0.2.2:${PORT}`; // NEXTAUTH_URL visto dall'emulatore
const USER = { email: "prova@example.org", password: "prova-1234", name: "Utente Prova" };
const TOTP_KEY = Buffer.from("chiave-finta-solo-per-le-prove");

function totp(offset = 0) {
	const counter = Buffer.alloc(8);
	counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000) + offset));
	const h = crypto.createHmac("sha1", TOTP_KEY).update(counter).digest();
	const at = h[19] & 15;
	return String((h.readUInt32BE(at) & 0x7fffffff) % 1e6).padStart(6, "0");
}
if (process.argv[2] === "code") {
	console.log(totp());
	process.exit(0);
}

const ago = (min) => new Date(Date.now() - min * 60000).toISOString();
const member = (id, name, authorized, ips, conStatus, extra = {}) => ({
	id, name, authorized, ipAssignments: ips, conStatus, description: null, deleted: false,
	permanentlyDeleted: false, physicalAddress: conStatus ? "198.51.100.7/9993" : null, lastSeen: ago(conStatus ? 0 : 200),
	creationTime: ago(90000), vMajor: conStatus ? 1 : -1, vMinor: 14, vRev: 2, activeBridge: false,
	noAutoAssignIps: false, peers: {}, ...extra,
});
const network = (nwid, name, organizationId, members, extra = {}) => ({
	nwid, name, organizationId, description: null, private: true, dns: [], mtu: 2800, v4AssignMode: { zt: true },
	ipAssignmentPools: [{ ipRangeStart: "10.121.15.1", ipRangeEnd: "10.121.15.254" }],
	routes: [{ id: "r1", target: "10.121.15.0/24", via: null, notes: null }], members, ...extra,
});
const ORG = { id: "org1", orgName: "Laboratorio" };
let networks = [
	network("c0ffee0000000001", `casa${SUFFIX}`, null, [
		member("c0ffee0000", "controller", true, ["10.121.15.1"], 4),
		member("a1b2c3d4e5", "portatile", true, ["10.121.15.20"], 3),
		member("b2c3d4e5f6", "nas", true, ["10.121.15.30", "10.121.15.31"], 2),
		member("c3d4e5f6a7", "telefono", true, ["10.121.15.40"], 1),
		member("d4e5f6a7b8", "vecchio-pc", true, ["10.121.15.50"], 0),
		member("e5f6a7b8c9", null, false, [], 3),
		member("f6a7b8c9d0", null, false, [], 0),
	]),
	network("c0ffee0000000002", `server-lab${SUFFIX}`, ORG.id, [
		member("aa11bb22cc", "vm-1", true, ["10.121.16.11"], 3),
		member("bb22cc33dd", "vm-2", false, [], 3),
	], { dns: { domain: "lab.example", servers: ["10.121.16.1"] } }),
];

let sessions = new Set();
let failed = 0;
let update = null;
const UPDATE_APK = new URL("update.apk", import.meta.url);
let lastFailed = 0;
const fail = (code, message, httpStatus) => Object.assign(new Error(message), { code, httpStatus });
const find = (nwid) => {
	const n = networks.find((x) => x.nwid === nwid);
	if (!n) throw fail("INTERNAL_SERVER_ERROR", "Network not found!", 500);
	return n;
};
const findMember = (nwid, id) => {
	const m = find(nwid).members.find((x) => x.id === id);
	if (!m) throw fail("NOT_FOUND", "Member not found", 404);
	return m;
};
// Come il vero ZTNET, negli elenchi per chi entra con email le rotte non ci sono.
const summary = ({ members, routes, ...n }) => {
	const live = members.filter((m) => !m.deleted);
	const authorized = live.filter((m) => m.authorized).length;
	return { ...n, memberCounts: { authorized, total: live.length, display: `${authorized} (${live.length})` } };
};
const patch = (key) => ({ nwid, updateParams }) => { find(nwid)[key] = updateParams[key]; return {}; };
let nextId = 10;
const create = (name, org) => {
	const n = network(`c0ffee00000000${nextId++}`, name || "brave-otter", org, []);
	networks.push(n);
	return { nwid: n.nwid, name: n.name };
};

const procedures = {
	"auth.me": () => ({ name: USER.name, email: USER.email, role: "ADMIN", twoFactorEnabled: true, twoFactorSetupRequired: false }),
	"org.getOrgIdbyUserid": () => [ORG],
	"org.getOrgById": ({ organizationId }) => ({ ...ORG, networks: networks.filter((n) => n.organizationId === organizationId).map(summary) }),
	"org.createOrgNetwork": ({ networkName, organizationId }) => create(networkName, organizationId),
	"network.getUserNetworks": () => networks.filter((n) => !n.organizationId).map(summary),
	"network.getNetworkById": ({ nwid }) => {
		const { members, ...n } = find(nwid);
		const live = members.filter((m) => !m.deleted);
		// Come la 0.8.8: senza canManageNetwork e canAuthorizeMembers.
		return {
			network: n, memberCount: live.length, authorizedMemberCount: live.filter((m) => m.authorized).length,
			memberLimit: null, zombieMembers: members.filter((m) => m.deleted), canChangeNetworkConfig: true,
		};
	},
	"network.getNetworkMembers": ({ nwid }) => {
		const members = find(nwid).members.filter((m) => !m.deleted);
		return { members, totalCount: members.length, authorizedCount: members.filter((m) => m.authorized).length };
	},
	"network.createNetwork": () => create(null, null),
	"network.deleteNetwork": ({ nwid }) => { find(nwid); networks = networks.filter((n) => n.nwid !== nwid); return {}; },
	"network.networkName": patch("name"),
	"network.networkDescription": patch("description"),
	"network.privatePublicNetwork": patch("private"),
	"network.enableIpv4AutoAssign": patch("v4AssignMode"),
	"network.advancedIpAssignment": patch("ipAssignmentPools"),
	"network.managedRoutes": ({ nwid, updateParams }) => {
		find(nwid).routes = updateParams.routes.map((r, i) => ({ id: `r${i}`, notes: null, ...r }));
		return {};
	},
	"network.dns": ({ nwid, updateParams }) => {
		find(nwid).dns = updateParams.clearDns ? { domain: "", servers: [] } : updateParams.dns;
		return {};
	},
	"networkMember.Update": ({ nwid, memberId, updateParams }) => {
		const m = findMember(nwid, memberId);
		Object.assign(m, updateParams);
		if (updateParams.authorized && !m.ipAssignments.length) m.ipAssignments = [`10.121.15.${60 + (nextId++ % 100)}`];
		return m;
	},
	"networkMember.UpdateDatabaseOnly": ({ nwid, id, updateParams }) => Object.assign(findMember(nwid, id), updateParams),
	"networkMember.stash": ({ nwid, id }) => Object.assign(findMember(nwid, id), { deleted: true, authorized: false, ipAssignments: [] }),
	"networkMember.create": ({ nwid, id }) => { find(nwid).members.push(member(id, null, false, [], 0)); return {}; },
};

// ---- API a token di ZTNET ----
let apiToken = "token-ztnet";
const ORG_NETWORK_FIELDS = ["name", "description", "private", "dns", "ipAssignmentPools", "routes", "v4AssignMode"];
const ORG_MEMBER_FIELDS = ["name", "authorized", "activeBridge", "ipAssignments", "noAutoAssignIps", "deleted"];
function rest(method, path, token, body) {
	if (token !== apiToken) return [401, { error: "Invalid token" }];
	const parts = path.split("/");
	const orgId = parts[0] === "org" ? parts[1] : null;
	if (parts[0] === "org" && !orgId) return [200, [{ ...ORG, ownerId: "u1" }]];
	const [root, nwid, sub, id] = orgId ? parts.slice(2) : parts;
	if (root !== "network") return [404, null];
	const view = ({ members, organizationId, ...n }) => ({ ...n, id: n.nwid, memberCount: members.length });
	const mine = networks.filter((n) => (n.organizationId || null) === orgId);
	if (!nwid) return method === "GET" ? [200, mine.map(view)] : [200, create(body.name, orgId)];
	const n = mine.find((x) => x.nwid === nwid);
	if (!n) return [401, { error: "Network not found or access denied." }];
	const refuse = (allowed) => Object.keys(body).find((k) => !allowed.includes(k));
	if (!sub) {
		if (method === "GET") return [200, view(n)];
		if (!orgId) return [405, { error: "Method Not Allowed" }];
		if (method === "DELETE") { networks = networks.filter((x) => x !== n); return [204, null]; }
		if (refuse(ORG_NETWORK_FIELDS)) return [400, { error: `Invalid field: ${refuse(ORG_NETWORK_FIELDS)}` }];
		return [200, view(Object.assign(n, body))];
	}
	// Personali: come nel database, con "online" al posto dello stato del collegamento.
	const show = ({ conStatus, ...m }) => (orgId ? { conStatus, ...m } : { ...m, online: conStatus > 0, creationTime: Date.now() - 9e9 });
	if (!id) return [200, n.members.filter((m) => !orgId || !m.deleted).map(show)];
	let m = n.members.find((x) => x.id === id);
	if (method === "DELETE") { if (!m) return [401, { error: "Member or Network not found or access denied." }]; Object.assign(m, { deleted: true, authorized: false, ipAssignments: [] }); return [200, null]; }
	const allowed = orgId ? ORG_MEMBER_FIELDS : ["name", "description", "authorized", "deleted"];
	if (refuse(allowed)) return [400, { error: { message: "Validation error", fieldErrors: { "": [`Unrecognized key: ${refuse(allowed)}`] } } }];
	if (m?.deleted && body.deleted !== false) return [409, { error: "Member is deleted. Set `deleted: false` to restore the member before modifying it." }];
	if (!m) n.members.push((m = member(id, null, false, [], 0)));
	Object.assign(m, body);
	if (body.authorized && !m.ipAssignments.length) m.ipAssignments = [`10.121.15.${60 + (nextId++ % 100)}`];
	return [200, show(m)];
}

// ---- ZeroTier Central Legacy ----
const CENTRAL_USER = { id: "utente-1", displayName: "Utente Prova", email: USER.email };
let centralToken = "token-di-prova";
const centralMember = (nodeId, name, authorized, ips, minutes, extra = {}) => ({
	nodeId, name, description: "", hidden: false, lastSeen: minutes == null ? 0 : Date.now() - minutes * 60000,
	physicalAddress: "198.51.100.9", clientVersion: "1.14.2",
	config: { id: nodeId, authorized, ipAssignments: ips, activeBridge: false, noAutoAssignIps: false, creationTime: Date.now() - 9e9, vMajor: 1, vMinor: 14, vRev: 2 }, ...extra,
});
const centralNetwork = (id, name, ownerId, members, permissions = {}) => ({
	id, description: "", ownerId, permissions, rulesSource: "accept;", members,
	config: {
		id, name, private: true, mtu: 2800, dns: { domain: "", servers: null }, v4AssignMode: { zt: true },
		routes: [{ target: "10.55.1.0/24", via: null }], ipAssignmentPools: [{ ipRangeStart: "10.55.1.1", ipRangeEnd: "10.55.1.254" }],
	},
});
let centralNetworks = [
	centralNetwork("8056c2e21c000001", "famiglia", CENTRAL_USER.id, [
		centralMember("1a2b3c4d5e", "tablet", true, ["10.55.1.10"], 1),
		centralMember("2b3c4d5e6f", "stampante", true, ["10.55.1.11"], 300),
		centralMember("3c4d5e6f7a", "", false, [], 2),
		centralMember("4d5e6f7a8b", "vecchio-telefono", false, [], null, { hidden: true }),
	]),
	centralNetwork("8056c2e21c000002", "condivisa", "altro-utente", [centralMember("1a2b3c4d5e", "tablet", true, ["10.55.2.10"], 1)],
		{ [CENTRAL_USER.id]: { r: true, a: true, m: false, d: false } }),
];
const centralView = ({ members, ...n }) => ({
	...n, totalMemberCount: members.length, authorizedMemberCount: members.filter((m) => m.config.authorized).length,
});
function central(method, path, token, body) {
	const known = token === `token ${centralToken}`;
	if (path === "/status") return [200, { id: "central_status", clock: Date.now(), user: known ? CENTRAL_USER : null }];
	if (!known) return [403, null];
	const merge = (target, change) => { target.config = { ...target.config, ...change.config }; Object.assign(target, { ...change, config: target.config }); };
	const [, nwid, , id] = path.slice(1).split("/");
	if (!nwid) {
		if (method === "GET") return [200, centralNetworks.map(centralView)];
		const n = centralNetwork(`8056c2e21c0000${nextId++}`, "rete_nuova", CENTRAL_USER.id, []);
		merge(n, body);
		centralNetworks.push(n);
		return [200, centralView(n)];
	}
	const n = centralNetworks.find((x) => x.id === nwid);
	if (!n) return [404, null];
	const may = n.ownerId === CENTRAL_USER.id ? { a: true, m: true, d: true } : n.permissions[CENTRAL_USER.id];
	if (path.endsWith("/member")) return [200, n.members.map((m) => ({ ...m, networkId: nwid, clock: Date.now() }))];
	if (id) {
		let m = n.members.find((x) => x.nodeId === id);
		if (method !== "POST") return [404, null];
		if (!may.a || (!may.m && Object.keys(body.config || {}).some((k) => k !== "authorized"))) return [403, null];
		if (!m) n.members.push((m = centralMember(id, "", false, [], null)));
		merge(m, body);
		if (body.config?.authorized && !m.config.ipAssignments.length) m.config.ipAssignments = [`10.55.1.${60 + (nextId++ % 100)}`];
		return [200, m];
	}
	if (method === "GET") return [200, centralView(n)];
	if (method === "DELETE") {
		if (!may.d) return [403, null];
		centralNetworks = centralNetworks.filter((x) => x !== n);
		return [200, null];
	}
	if (!may.m) return [403, null];
	merge(n, body);
	return [200, centralView(n)];
}

http.createServer(async (req, res) => {
	const url = new URL(req.url, ORIGIN);
	let body = "";
	for await (const chunk of req) body += chunk;
	const send = (status, data, headers = {}) => {
		res.writeHead(status, { "Content-Type": "application/json", ...headers });
		res.end(JSON.stringify(data));
		// Nel registro mai corpo o header: conterrebbero credenziali.
		console.log(`${status} ${req.method} ${url.pathname}`);
	};
	if (url.pathname === "/__expire") { sessions = new Set(); centralToken = null; apiToken = null; return send(200, {}); }
	if (url.pathname === "/__join") {
		const [nwid, id] = ["nwid", "id"].map((k) => url.searchParams.get(k));
		const central = centralNetworks.find((n) => n.id === nwid);
		if (central) central.members.push(centralMember(id, "", false, [], 0));
		else find(nwid).members.push(member(id, null, false, [], 3));
		return send(200, {});
	}
	if (url.pathname.startsWith("/api/v1/")) {
		const [status, data] = rest(req.method, url.pathname.slice("/api/v1/".length), req.headers["x-ztnet-auth"], body ? JSON.parse(body) : {});
		return send(status, data);
	}
	if (url.pathname.startsWith("/central/api/v1/")) {
		const [status, data] = central(req.method, url.pathname.slice("/central/api/v1".length), req.headers.authorization, body ? JSON.parse(body) : {});
		return send(status, data ?? (status === 403 ? "forbidden" : null));
	}

	// Release finta, con la forma di api.github.com.
	if (url.pathname === "/__update") { update = url.searchParams.get("v"); return send(200, {}); }
	if (url.pathname === "/github/releases/latest") {
		if (!update) return send(404, { message: "Not Found" });
		return send(200, {
			tag_name: `v${update}`, body: "Novità di prova:\n- prima voce\n- seconda voce",
			assets: [{ name: `ZTnet-${update}.apk`, browser_download_url: `${ORIGIN}/github/ZTnet.apk` }],
		});
	}
	if (url.pathname === "/github/ZTnet.apk") {
		const apk = fs.readFileSync(UPDATE_APK);
		res.writeHead(200, { "Content-Type": "application/vnd.android.package-archive", "Content-Length": apk.length });
		return res.end(apk);
	}

	if (url.pathname.startsWith("/api/auth/")) {
		if (req.headers.origin !== ORIGIN) return send(403, { code: "INVALID_ORIGIN", message: "Invalid origin" });
		if (url.pathname === "/api/auth/sign-out") return send(200, { success: true });
		if (url.pathname !== "/api/auth/sign-in/email") return send(404, {});
		if (failed >= 5 && Date.now() - lastFailed < 60000) return send(429, { message: "Too many failed attempts. Please try again later." });
		const { email, password } = JSON.parse(body);
		const wrong = () => { failed++; lastFailed = Date.now(); };
		if (email !== USER.email || password !== USER.password) {
			wrong();
			return send(401, { code: "INVALID_EMAIL_OR_PASSWORD", message: "Invalid email or password" });
		}
		const code = req.headers["x-totp-code"];
		if (!code) return send(403, { message: "second-factor-required" });
		if (![totp(), totp(-1)].includes(code)) { wrong(); return send(401, { message: "incorrect-two-factor-code" }); }
		failed = 0;
		const token = crypto.randomBytes(24).toString("hex");
		sessions.add(token);
		return send(200, { user: { email } }, {
			"Set-Cookie": [
				`better-auth.session_token=${token}; Max-Age=2592000; Path=/; HttpOnly; SameSite=Lax`,
				`next-auth.did-token=${crypto.randomBytes(16).toString("hex")}; Max-Age=31536000; Path=/; HttpOnly; SameSite=Lax`,
			],
		});
	}

	if (url.pathname.startsWith("/api/trpc/")) {
		const path = url.pathname.slice("/api/trpc/".length);
		const error = (code, message, httpStatus) => send(httpStatus, { error: { json: { message, code: -32000, data: { code, httpStatus, path, zodError: null } } } });
		const token = /better-auth\.session_token=([^;]+)/.exec(req.headers.cookie || "")?.[1];
		if (!sessions.has(token)) return error("UNAUTHORIZED", "UNAUTHORIZED", 401);
		const proc = procedures[path];
		if (!proc) return error("NOT_FOUND", `No procedure found on path "${path}"`, 404);
		try {
			const raw = req.method === "GET" ? url.searchParams.get("input") : body;
			return send(200, { result: { data: { json: proc(raw ? JSON.parse(raw).json : undefined) ?? null } } });
		} catch (e) {
			return error(e.code || "INTERNAL_SERVER_ERROR", e.message, e.httpStatus || 500);
		}
	}
	send(404, {});
}).listen(PORT, "127.0.0.1", () => console.log(`ZTNET simulato su 127.0.0.1:${PORT}`));
