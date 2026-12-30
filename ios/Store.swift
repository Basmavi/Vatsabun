import SwiftUI
import CryptoKit
import UIKit
import UserNotifications
import UniformTypeIdentifiers

struct Extras: Codable {
    var drafts: [String: String] = [:]
    var stars: [Star] = []
    var locked: [String] = []
    var pin: String = ""
}

struct TwoFactorStep {
    let challengeId: String
    let needsPhone: Bool
    let password: String
}

@MainActor
final class Store: ObservableObject {
    @Published var me: Me? = nil
    @Published var chats: [Chat] = []
    @Published var messages: [String: [Msg]] = [:]
    @Published var hasMore: [String: Bool] = [:]
    @Published var reactions: [Int: [String: String]] = [:]
    @Published var votes: [Int: [String: [Int]]] = [:]
    @Published var typing: [String: Date] = [:]
    @Published var notice: String? = nil
    @Published var connected = false
    @Published var extras = Extras()
    @Published var statusTick = 0
    @Published var commTick = 0
    @Published var channelTick = 0
    @Published var liveChatId: String? = nil
    // Ekran yigini (Android SignedInRoot)
    @Published var stack: [Screen] = []
    @Published var tab = 0
    @Published var chatsLoaded = false
    @Published var shareItems: [URL] = []
    @Published var shareText: String? = nil
    var hasShare: Bool { !shareItems.isEmpty || shareText != nil }

    private var priv: P384.KeyAgreement.PrivateKey? = nil
    private var chatKeys: [String: SymmetricKey] = [:]
    private var userJSON: JSON = [:]
    private var socket: URLSessionWebSocketTask? = nil
    private var backoff: UInt64 = 1
    private var lastTypingSent = Date.distantPast
    private var liveTask: Task<Void, Never>? = nil
    var openChatId: String? = nil

    init() {
        CallManager.shared.store = self
        restore()
    }

    // MARK: - Gezinme
    func push(_ s: Screen) { stack.append(s) }
    func pop() { if !stack.isEmpty { stack.removeLast() } }
    func replaceTop(_ s: Screen) {
        pop()
        push(s)
    }

    // MARK: - Oturum
    private func restore() {
        guard let d = Vault.load("session"), let j = (try? JSONSerialization.jsonObject(with: d)) as? JSON,
              let keyData = Data(base64Encoded: j.str("priv")), let key = try? Crypto.privateKey(keyData),
              let user = j.obj("user") else { return }
        priv = key
        Net.token = j.str("token")
        userJSON = user
        me = Me(user)
        if let e = Vault.load("extras"), let x = try? JSONDecoder().decode(Extras.self, from: e) { extras = x }
        connect()
        Task { await refreshChats() }
    }

    private func persist() {
        guard let p = priv, let t = Net.token else { return }
        let j: JSON = ["token": t, "priv": p.derRepresentation.base64EncodedString(), "user": userJSON]
        if let d = try? JSONSerialization.data(withJSONObject: j) { Vault.save("session", d) }
    }

    func saveExtras() {
        if let d = try? JSONEncoder().encode(extras) { Vault.save("extras", d) }
    }

    private func setUser(_ u: JSON) {
        var merged = userJSON
        for (k, v) in u { merged[k] = v }
        // null degerler anahtarlik kaydinda sorun cikarmasin
        userJSON = merged.filter { !($0.value is NSNull) }
        if u["phone"] is NSNull { userJSON["phone"] = nil }
        me = Me(userJSON)
        persist()
    }

    private func completeSignIn(_ session: JSON, _ password: String) async throws {
        guard let user = session.obj("user") else { throw Failure(message: "Sunucu yanıtı eksik") }
        let wrapped = session.str("encPrivateKey")
        let key = try await Task.detached { try Crypto.unwrapPrivateKey(password, wrapped) }.value
        priv = key
        Net.token = session.str("token")
        chatKeys = [:]
        messages = [:]
        chats = []
        extras = Extras()
        userJSON = [:]
        setUser(user)
        saveExtras()
        connect()
        await refreshChats()
    }

    private func secret(_ email: String, _ password: String) async throws -> String {
        try await Task.detached { try Crypto.authSecret(email, password) }.value
    }

    private func clean(_ email: String) -> String {
        email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    /// Giris (e-posta ya da telefon). Ikinci adim gerekiyorsa TwoFactorStep doner.
    func login(_ idText: String, _ password: String) async throws -> TwoFactorStep? {
        var email = clean(idText)
        if !email.contains("@") {
            let r = try await Net.call("POST", "/api/auth/lookup", ["phone": idText.trimmingCharacters(in: .whitespaces)])
            email = clean(r.str("email"))
        }
        let s = try await secret(email, password)
        let (status, data) = try await Net.request("POST", "/api/auth/login", json: ["email": email, "password": s])
        let j = (try? JSONSerialization.jsonObject(with: data)) as? JSON ?? [:]
        if status == 202 || j.bool("twoFactor") {
            return TwoFactorStep(challengeId: j.str("challengeId"), needsPhone: j.bool("needsPhone"), password: password)
        }
        try await completeSignIn(j, password)
        return nil
    }

    func finishTwoFactor(_ step: TwoFactorStep, _ emailCode: String, _ phoneCode: String) async throws {
        var body: JSON = ["challengeId": step.challengeId, "emailCode": emailCode]
        if step.needsPhone { body["phoneCode"] = phoneCode }
        let r = try await Net.call("POST", "/api/auth/login/2fa", body)
        try await completeSignIn(r, step.password)
    }

    func register(email: String, password: String, name: String, phone: String) async throws {
        let e = clean(email)
        let s = try await secret(e, password)
        let identity = Crypto.newIdentity()
        let der = identity.derRepresentation
        let enc = try await Task.detached { try Crypto.wrapPrivateKey(password, der) }.value
        try await Net.call("POST", "/api/auth/register", [
            "email": e, "password": s, "name": name, "phone": phone,
            "publicKey": Crypto.publicB64(identity), "encPrivateKey": enc,
        ])
    }

    func resend(_ email: String) async throws {
        try await Net.call("POST", "/api/auth/resend", ["email": clean(email)])
    }

    func verify(_ email: String, _ password: String, _ code: String) async throws {
        let r = try await Net.call("POST", "/api/auth/verify", ["email": clean(email), "code": code])
        try await completeSignIn(r, password)
    }

    // MARK: - Kurtarma
    func createRecoveryKey() async throws -> String {
        guard let p = priv else { throw Failure(message: "Oturum yok") }
        let key = Crypto.newRecoveryKey()
        let der = p.derRepresentation
        let normalized = Crypto.normalizeRecoveryKey(key)
        let backup = try await Task.detached { try Crypto.wrapPrivateKey(normalized, der) }.value
        try await Net.call("PUT", "/api/me/recovery", ["recoveryBackup": backup])
        setUser(["hasRecovery": true])
        return key
    }

    func recoverRequest(_ email: String) async throws {
        try await Net.call("POST", "/api/auth/recover/request", ["email": clean(email)])
    }

    func recoverCheck(_ email: String, _ code: String) async throws -> (String, String?) {
        let r = try await Net.call("POST", "/api/auth/recover/check", ["email": clean(email), "code": code])
        return (r.str("token"), r.optStr("recoveryBackup"))
    }

    /// recoveryKey doluysa kimlik korunur; bossa yeni kimlik uretilir ve eski mesajlar okunamaz.
    func recoverFinish(email: String, token: String, backup: String?, newPassword: String, recoveryKey: String) async throws {
        let e = clean(email)
        var body: JSON = ["token": token]
        let der: Data
        if !recoveryKey.isEmpty, let b = backup {
            let normalized = Crypto.normalizeRecoveryKey(recoveryKey)
            do {
                der = try await Task.detached { try Crypto.unwrapPrivateKey(normalized, b) }.value.derRepresentation
            } catch {
                throw Failure(message: "Kurtarma anahtarı hatalı.")
            }
        } else {
            let identity = Crypto.newIdentity()
            der = identity.derRepresentation
            body["publicKey"] = Crypto.publicB64(identity)
        }
        let finalKey = der
        let enc: String = try await Task.detached { try Crypto.wrapPrivateKey(newPassword, finalKey) }.value
        body["encPrivateKey"] = enc
        body["password"] = try await secret(e, newPassword)
        let r = try await Net.call("POST", "/api/auth/recover/finish", body)
        try await completeSignIn(r, newPassword)
    }

    func logout(_ reason: String? = nil) {
        CallManager.shared.shutdown()
        stopLive()
        stack = []
        tab = 0
        shareItems = []
        shareText = nil
        chatsLoaded = false
        let old = socket
        socket = nil
        old?.cancel(with: .goingAway, reason: nil)
        connected = false
        Vault.clear("session")
        Vault.clear("extras")
        Net.token = nil
        priv = nil
        chatKeys = [:]
        userJSON = [:]
        chats = []
        messages = [:]
        reactions = [:]
        votes = [:]
        extras = Extras()
        openChatId = nil
        me = nil
        notice = reason
    }

    func fail(_ error: Error) {
        if let f = error as? Failure, f.status == 401, me != nil, f.message.contains("unauthorized") {
            logout("Oturum süresi doldu, tekrar giriş yap.")
            return
        }
        notice = error.localizedDescription
    }

    /// Hata gosteren kisa yol.
    func run(_ work: @escaping @MainActor () async throws -> Void) {
        Task {
            do { try await work() } catch { fail(error) }
        }
    }

    // MARK: - Profil ve ayarlar
    func updateProfile(name: String, about: String, phone: String) async throws {
        let r = try await Net.call("PUT", "/api/me", ["name": name, "about": about, "phone": phone])
        setUser(r)
    }

    func setAvatar(_ jpeg: Data?) async throws {
        if let d = jpeg {
            let r = try await Net.upload("PUT", "/api/me/avatar", d)
            setUser(["avatarV": r.int("avatarV")])
        } else {
            try await Net.call("DELETE", "/api/me/avatar")
            setUser(["avatarV": 0])
        }
    }

    private func passwordSecret(_ password: String) async throws -> String {
        guard let m = me else { throw Failure(message: "Oturum yok") }
        return try await secret(clean(m.email), password)
    }

    func setTwoFactor(_ on: Bool, _ password: String) async throws {
        let s = try await passwordSecret(password)
        try await Net.call("PUT", "/api/me/security", ["twoFactor": on, "password": s])
        setUser(["twoFactor": on])
    }

    func deleteAccount(_ password: String) async throws {
        let s = try await passwordSecret(password)
        try await Net.call("DELETE", "/api/me", ["password": s])
        logout("Hesabın silindi.")
    }

    // MARK: - Sohbetler
    func refreshChats() async {
        if me == nil { return }
        do {
            let r = try await Net.call("GET", "/api/chats")
            chats = r.list("chats").map { Chat($0) }
            chatsLoaded = true
            Task { await syncNamesIfNeeded() }
            for c in chats { _ = chatKey(c) }
        } catch let f as Failure where f.status == 401 {
            logout("Oturum süresi doldu, tekrar giriş yap.")
        } catch {
            // ag yok: eldeki liste kalir
        }
    }

    func chat(_ id: String) -> Chat? { chats.first { $0.id == id } }

    private func chatKey(_ c: Chat) -> SymmetricKey? {
        if let k = chatKeys[c.id] { return k }
        guard let p = priv, let m = me else { return nil }
        var pub = c.wrappedByPublicKey
        if c.wrappedBy == m.id {
            pub = m.publicKey
        } else if let w = c.members.first(where: { $0.id == c.wrappedBy }) {
            pub = w.publicKey
        }
        guard let k = try? Crypto.unwrapChatKey(p, pub, c.wrappedKey) else { return nil }
        chatKeys[c.id] = k
        return k
    }

    func other(_ c: Chat) -> Member? { c.members.first { $0.id != me?.id } }

    func title(_ c: Chat) -> String {
        if c.isGroup { return c.name.isEmpty ? "Grup" : c.name }
        return other(c)?.name ?? "Silinmiş kullanıcı"
    }

    func senderName(_ chatId: String, _ userId: String) -> String {
        if userId == me?.id { return me?.name ?? "Sen" }
        return chat(chatId)?.members.first { $0.id == userId }?.name ?? "Eski üye"
    }

    func isAdmin(_ c: Chat) -> Bool { c.members.first { $0.id == me?.id }?.role == "admin" }

    /// Tum sohbetlerdeki kisiler (grup kurma, gizlilik listesi vb.)
    var contacts: [Person] {
        var seen: [String: Person] = [:]
        for c in chats {
            for m in c.members where m.id != me?.id { seen[m.id] = m.person }
        }
        return seen.values.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    func searchUsers(_ q: String) async throws -> [Person] {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "@.-_")
        let enc = q.trimmingCharacters(in: .whitespaces).addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
        let r = try await Net.call("GET", "/api/users/search?q=" + enc)
        return r.list("users").map { person($0) }
    }

    func userById(_ id: String) async throws -> Person {
        let enc = id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        let r = try await Net.call("GET", "/api/users/" + enc)
        guard let u = r.obj("user") else { throw Failure(message: "Bulunamadı.") }
        return person(u)
    }

    private func person(_ u: JSON) -> Person {
        Person(id: u.str("id"), name: Names.show(u.str("id"), u.str("name")), about: u.str("about"), publicKey: u.str("publicKey"), avatarV: u.int("avatarV"))
    }

    func openDirect(_ u: Person) async throws -> String {
        if let c = chats.first(where: { !$0.isGroup && $0.members.contains { $0.id == u.id } }) { return c.id }
        guard let m = me, let p = priv else { throw Failure(message: "Oturum yok") }
        let key = Crypto.random(32)
        let mine = try Crypto.wrapChatKey(p, m.publicKey, key)
        let theirs = try Crypto.wrapChatKey(p, u.publicKey, key)
        let members: [JSON] = [["userId": u.id, "wrappedKey": theirs]]
        let r = try await Net.call("POST", "/api/chats", ["type": "direct", "myWrappedKey": mine, "members": members])
        await refreshChats()
        return r.str("chatId")
    }

    @discardableResult
    func createGroup(_ name: String, _ users: [Person]) async throws -> String {
        guard let m = me, let p = priv else { throw Failure(message: "Oturum yok") }
        let key = Crypto.random(32)
        let mine = try Crypto.wrapChatKey(p, m.publicKey, key)
        var members: [JSON] = []
        for u in users {
            members.append(["userId": u.id, "wrappedKey": try Crypto.wrapChatKey(p, u.publicKey, key)])
        }
        let r = try await Net.call("POST", "/api/chats", ["type": "group", "name": name, "myWrappedKey": mine, "members": members])
        await refreshChats()
        return r.str("chatId")
    }

    func addMember(_ chatId: String, _ userId: String, _ publicKey: String) async throws {
        guard let c = chat(chatId), let k = chatKey(c), let p = priv else { throw Failure(message: "Sohbet anahtarı yok") }
        let raw = k.withUnsafeBytes { Data($0) }
        let wrapped = try Crypto.wrapChatKey(p, publicKey, raw)
        try await Net.call("POST", "/api/chats/\(chatId)/members", ["userId": userId, "wrappedKey": wrapped])
        await refreshChats()
    }

    func removeMember(_ chatId: String, _ userId: String) async throws {
        try await Net.call("DELETE", "/api/chats/\(chatId)/members/\(userId)")
        await refreshChats()
    }

    func leaveChat(_ chatId: String) async throws {
        try await Net.call("DELETE", "/api/chats/\(chatId)/members/me")
        dropChat(chatId)
    }

    private func dropChat(_ id: String) {
        chats.removeAll { $0.id == id }
        messages[id] = nil
        chatKeys[id] = nil
    }

    func renameGroup(_ chatId: String, _ name: String) async throws {
        try await Net.call("PUT", "/api/chats/\(chatId)", ["name": name])
        await refreshChats()
    }

    func setGroupAvatar(_ chatId: String, _ jpeg: Data) async throws {
        try await Net.upload("PUT", "/api/chats/\(chatId)/avatar", jpeg)
        await refreshChats()
    }

    func setTtl(_ chatId: String, _ seconds: Int) {
        run {
            try await Net.call("PUT", "/api/chats/\(chatId)/ttl", ["seconds": seconds])
            await self.refreshChats()
        }
    }

    func safetyCode(_ c: Chat) -> String {
        guard let m = me, let o = other(c) else { return "" }
        return Crypto.safetyCode(m.publicKey, o.publicKey)
    }

    // MARK: - Cozme
    func decode(_ raw: JSON) -> Msg {
        let num = raw.int("id")
        let chatId = raw.str("chatId")
        let sender = raw.str("senderId")
        let clientId = raw.str("clientId")
        var msg = Msg(key: clientId.isEmpty ? "s\(num)" : clientId + sender, num: num, chatId: chatId, senderId: sender,
                      createdAt: raw.dbl("createdAt"), text: "", kind: .unreadable, status: 1, clientId: clientId)
        msg.edited = raw.dbl("editedAt") > 0
        msg.once = raw.bool("once")
        msg.openedAt = raw.dbl("openedAt")
        if raw.dbl("deletedAt") > 0 {
            msg.kind = .deleted
            msg.text = "Bu mesaj silindi"
            return msg
        }
        guard let c = chat(chatId), let key = chatKey(c),
              let plain = try? Crypto.decrypt(key, chatId, sender, raw.str("iv"), raw.str("ct")),
              let j = (try? JSONSerialization.jsonObject(with: plain)) as? JSON else {
            msg.text = "Şifresi çözülemedi"
            return msg
        }
        apply(j, &msg)
        return msg
    }

    private func apply(_ j: JSON, _ msg: inout Msg) {
        if let re = j.obj("re") { msg.reply = ReplyRef(id: re.int("id"), who: re.str("who"), text: re.str("text")) }
        switch j.str("t") {
        case "file":
            let f = FileInfo(id: j.str("id"), name: j.str("name"), mime: j.str("mime"), size: j.int("size"), sha: j.str("sha"), dur: j.int("dur"))
            msg.kind = .file(f)
            msg.text = fileLabel(f)
        case "poll":
            let q = j.str("q")
            msg.kind = .poll(q: q, options: j["o"] as? [String] ?? [], multi: j.bool("multi"))
            msg.text = "Anket: " + q
        case "loc":
            let until = j.dbl("until")
            msg.kind = .loc(lat: j.dbl("lat"), lon: j.dbl("lon"), until: until)
            msg.text = until > 0 ? "Canlı konum" : "Konum"
        case "code":
            msg.kind = .code(j.str("c"))
            msg.text = j.str("c")
        case "todo":
            let q = j.str("q")
            msg.kind = .todo(title: q, items: j["o"] as? [String] ?? [])
            msg.text = "Liste: " + q
        case "todoadd":
            msg.kind = .todoAdd(ref: j.int("ref"), text: j.str("x"))
            msg.text = "Listeye eklendi: " + j.str("x")
        default:
            msg.kind = .text
            msg.text = j.str("text")
        }
    }

    func preview(_ c: Chat) -> String {
        if let d = extras.drafts[c.id], !d.isEmpty { return "Taslak: " + d }
        guard let last = c.last else { return "Sohbet başladı" }
        let m = decode(last)
        var who = ""
        if m.senderId == me?.id {
            who = "Sen: "
        } else if c.isGroup {
            who = (senderName(c.id, m.senderId).split(separator: " ").first.map(String.init) ?? "") + ": "
        }
        if m.once { return who + "Tek seferlik fotoğraf" }
        return who + m.text
    }

    // MARK: - Mesajlar
    private func absorb(_ raw: JSON) {
        let num = raw.int("id")
        if raw["reactions"] != nil {
            var r: [String: String] = [:]
            for x in raw.list("reactions") { r[x.str("userId")] = x.str("emoji") }
            reactions[num] = r
        }
        if raw["votes"] != nil {
            var v: [String: [Int]] = [:]
            for x in raw.list("votes") { v[x.str("userId")] = (x["options"] as? [NSNumber] ?? []).map { $0.intValue } }
            votes[num] = v
        }
    }

    private func upsert(_ m: Msg) {
        var list = messages[m.chatId] ?? []
        let i = list.firstIndex { old in
            (m.num != 0 && old.num == m.num) || (!m.clientId.isEmpty && old.clientId == m.clientId && old.senderId == m.senderId)
        }
        if let i = i { list[i] = m } else { list.append(m) }
        list.sort { a, b in
            let x = a.num == 0 ? Int.max : a.num
            let y = b.num == 0 ? Int.max : b.num
            return x == y ? a.createdAt < b.createdAt : x < y
        }
        messages[m.chatId] = list
    }

    private func applyServer(_ raw: JSON) {
        let chatId = raw.str("chatId")
        if chat(chatId) == nil { return }
        upsert(decode(raw))
        if let i = chats.firstIndex(where: { $0.id == chatId }), chats[i].last?.int("id") == raw.int("id") {
            chats[i].last = raw
        }
    }

    func loadMessages(_ chatId: String, older: Bool = false) async {
        var path = "/api/chats/\(chatId)/messages?limit=50"
        if older, let first = messages[chatId]?.first(where: { $0.num > 0 }) { path += "&before=\(first.num)" }
        do {
            let r = try await Net.call("GET", path)
            let wasEmpty = messages[chatId] == nil
            for raw in r.list("messages") {
                absorb(raw)
                upsert(decode(raw))
            }
            if older || wasEmpty { hasMore[chatId] = r.bool("hasMore") }
            if messages[chatId] == nil { messages[chatId] = [] }
        } catch {
            fail(error)
        }
    }

    func markRead(_ chatId: String) {
        guard let m = me, let i = chats.firstIndex(where: { $0.id == chatId }),
              let last = messages[chatId]?.last(where: { $0.num > 0 })?.num else { return }
        let mine = chats[i].members.first { $0.id == m.id }?.lastReadId ?? 0
        if last <= mine && chats[i].unread == 0 { return }
        chats[i].unread = 0
        if let k = chats[i].members.firstIndex(where: { $0.id == m.id }) { chats[i].members[k].lastReadId = max(mine, last) }
        Task { _ = try? await Net.call("POST", "/api/chats/\(chatId)/read", ["upTo": last]) }
    }

    func readByAll(_ m: Msg) -> Bool {
        guard m.num > 0, let c = chat(m.chatId) else { return false }
        let others = c.members.filter { $0.id != me?.id }
        return !others.isEmpty && others.allSatisfy { $0.lastReadId >= m.num }
    }

    // MARK: - Gonderme
    private func encrypted(_ chatId: String, _ payload: JSON) throws -> (String, String) {
        guard let m = me, let c = chat(chatId), let key = chatKey(c) else { throw Failure(message: "Bu sohbetin anahtarı bulunamadı.") }
        let plain = try JSONSerialization.data(withJSONObject: payload)
        return try Crypto.encrypt(key, chatId, m.id, plain)
    }

    private func pending(_ chatId: String, _ cid: String, _ payload: JSON) -> Msg {
        var m = Msg(key: cid + (me?.id ?? ""), num: 0, chatId: chatId, senderId: me?.id ?? "",
                    createdAt: Date().timeIntervalSince1970 * 1000, text: "", kind: .text, status: 0, clientId: cid)
        apply(payload, &m)
        return m
    }

    @discardableResult
    private func post(_ chatId: String, _ cid: String, _ payload: JSON, kind: String, once: String?) async -> Int {
        do {
            let (iv, ct) = try encrypted(chatId, payload)
            var req: JSON = ["clientId": cid, "iv": iv, "ct": ct, "kind": kind]
            if let o = once { req["once"] = o }
            let r = try await Net.call("POST", "/api/chats/\(chatId)/messages", req)
            guard let raw = r.obj("message") else { return 0 }
            upsert(decode(raw))
            if let i = chats.firstIndex(where: { $0.id == chatId }) { chats[i].last = raw }
            return raw.int("id")
        } catch {
            markFailed(chatId, cid)
            fail(error)
            return 0
        }
    }

    private func markFailed(_ chatId: String, _ cid: String) {
        if var m = messages[chatId]?.first(where: { $0.clientId == cid && $0.senderId == me?.id }) {
            m.status = 2
            upsert(m)
        }
    }

    func send(_ chatId: String, _ payload: JSON) {
        let cid = UUID().uuidString.lowercased()
        upsert(pending(chatId, cid, payload))
        Task { await post(chatId, cid, payload, kind: "text", once: nil) }
    }

    private func textPayload(_ text: String, _ reply: ReplyRef?) -> JSON {
        var p: JSON = ["t": "text", "text": text]
        if let r = reply { p["re"] = ["id": r.id, "who": r.who, "text": r.text] as JSON }
        return p
    }

    func sendText(_ chatId: String, _ text: String, reply: ReplyRef? = nil) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { return }
        send(chatId, textPayload(t, reply))
    }

    func replyRef(_ m: Msg) -> ReplyRef {
        ReplyRef(id: m.num, who: m.senderId == me?.id ? (me?.name ?? "Sen") : (chat(m.chatId)?.members.first { $0.id == m.senderId }?.profileName ?? "Eski üye"), text: String(m.text.prefix(120)))
    }

    func retry(_ m: Msg) {
        if !m.isPlainText { return }
        var again = m
        again.status = 0
        upsert(again)
        let payload = textPayload(m.text, m.reply)
        Task { await post(m.chatId, m.clientId, payload, kind: "text", once: nil) }
    }

    func edit(_ m: Msg, _ newText: String) {
        let t = newText.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty || m.num == 0 || m.senderId != me?.id || !m.isPlainText || t == m.text { return }
        run {
            let (iv, ct) = try self.encrypted(m.chatId, self.textPayload(t, m.reply))
            let r = try await Net.call("PUT", "/api/chats/\(m.chatId)/messages/\(m.num)", ["iv": iv, "ct": ct])
            if let raw = r.obj("message") { self.applyServer(raw) }
        }
    }

    func delete(_ m: Msg) {
        if m.num == 0 || m.senderId != me?.id { return }
        run {
            let r = try await Net.call("DELETE", "/api/chats/\(m.chatId)/messages/\(m.num)")
            if let raw = r.obj("message") { self.applyServer(raw) } else { await self.loadMessages(m.chatId) }
            await self.refreshChats()
        }
    }

    func pin(_ chatId: String, _ num: Int?) {
        run {
            var body: JSON = ["messageId": NSNull()]
            if let n = num { body["messageId"] = n }
            try await Net.call("PUT", "/api/chats/\(chatId)/pin", body)
            if let i = self.chats.firstIndex(where: { $0.id == chatId }) { self.chats[i].pinned = num ?? 0 }
        }
    }

    func react(_ m: Msg, _ emoji: String?) {
        guard m.num > 0, let uid = me?.id else { return }
        run {
            var body: JSON = ["emoji": NSNull()]
            if let e = emoji { body["emoji"] = e }
            try await Net.call("PUT", "/api/chats/\(m.chatId)/messages/\(m.num)/reaction", body)
            var r = self.reactions[m.num] ?? [:]
            r[uid] = emoji
            self.reactions[m.num] = r
        }
    }

    func vote(_ m: Msg, _ options: [Int]) {
        guard m.num > 0, let uid = me?.id else { return }
        let old = votes[m.num]
        var v = old ?? [:]
        v[uid] = options.isEmpty ? nil : options
        votes[m.num] = v
        Task {
            do {
                try await Net.call("PUT", "/api/chats/\(m.chatId)/messages/\(m.num)/vote", ["options": options])
            } catch {
                votes[m.num] = old
                fail(error)
            }
        }
    }

    func forward(_ m: Msg, to target: String) {
        if m.once { return }
        switch m.kind {
        case .poll(let q, let options, let multi): send(target, ["t": "poll", "q": q, "o": options, "multi": multi])
        case .loc(let lat, let lon, _): send(target, ["t": "loc", "lat": lat, "lon": lon])
        case .code(let c): send(target, ["t": "code", "c": c])
        case .todo(let title, let items):
            var all = items
            for x in messages[m.chatId] ?? [] {
                if case .todoAdd(let ref, let text) = x.kind, ref == m.num { all.append(text) }
            }
            send(target, ["t": "todo", "q": title, "o": all])
        case .file(let f):
            run {
                let url = try await self.fetchFile(m.chatId, f)
                let data = try Data(contentsOf: url)
                self.sendFile(target, data, name: f.name, mime: f.mime, dur: f.dur)
            }
        case .text: sendText(target, m.text)
        case .todoAdd, .deleted, .unreadable: break
        }
    }

    /// Mesaji secilen tum sohbetlere iletir; dosyalar sirayla gider, bellek tasmaz.
    func forwardMany(_ m: Msg, to targets: [String]) {
        if m.once { return }
        if case .file(let f) = m.kind {
            run {
                let url = try await self.fetchFile(m.chatId, f)
                let data = try Data(contentsOf: url)
                for t in targets {
                    await self.sendFile(t, data, name: f.name, mime: f.mime, dur: f.dur)?.value
                }
            }
        } else {
            for t in targets { forward(m, to: t) }
        }
    }

    // MARK: - Dosyalar
    @discardableResult
    func sendFile(_ chatId: String, _ data: Data, name: String, mime: String, dur: Int = 0, once: Bool = false) -> Task<Void, Never>? {
        if data.isEmpty { notice = "Dosya okunamadı."; return nil }
        if data.count > maxFileBytes { notice = "Dosya çok büyük (en fazla 25 MB)."; return nil }
        guard let c = chat(chatId), let key = chatKey(c) else { notice = "Bu sohbetin anahtarı bulunamadı."; return nil }
        let cid = UUID().uuidString.lowercased()
        var meta: JSON = ["t": "file", "id": "", "name": name, "mime": mime, "size": data.count, "sha": ""]
        if dur > 0 { meta["dur"] = dur }
        var shown = pending(chatId, cid, meta)
        shown.once = once
        upsert(shown)
        let base = meta
        return Task {
            var info = base
            do {
                let blob = try Crypto.encryptFile(key, chatId, data)
                let sha = Crypto.sha512Hex(blob)
                let up = try await Net.upload("POST", "/api/chats/\(chatId)/files", blob, headers: ["x-sha512": sha])
                let fileId = up.str("fileId")
                info["id"] = fileId
                info["sha"] = sha
                if once { info["once"] = true }
                await post(chatId, cid, info, kind: "file", once: once ? fileId : nil)
            } catch {
                markFailed(chatId, cid)
                fail(error)
            }
        }
    }

    /// Baska uygulamadan gelen dosyayi yollar.
    @discardableResult
    func sendLocalFile(_ chatId: String, _ url: URL) -> Task<Void, Never>? {
        guard let data = try? Data(contentsOf: url) else {
            notice = "Dosya okunamadı."
            return nil
        }
        let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
        return sendFile(chatId, data, name: url.lastPathComponent, mime: mime)
    }

    /// Dosyayi indirir, SHA-512 dogrular, cozer ve onbellege yazar.
    func fetchFile(_ chatId: String, _ f: FileInfo) async throws -> URL {
        let dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("dl")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let cleaned: [Character] = f.name.map { (ch: Character) -> Character in
            (ch.isLetter || ch.isNumber || ch == "." || ch == "-") ? ch : "_"
        }
        let safe = String(cleaned.suffix(60))
        let url = dir.appendingPathComponent(String(f.id.prefix(8)) + "_" + safe)
        if let have = try? Data(contentsOf: url), have.count == f.size { return url }
        let plain = try await download(chatId, f)
        try plain.write(to: url, options: .atomic)
        return url
    }

    private func download(_ chatId: String, _ f: FileInfo) async throws -> Data {
        guard let c = chat(chatId), let key = chatKey(c) else { throw Failure(message: "Sohbet anahtarı yok") }
        let blob = try await Net.data("/api/files/\(f.id)")
        if Crypto.sha512Hex(blob) != f.sha { throw Failure(message: "Dosya özeti uyuşmuyor, dosya bozulmuş.") }
        return try Crypto.decryptFile(key, chatId, blob)
    }

    /// Tek seferlik foto: diske yazmaz, sunucuya "acildi" der.
    func openOnce(_ m: Msg) async throws -> Data {
        guard let f = m.file else { throw Failure(message: "Dosya yok") }
        let plain = try await download(m.chatId, f)
        let r = try await Net.call("POST", "/api/chats/\(m.chatId)/messages/\(m.num)/opened")
        if let raw = r.obj("message") { applyServer(raw) }
        return plain
    }

    // MARK: - Zamanlanmis
    func schedule(_ chatId: String, _ text: String, _ at: Date) async throws {
        let (iv, ct) = try encrypted(chatId, textPayload(text, nil))
        let when = Int64(at.timeIntervalSince1970 * 1000)
        try await Net.call("POST", "/api/chats/\(chatId)/scheduled",
                           ["clientId": UUID().uuidString.lowercased(), "iv": iv, "ct": ct, "sendAt": when])
    }

    func scheduled(_ chatId: String) async throws -> [(Int, String, Double)] {
        guard let m = me, let c = chat(chatId), let key = chatKey(c) else { return [] }
        let r = try await Net.call("GET", "/api/chats/\(chatId)/scheduled")
        var out: [(Int, String, Double)] = []
        for o in r.list("scheduled") {
            var text = "?"
            if let plain = try? Crypto.decrypt(key, chatId, m.id, o.str("iv"), o.str("ct")),
               let j = (try? JSONSerialization.jsonObject(with: plain)) as? JSON {
                text = j.str("text")
            }
            out.append((o.int("id"), text, o.dbl("sendAt")))
        }
        return out
    }

    func cancelScheduled(_ chatId: String, _ id: Int) async throws {
        try await Net.call("DELETE", "/api/chats/\(chatId)/scheduled/\(id)")
    }

    // MARK: - Canli konum (yalnizca uygulama acikken guncellenir)
    func startLive(_ chatId: String, minutes: Int) {
        stopLive()
        liveChatId = chatId
        let until = (Date().timeIntervalSince1970 + Double(minutes * 60)) * 1000
        liveTask = Task {
            guard let first = await Locator.shared.current() else {
                notice = "Konum alınamadı."
                liveChatId = nil
                return
            }
            let cid = UUID().uuidString.lowercased()
            var payload: JSON = ["t": "loc", "lat": first.0, "lon": first.1, "until": Int64(until)]
            upsert(pending(chatId, cid, payload))
            let num = await post(chatId, cid, payload, kind: "text", once: nil)
            while num > 0 && !Task.isCancelled && Date().timeIntervalSince1970 * 1000 < until {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                if Task.isCancelled { break }
                guard let p = await Locator.shared.current() else { continue }
                payload["lat"] = p.0
                payload["lon"] = p.1
                do {
                    let (iv, ct) = try encrypted(chatId, payload)
                    let r = try await Net.call("PUT", "/api/chats/\(chatId)/messages/\(num)", ["iv": iv, "ct": ct])
                    if let raw = r.obj("message") { applyServer(raw) }
                } catch let f as Failure where f.status == 403 || f.status == 404 || f.status == 409 {
                    break
                } catch {
                    // gecici ag hatasi
                }
            }
            if !Task.isCancelled { liveChatId = nil }
        }
    }

    func stopLive() {
        liveTask?.cancel()
        liveTask = nil
        liveChatId = nil
    }

    // MARK: - Yildiz, taslak, kilit
    func isStarred(_ m: Msg) -> Bool { extras.stars.contains { $0.chatId == m.chatId && $0.num == m.num } }

    func toggleStar(_ m: Msg) {
        if isStarred(m) {
            extras.stars.removeAll { $0.chatId == m.chatId && $0.num == m.num }
        } else if let c = chat(m.chatId) {
            extras.stars.insert(Star(chatId: m.chatId, num: m.num, chatName: title(c), sender: senderName(m.chatId, m.senderId),
                                     text: String(m.text.prefix(500)), at: m.createdAt), at: 0)
        }
        saveExtras()
    }

    func setDraft(_ chatId: String, _ text: String) {
        extras.drafts[chatId] = text.isEmpty ? nil : text
        saveExtras()
    }

    func isLocked(_ chatId: String) -> Bool { extras.locked.contains(chatId) }

    private func pinHash(_ pin: String, _ salt: String) -> String {
        var d = Data((salt + ":" + pin).utf8)
        for _ in 0..<20_000 { d = Data(SHA256.hash(data: d)) }
        return d.base64EncodedString()
    }

    func setPin(_ pin: String) {
        let salt = Crypto.random(16).base64EncodedString()
        extras.pin = salt + "|" + pinHash(pin, salt)
        saveExtras()
    }

    func checkPin(_ pin: String) -> Bool {
        let p = extras.pin.split(separator: "|").map(String.init)
        return p.count == 2 && pinHash(pin, p[0]) == p[1]
    }

    func setLocked(_ chatId: String, _ on: Bool) {
        extras.locked.removeAll { $0 == chatId }
        if on { extras.locked.append(chatId) }
        saveExtras()
    }

    // MARK: - WebSocket
    func connect() {
        if me == nil || socket != nil { return }
        guard let url = URL(string: server.replacingOccurrences(of: "https://", with: "wss://") + "/ws") else { return }
        let ws = URLSession.shared.webSocketTask(with: url)
        socket = ws
        ws.resume()
        wsSend(["type": "auth", "token": Net.token ?? ""])
        Task {
            while socket === ws {
                do {
                    let message = try await ws.receive()
                    if socket !== ws { break }
                    if case .string(let s) = message { handle(s) }
                } catch {
                    break
                }
            }
            if socket === ws {
                socket = nil
                connected = false
                try? await Task.sleep(nanoseconds: backoff * 1_000_000_000)
                backoff = min(backoff * 2, 30)
                connect()
            }
        }
        Task {
            while socket === ws {
                try? await Task.sleep(nanoseconds: 25_000_000_000)
                if socket === ws { wsSend(["type": "ping"]) }
            }
        }
    }

    /// Uygulama on plana donunce baglantiyi tazele.
    func resume() {
        if me == nil { return }
        // Arama surerken calisan baglantiyi koparma (grup odasindan dusmeyelim)
        if CallManager.shared.inCall && socket != nil && connected { return }
        let old = socket
        socket = nil
        old?.cancel(with: .goingAway, reason: nil)
        connected = false
        backoff = 1
        connect()
    }

    func sendSignal(_ j: JSON) { wsSend(j) }

    private func wsSend(_ j: JSON) {
        guard let d = try? JSONSerialization.data(withJSONObject: j), let s = String(data: d, encoding: .utf8) else { return }
        socket?.send(.string(s)) { _ in }
    }

    func sendTyping(_ chatId: String) {
        if Date().timeIntervalSince(lastTypingSent) < 3 { return }
        lastTypingSent = Date()
        wsSend(["type": "typing", "chatId": chatId])
    }

    private func handle(_ text: String) {
        guard let j = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? JSON else { return }
        switch j.str("type") {
        case "ready":
            connected = true
            backoff = 1
            CallManager.shared.onReconnect()
            Task {
                await refreshChats()
                if let id = openChatId { await loadMessages(id) }
            }
        case "auth_error": logout("Oturum süresi doldu, tekrar giriş yap.")
        case "banned": logout("Hesabın resmi hesap tarafından banlandı.")
        case "message":
            if let raw = j.obj("message") { incoming(raw) }
        case "message_edit", "message_delete", "message_opened":
            if let raw = j.obj("message") { applyServer(raw) }
        case "reaction":
            let num = j.int("messageId")
            var r = reactions[num] ?? [:]
            r[j.str("userId")] = j.optStr("emoji")
            reactions[num] = r
        case "poll_vote":
            let num = j.int("messageId")
            let opts = (j["options"] as? [NSNumber] ?? []).map { $0.intValue }
            var v = votes[num] ?? [:]
            v[j.str("userId")] = opts.isEmpty ? nil : opts
            votes[num] = v
        case "broadcast": notice = "VatsaBun duyurusu: " + j.str("text")
        case "messages_expired":
            let id = j.str("chatId")
            let ids = Set((j["ids"] as? [NSNumber] ?? []).map { $0.intValue })
            messages[id] = messages[id]?.filter { !ids.contains($0.num) }
            Task { await refreshChats() }
        case "pin":
            if let i = chats.firstIndex(where: { $0.id == j.str("chatId") }) { chats[i].pinned = j.int("messageId") }
        case "chat_ttl":
            if let i = chats.firstIndex(where: { $0.id == j.str("chatId") }) { chats[i].ttl = j.int("ttl") }
        case "chat_updated", "profile_updated": Task { await refreshChats() }
        case "chat_removed": dropChat(j.str("chatId"))
        case "read":
            if let i = chats.firstIndex(where: { $0.id == j.str("chatId") }),
               let k = chats[i].members.firstIndex(where: { $0.id == j.str("userId") }) {
                chats[i].members[k].lastReadId = max(chats[i].members[k].lastReadId, j.int("upTo"))
            }
        case "typing": typing[j.str("chatId") + "|" + j.str("userId")] = Date()
        case "presence":
            let uid = j.str("userId")
            let on = j.bool("online")
            for i in chats.indices {
                if let k = chats[i].members.firstIndex(where: { $0.id == uid }) { chats[i].members[k].online = on }
            }
        case "status_updated": statusTick += 1
        case "community_updated", "community_request": commTick += 1
        case "channel_post", "channel_post_deleted", "channel_deleted": channelTick += 1
        case "call", "gcall":
            CallManager.shared.onSignal(j)
        default: break
        }
    }

    private func incoming(_ raw: JSON) {
        let chatId = raw.str("chatId")
        Task {
            if chat(chatId) == nil { await refreshChats() }
            guard chat(chatId) != nil else { return }
            upsert(decode(raw))
            guard let i = chats.firstIndex(where: { $0.id == chatId }) else { return }
            chats[i].last = raw
            if openChatId == chatId {
                markRead(chatId)
            } else if raw.str("senderId") != me?.id {
                chats[i].unread += 1
            }
            if raw.str("senderId") != me?.id && !isLocked(chatId) && UIApplication.shared.applicationState != .active {
                localNotify(title: title(chats[i]), body: "Yeni mesaj")
            }
            let c = chats.remove(at: i)
            chats.insert(c, at: 0)
        }
    }
}

// MARK: - Bildirim ve paylasim
extension Store {
    func localNotify(title: String, body: String) {
        if UIApplication.shared.applicationState == .active { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = UNNotificationSound.default
        let request = UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    /// Arka plana gecince iOS'un verdigi kisa sure boyunca baglanti acik kalsin.
    func wentBackground() {
        var id = UIBackgroundTaskIdentifier.invalid
        id = UIApplication.shared.beginBackgroundTask {
            UIApplication.shared.endBackgroundTask(id)
            id = .invalid
        }
        Task {
            try? await Task.sleep(nanoseconds: 25_000_000_000)
            if id != .invalid {
                UIApplication.shared.endBackgroundTask(id)
                id = .invalid
            }
        }
    }

    func receiveShared(_ url: URL) {
        if me == nil { return }
        // vatsabun://share?text=...  (Kestirmeler ile paylas menusunden link gondermek icin)
        if url.scheme?.lowercased() == "vatsabun" {
            let parts = URLComponents(url: url, resolvingAgainstBaseURL: false)
            let text = parts?.queryItems?.first(where: { $0.name == "text" })?.value ?? ""
            if !text.isEmpty { shareText = String(text.prefix(4000)) }
            return
        }
        if !url.isFileURL { return }
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("shared-" + UUID().uuidString)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let copy = folder.appendingPathComponent(url.lastPathComponent)
        do {
            try FileManager.default.copyItem(at: url, to: copy)
            shareItems.append(copy)
        } catch {
            notice = "Dosya alınamadı."
        }
    }

    func togglePick(_ picked: [String], _ id: String, max: Int) -> [String] {
        if picked.contains(id) { return picked.filter { $0 != id } }
        if picked.count >= max {
            notice = "En fazla \(max) sohbet seçebilirsin."
            return picked
        }
        return picked + [id]
    }

    func clearShare() {
        shareItems = []
        shareText = nil
    }

    /// Paylasilani secilen tum sohbetlere yollar.
    func sendShared(_ targets: [String]) {
        let items = Array(shareItems.prefix(10))
        let text = shareText
        clearShare()
        Task {
            for t in targets {
                if let x = text { sendText(t, x) }
                for u in items { await sendLocalFile(t, u)?.value }
            }
        }
        if targets.count == 1 {
            stack = [.chat(targets[0])]
        } else {
            notice = "\(targets.count) sohbete gönderiliyor."
        }
    }
}
