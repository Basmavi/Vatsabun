import SwiftUI

struct Channel: Identifiable {
    let id: String
    let name: String
    let about: String
    let followers: Int
    let following: Bool
    let owner: Bool
    let lastPost: String

    init(_ j: JSON) {
        id = j.str("id")
        name = j.str("name")
        about = j.str("description")
        followers = j.int("followers")
        following = j.bool("following")
        owner = j.bool("owner")
        lastPost = j.str("lastPost")
    }
}

struct ChannelPost: Identifiable {
    let id: Int
    let text: String
    let createdAt: Double

    init(_ j: JSON) {
        id = j.int("id")
        text = j.str("text")
        createdAt = j.dbl("createdAt")
    }
}

private enum ChannelDialog {
    case create, delete
}

struct ChannelsView: View {
    @EnvironmentObject var store: Store
    @State var mine: [Channel] = []
    @State var found: [Channel] = []
    @State var query = ""
    @State var name = ""
    @State var about = ""
    @State var opened: Channel? = nil
    @State var discovering = false
    @State var posts: [ChannelPost] = []
    @State var text = ""
    @State private var dialog: ChannelDialog? = nil

    var current: Channel? {
        guard let o = opened else { return nil }
        return mine.first { $0.id == o.id } ?? found.first { $0.id == o.id } ?? o
    }

    var body: some View {
        VStack(spacing: 0) {
            if let c = current {
                channelPage(c)
            } else {
                BackBar(title: "Kanallar") {
                    if discovering { discovering = false } else { store.pop() }
                }
                if discovering { discover } else { overview }
            }
        }
        .overlay(dialogView)
        .task(id: store.channelTick) { await load() }
    }

    var overview: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 8) {
                    MButton(title: "Kanal oluştur") { dialog = .create }
                    MButton(title: "Kanal bul") { discovering = true }
                }
                .padding(12)
                Text("Kanalda yalnızca sahibi paylaşım yapar, takipçiler okur. Kanal paylaşımları uçtan uca şifreli değildir.")
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
                    .padding(.horizontal, 14)
                if mine.isEmpty { Text("Henüz bir kanalın yok.").foregroundColor(Theme.muted).padding(14) }
                ForEach(mine) { c in
                    row(c, c.lastPost.isEmpty ? (c.about.isEmpty ? "\(c.followers) takipçi" : c.about) : c.lastPost, badge: c.owner ? "sahip" : "")
                }
            }
        }
    }

    var discover: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                MField(label: "Kanal ara", text: $query).padding(12)
                ForEach(found) { c in row(c, "\(c.followers) takipçi", badge: "") }
            }
        }
        .task(id: query) {
            try? await Task.sleep(nanoseconds: 300_000_000)
            if !Task.isCancelled { await search() }
        }
    }

    func row(_ c: Channel, _ subtitle: String, badge: String) -> some View {
        Button {
            posts = []
            opened = c
            Task { await loadPosts(c.id) }
        } label: {
            HStack(spacing: 12) {
                Avatar(name: c.name, size: 44, group: true)
                VStack(alignment: .leading) {
                    Text(c.name).font(.system(size: 15, weight: .semibold)).foregroundColor(Theme.onSurface).lineLimit(1)
                    Text(subtitle).font(.system(size: 13)).foregroundColor(Theme.muted).lineLimit(1)
                }
                Spacer()
                if !badge.isEmpty { Text(badge).font(.system(size: 11)).foregroundColor(Theme.orange) }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
    }

    func channelPage(_ c: Channel) -> some View {
        VStack(spacing: 0) {
            BackBar(title: c.name, subtitle: "\(c.followers) takipçi") {
                opened = nil
                Task { await load() }
            }
            VStack(alignment: .leading, spacing: 4) {
                if !c.about.isEmpty { Text(c.about).font(.system(size: 14)) }
                if c.owner {
                    MTextButton(title: "Kanalı sil", color: Theme.error) { dialog = .delete }
                } else if c.following {
                    MTextButton(title: "Takibi bırak") { setFollow(c, false) }
                } else {
                    MButton(title: "Takip et", full: false) { setFollow(c, true) }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            HLine()
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(posts) { p in
                        VStack(alignment: .leading, spacing: 2) {
                            LinkText(text: p.text)
                            HStack {
                                Text(listTime(p.createdAt)).font(.system(size: 11)).foregroundColor(Theme.muted)
                                Spacer()
                                if c.owner { MTextButton(title: "Sil") { remove(c.id, p.id) } }
                            }
                            HLine()
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                    }
                }
            }
            if c.owner {
                HStack {
                    MField(label: "Paylaşım yaz", text: $text)
                    MTextButton(title: "Paylaş", enabled: !text.trimmingCharacters(in: .whitespaces).isEmpty) { post(c.id) }
                }
                .padding(8)
            }
        }
        .task(id: store.channelTick) { await loadPosts(c.id) }
    }

    @ViewBuilder var dialogView: some View {
        if let d = dialog {
            switch d {
            case .create:
                AppDialog(title: "Kanal oluştur", dismissTitle: "Vazgeç", onDismiss: { dialog = nil },
                          confirmTitle: "Oluştur", onConfirm: create) {
                    MField(label: "Kanal adı", text: $name)
                    MField(label: "Açıklama (isteğe bağlı)", text: $about)
                }
            case .delete:
                AppDialog(title: "Kanal silinsin mi?", dismissTitle: "Vazgeç", onDismiss: { dialog = nil },
                          confirmTitle: "Sil", onConfirm: deleteChannel) {
                    Text("Tüm paylaşımlar silinir. Bu geri alınamaz.").font(.system(size: 14))
                }
            }
        }
    }

    func load() async {
        if let r = try? await Net.call("GET", "/api/channels") {
            mine = r.list("channels").map { Channel($0) }
        }
    }

    func search() async {
        let q = query.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        if let r = try? await Net.call("GET", "/api/channels/discover?q=" + q) {
            found = r.list("channels").map { Channel($0) }
        }
    }

    func loadPosts(_ id: String) async {
        if let r = try? await Net.call("GET", "/api/channels/\(id)/posts") {
            posts = r.list("posts").map { ChannelPost($0) }
        }
    }

    func create() {
        let n = String(name.trimmingCharacters(in: .whitespaces).prefix(60))
        if n.isEmpty { return }
        let d = String(about.prefix(300))
        dialog = nil
        store.run {
            try await Net.call("POST", "/api/channels", ["name": n, "description": d])
            name = ""
            about = ""
            await load()
        }
    }

    func setFollow(_ c: Channel, _ on: Bool) {
        store.run {
            try await Net.call(on ? "POST" : "DELETE", "/api/channels/\(c.id)/follow")
            await load()
            await search()
            opened = nil
        }
    }

    func post(_ id: String) {
        let body = String(text.trimmingCharacters(in: .whitespaces).prefix(2000))
        text = ""
        store.run {
            try await Net.call("POST", "/api/channels/\(id)/posts", ["text": body])
            await loadPosts(id)
        }
    }

    func remove(_ channelId: String, _ postId: Int) {
        store.run {
            try await Net.call("DELETE", "/api/channels/\(channelId)/posts/\(postId)")
            await loadPosts(channelId)
        }
    }

    func deleteChannel() {
        dialog = nil
        guard let id = opened?.id else { return }
        store.run {
            try await Net.call("DELETE", "/api/channels/\(id)")
            opened = nil
            await load()
        }
    }
}
