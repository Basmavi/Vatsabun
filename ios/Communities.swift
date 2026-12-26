import SwiftUI

struct CommunityGroup: Identifiable {
    let id: String
    let name: String
    let joined: Bool
    let requested: Bool
    let members: Int

    init(_ j: JSON) {
        id = j.str("chatId")
        name = j.str("name")
        joined = j.bool("joined")
        requested = j.bool("requested")
        members = j.int("members")
    }
}

struct Community: Identifiable {
    let id: String
    let name: String
    let about: String
    let announceChatId: String
    let role: String
    let members: Int
    let groups: [CommunityGroup]

    init(_ j: JSON) {
        id = j.str("id")
        name = j.str("name")
        about = j.str("description")
        announceChatId = j.str("announceChatId")
        role = j.str("role")
        members = j.int("members")
        groups = j.list("groups").map { CommunityGroup($0) }
    }
}

struct JoinRequest: Identifiable {
    let communityId: String
    let chatId: String
    let chatName: String
    let userId: String
    let name: String
    let publicKey: String
    var id: String { chatId + userId }

    init(_ j: JSON) {
        communityId = j.str("communityId")
        chatId = j.str("chatId")
        chatName = j.str("chatName")
        userId = j.str("userId")
        name = j.str("name")
        publicKey = j.str("publicKey")
    }
}

private enum CommunityDialog {
    case create, edit, add, delete
}

struct CommunitiesView: View {
    @EnvironmentObject var store: Store
    @State var items: [Community] = []
    @State var requests: [JoinRequest] = []
    @State var openId: String? = nil
    @State private var dialog: CommunityDialog? = nil

    var current: Community? { items.first { $0.id == openId } }

    var body: some View {
        ScrollView {
            if let c = current {
                detail(c)
            } else {
                overview
            }
        }
        .overlay(dialogView)
        .task(id: store.commTick) { await load() }
    }

    var overview: some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 8) {
                MButton(title: "Topluluk oluştur", icon: .plus) { dialog = .create }
                MButton(title: "Kanallar", icon: .community) { store.push(.channels) }
                Text("Topluluk, ilgili grupları tek çatı altında toplar ve bir Duyurular grubu içerir. Gruplara katılma, şifreli anahtar gerektiği için ilgili grubun yöneticisinin onayıyla olur.")
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
            }
            .padding(14)
            if !requests.isEmpty {
                Text("Bekleyen katılma istekleri").font(.system(size: 13, weight: .bold)).foregroundColor(Theme.orange)
                    .padding(.horizontal, 14).padding(.vertical, 4)
                ForEach(requests) { r in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(r.name).font(.system(size: 15, weight: .semibold))
                            Text("\(r.chatName) grubuna katılmak istiyor").font(.system(size: 12)).foregroundColor(Theme.muted)
                        }
                        Spacer()
                        MTextButton(title: "Onayla") { approve(r) }
                        MTextButton(title: "Reddet") { reject(r) }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                }
                HLine()
            }
            if items.isEmpty {
                Text("Henüz bir topluluğun yok.").font(.system(size: 15)).foregroundColor(Theme.muted).padding(14)
            }
            ForEach(items) { c in
                Button { openId = c.id } label: {
                    HStack(spacing: 12) {
                        square(52, Theme.green, .community, 28)
                        VStack(alignment: .leading) {
                            Text(c.name).font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface).lineLimit(1)
                            Text("\(c.groups.count) grup - \(c.members) üye").font(.system(size: 13)).foregroundColor(Theme.muted)
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .contentShape(Rectangle())
                }
                HLine(inset: 76)
            }
        }
    }

    func square(_ side: CGFloat, _ color: Color, _ icon: G, _ iconSize: CGFloat) -> some View {
        Ic(icon, iconSize, .white)
            .frame(width: side, height: side)
            .background(color)
            .cornerRadius(side * 0.27)
    }

    func detail(_ c: Community) -> some View {
        let admin = c.role == "admin"
        return LazyVStack(alignment: .leading, spacing: 0) {
            HStack {
                MTextButton(title: "< Geri") { openId = nil }
                Spacer()
                if admin { MTextButton(title: "Düzenle") { dialog = .edit } }
            }
            .padding(8)
            VStack(alignment: .leading, spacing: 4) {
                Text(c.name).font(.system(size: 24, weight: .bold))
                if !c.about.isEmpty { Text(c.about).foregroundColor(Theme.muted) }
                Text("\(c.members) üye").font(.system(size: 13)).foregroundColor(Theme.muted)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 12)
            Button { store.push(.chat(c.announceChatId)) } label: {
                HStack(spacing: 12) {
                    square(44, Theme.orange, .chat, 24)
                    VStack(alignment: .leading) {
                        Text("Duyurular").font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                        Text(admin ? "Üye eklemek için bu grubun bilgi ekranından kişi ekle" : "Topluluk duyuruları")
                            .font(.system(size: 12))
                            .foregroundColor(Theme.muted)
                            .multilineTextAlignment(.leading)
                    }
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            HLine()
            Text("Gruplar").font(.system(size: 13, weight: .bold)).foregroundColor(Theme.orange)
                .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 4)
            if c.groups.isEmpty { Text("Henüz grup eklenmedi.").foregroundColor(Theme.muted).padding(16) }
            ForEach(c.groups) { g in
                HStack(spacing: 12) {
                    Avatar(name: g.name, path: store.chat(g.id).flatMap { Avatar.group($0.id, $0.avatarV) }, size: 44, group: true)
                    VStack(alignment: .leading) {
                        Text(g.name).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                        Text("\(g.members) üye").font(.system(size: 12)).foregroundColor(Theme.muted)
                    }
                    Spacer()
                    if g.joined {
                        MTextButton(title: "Aç") { store.push(.chat(g.id)) }
                    } else if g.requested {
                        Text("İstek gönderildi").font(.system(size: 12)).foregroundColor(Theme.muted)
                    } else {
                        MOutlinedButton(title: "Katıl") { act("POST", "/api/communities/\(c.id)/groups/\(g.id)/request", nil) }
                    }
                    if admin {
                        Button { act("DELETE", "/api/communities/\(c.id)/groups/\(g.id)", nil) } label: {
                            Ic(.trash, 18, Theme.onSurface).padding(8)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }
            if admin {
                VStack(spacing: 8) {
                    MButton(title: "Gruba ekle", icon: .plus) { dialog = .add }
                    MOutlinedButton(title: "Topluluğu sil (gruplar silinmez)", full: true) { dialog = .delete }
                }
                .padding(16)
            }
        }
        .padding(.bottom, 24)
    }

    @ViewBuilder var dialogView: some View {
        if let d = dialog {
            switch d {
            case .create:
                CreateCommunityDialog(close: { dialog = nil })
            case .edit:
                if let c = current {
                    EditCommunityDialog(community: c, close: { dialog = nil })
                }
            case .add:
                if let c = current { addDialog(c) }
            case .delete:
                if let c = current {
                    AppDialog(title: "Topluluk silinsin mi?", dismissTitle: "Vazgeç", onDismiss: { dialog = nil },
                              confirmTitle: "Sil", onConfirm: {
                        dialog = nil
                        openId = nil
                        act("DELETE", "/api/communities/\(c.id)", nil)
                    }) {
                        Text("Duyurular grubu ve diğer gruplar silinmez, yalnız topluluk bağı kalkar.").font(.system(size: 14))
                    }
                }
            }
        }
    }

    func addDialog(_ c: Community) -> some View {
        let linked = Set(c.groups.map { $0.id } + [c.announceChatId])
        let candidates = store.chats.filter { $0.isGroup && store.isAdmin($0) && !linked.contains($0.id) }
        return AppDialog(title: "Hangi grup eklensin?", onDismiss: { dialog = nil }, confirmTitle: "Kapat",
                         onConfirm: { dialog = nil }, scrollHeight: 220) {
            if candidates.isEmpty { Text("Yöneticisi olduğun, henüz bağlı olmayan grup yok.") }
            ForEach(candidates) { g in
                DialogItem(label: store.title(g)) {
                    dialog = nil
                    act("POST", "/api/communities/\(c.id)/groups", ["chatId": g.id])
                }
            }
        }
    }

    func load() async {
        if let r = try? await Net.call("GET", "/api/communities") {
            items = r.list("communities").map { Community($0) }
        }
        if let r = try? await Net.call("GET", "/api/communities/requests") {
            requests = r.list("requests").map { JoinRequest($0) }
        }
    }

    func act(_ method: String, _ path: String, _ body: JSON?) {
        store.run {
            try await Net.call(method, path, body)
            await load()
        }
    }

    func approve(_ r: JoinRequest) {
        store.run {
            try await store.addMember(r.chatId, r.userId, r.publicKey)
            await load()
        }
    }

    func reject(_ r: JoinRequest) {
        act("DELETE", "/api/communities/\(r.communityId)/groups/\(r.chatId)/request/\(r.userId)", nil)
    }
}

struct CreateCommunityDialog: View {
    @EnvironmentObject var store: Store
    let close: () -> Void
    @State var name = ""
    @State var about = ""
    @State var chosen: Set<String> = []
    @State var busy = false
    @State var error = ""

    var body: some View {
        AppDialog(title: "Yeni topluluk", dismissTitle: "Vazgeç", onDismiss: { if !busy { close() } },
                  confirmTitle: busy ? "..." : "Oluştur", onConfirm: create) {
            MField(label: "Topluluk adı", text: $name)
            MField(label: "Açıklama (isteğe bağlı)", text: $about)
            Text("Duyurular grubuna eklenecek kişiler (en az 1):").font(.system(size: 13))
            ScrollView {
                VStack(spacing: 0) {
                    if store.contacts.isEmpty { Text("Önce birkaç kişiyle sohbet başlat.").font(.system(size: 13)) }
                    ForEach(store.contacts) { p in
                        CheckRow(label: p.name, on: chosen.contains(p.id)) {
                            if chosen.contains(p.id) { chosen.remove(p.id) } else { chosen.insert(p.id) }
                        }
                    }
                }
            }
            .frame(height: 170)
            if !error.isEmpty { Text(error).font(.system(size: 13)).foregroundColor(Theme.error) }
        }
    }

    func create() {
        if busy { return }
        let title = String(name.trimmingCharacters(in: .whitespaces).prefix(60))
        if title.isEmpty { error = "Bir ad yaz."; return }
        if chosen.isEmpty { error = "En az bir kişi seç."; return }
        busy = true
        error = ""
        Task {
            do {
                let users = store.contacts.filter { chosen.contains($0.id) }
                let chatId = try await store.createGroup(title + " - Duyurular", users)
                try await Net.call("POST", "/api/communities", ["name": title, "description": about, "announceChatId": chatId])
                store.commTick += 1
                close()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

struct EditCommunityDialog: View {
    @EnvironmentObject var store: Store
    let community: Community
    let close: () -> Void
    @State var name = ""
    @State var about = ""

    var body: some View {
        AppDialog(title: "Topluluğu düzenle", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Kaydet", onConfirm: save) {
            MField(label: "Ad", text: $name)
            MField(label: "Açıklama", text: $about)
        }
        .onAppear {
            name = community.name
            about = community.about
        }
    }

    func save() {
        let body: JSON = ["name": name, "description": about]
        let id = community.id
        close()
        store.run {
            try await Net.call("PUT", "/api/communities/\(id)", body)
            store.commTick += 1
        }
    }
}
