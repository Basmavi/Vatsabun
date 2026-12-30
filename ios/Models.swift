import Foundation

let videoNoteName = "videonote.mp4"
let stickerName = "sticker.png"
let reactionSet = ["❤️", "👍", "😂", "😮", "😢", "🙏"]
let maxFileBytes = 25 * 1024 * 1024

struct Me {
    var id: String
    var name: String
    var email: String
    var phone: String
    var about: String
    var publicKey: String
    var avatarV: Int
    var twoFactor: Bool
    var official: Bool
    var hasRecovery: Bool

    init(_ j: JSON) {
        id = j.str("id")
        name = j.str("name")
        email = j.str("email")
        phone = j.str("phone")
        about = j.str("about")
        publicKey = j.str("publicKey")
        avatarV = j.int("avatarV")
        twoFactor = j.bool("twoFactor")
        official = j.bool("official")
        hasRecovery = j.bool("hasRecovery")
    }
}

struct Person: Identifiable, Hashable {
    let id: String
    let name: String
    let about: String
    let publicKey: String
    var avatarV: Int = 0
}

struct Member: Identifiable {
    let id: String
    var name: String // bu telefonda gorunen ad (rehber ya da verilen isim)
    let profileName: String
    let about: String
    let publicKey: String
    let role: String
    var lastReadId: Int
    var online: Bool
    let avatarV: Int
    let official: Bool

    init(_ j: JSON) {
        id = j.str("id")
        profileName = j.str("name")
        name = Names.show(j.str("id"), j.str("name"))
        about = j.str("about")
        publicKey = j.str("publicKey")
        role = j.str("role")
        lastReadId = j.int("lastReadId")
        online = j.bool("online")
        avatarV = j.int("avatarV")
        official = j.bool("official")
    }

    var person: Person { Person(id: id, name: name, about: about, publicKey: publicKey, avatarV: avatarV) }
}

struct FileInfo: Equatable {
    var id: String
    var name: String
    var mime: String
    var size: Int
    var sha: String
    var dur: Int
}

struct ReplyRef: Equatable {
    var id: Int
    var who: String
    var text: String
}

enum Payload {
    case text
    case file(FileInfo)
    case poll(q: String, options: [String], multi: Bool)
    case loc(lat: Double, lon: Double, until: Double)
    case code(String)
    case todo(title: String, items: [String])
    case todoAdd(ref: Int, text: String)
    case deleted
    case unreadable
}

struct Msg: Identifiable {
    let key: String
    var id: String { key }
    var num: Int
    var chatId: String
    var senderId: String
    var createdAt: Double
    var text: String
    var kind: Payload
    var status: Int // 0 gonderiliyor, 1 gonderildi, 2 basarisiz
    var clientId: String
    var reply: ReplyRef? = nil
    var edited: Bool = false
    var once: Bool = false
    var openedAt: Double = 0

    var file: FileInfo? {
        if case .file(let f) = kind { return f }
        return nil
    }
    var isDeleted: Bool {
        if case .deleted = kind { return true }
        return false
    }
    var isPlainText: Bool {
        if case .text = kind { return true }
        return false
    }
}

struct Chat: Identifiable {
    let id: String
    let type: String
    var name: String
    let wrappedKey: String
    let wrappedBy: String
    let wrappedByPublicKey: String
    var unread: Int
    var pinned: Int
    var ttl: Int
    let avatarV: Int
    let createdAt: Double
    var members: [Member]
    var last: JSON?

    var isGroup: Bool { type == "group" }

    init(_ j: JSON) {
        id = j.str("id")
        type = j.str("type")
        name = j.str("name")
        wrappedKey = j.str("wrappedKey")
        wrappedBy = j.str("wrappedBy")
        wrappedByPublicKey = j.str("wrappedByPublicKey")
        unread = j.int("unread")
        pinned = j.int("pinnedMessageId")
        ttl = j.int("ttl")
        avatarV = j.int("avatarV")
        createdAt = j.dbl("createdAt")
        members = j.list("members").map { Member($0) }
        last = j.obj("lastMessage")
    }
}

struct Star: Codable, Identifiable {
    var chatId: String
    var num: Int
    var chatName: String
    var sender: String
    var text: String
    var at: Double
    var id: String { chatId + "#" + String(num) }
}

func fileLabel(_ f: FileInfo) -> String {
    if f.name == videoNoteName { return "Görüntülü mesaj" }
    if f.name == stickerName { return "Çıkartma" }
    if f.dur > 0 { return "Sesli mesaj (" + durationText(f.dur) + ")" }
    if f.mime == "image/gif" { return "GIF" }
    if f.mime.hasPrefix("image/") { return "Fotoğraf" }
    if f.mime.hasPrefix("video/") { return "Video" }
    if f.mime.hasPrefix("audio/") { return "Ses: " + f.name }
    return "Dosya: " + f.name
}

func durationText(_ s: Int) -> String { String(format: "%d:%02d", s / 60, s % 60) }

func timeText(_ ms: Double) -> String {
    let d = Date(timeIntervalSince1970: ms / 1000)
    let f = DateFormatter()
    f.locale = Locale(identifier: "tr_TR")
    f.dateFormat = Calendar.current.isDateInToday(d) ? "HH:mm" : "d MMM HH:mm"
    return f.string(from: d)
}
