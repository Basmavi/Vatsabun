import SwiftUI
import UIKit

struct StatusItem: Identifiable {
    let id: String
    let kind: String
    let text: String
    let bg: String
    let caption: String
    let createdAt: Double
    let viewed: Bool
    let views: Int

    init(_ j: JSON) {
        id = j.str("id")
        kind = j.str("kind")
        text = j.str("text")
        bg = j.str("bg")
        caption = j.str("caption")
        createdAt = j.dbl("createdAt")
        viewed = j.bool("viewed")
        views = j.int("views")
    }
}

struct StatusGroup: Identifiable {
    let id: String
    let name: String
    let items: [StatusItem]

    init(_ j: JSON) {
        id = j.str("userId")
        name = Names.show(j.str("userId"), j.str("name"))
        items = j.list("items").map { StatusItem($0) }
    }

    var unseen: Bool { items.contains { !$0.viewed } }
}

private let statusColors = ["#18B764", "#FF8A00", "#1E88E5", "#8E24AA", "#E53935", "#37474F"]

struct PhotoDraft: Identifiable {
    let id = UUID()
    let data: Data
}

struct StatusView: View {
    @EnvironmentObject var store: Store
    @State var mine: StatusGroup? = nil
    @State var others: [StatusGroup] = []
    @State var writing = false
    @State var picking = false
    @State var photo: PhotoDraft? = nil
    @State var viewing: StatusGroup? = nil

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                myRow
                HLine()
                Text("Durumlar uçtan uca şifreli değildir; sunucuda 24 saat saklanıp silinir. Yalnız ortak sohbetin olan ve gizlilik ayarının izin verdiği kişiler görür.")
                    .font(.system(size: 11))
                    .foregroundColor(Theme.muted)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                Text("Son güncellemeler")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(Theme.orange)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 4)
                if others.isEmpty {
                    Text("Henüz kimsenin durumu yok.").font(.system(size: 14)).foregroundColor(Theme.muted).padding(14)
                }
                ForEach(others) { g in row(g) }
            }
        }
        .overlay(dialogs)
        .sheet(isPresented: $picking) { PhotoPicker(videos: false, done: picked) }
        .fullScreenCover(item: $viewing) { g in
            StatusViewer(group: g, own: g.id == store.me?.id) {
                viewing = nil
                Task { await load() }
            }
            .environmentObject(store)
        }
        .task(id: store.statusTick) { await load() }
    }

    var myRow: some View {
        HStack(spacing: 12) {
            Button {
                if let m = mine { viewing = m }
            } label: {
                HStack(spacing: 12) {
                    Avatar(name: store.me?.name ?? "?", path: store.me.flatMap { Avatar.user($0.id, $0.avatarV) }, size: 52)
                        .padding(mine == nil ? 0 : 3)
                        .overlay(Circle().stroke(Theme.green, lineWidth: mine == nil ? 0 : 2))
                    VStack(alignment: .leading) {
                        Text("Durumum").font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                        Text(mine.map { "\($0.items.count) durum - \(listTime($0.items.last?.createdAt ?? 0))" } ?? "24 saat görünen bir durum ekle")
                            .font(.system(size: 13))
                            .foregroundColor(Theme.muted)
                            .multilineTextAlignment(.leading)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            MOutlinedButton(title: "Yazı", icon: .edit) { writing = true }
            MOutlinedButton(title: "Foto", icon: .image) { picking = true }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }

    func row(_ g: StatusGroup) -> some View {
        let version = store.chats.flatMap { $0.members }.first { $0.id == g.id }?.avatarV ?? 0
        return Button { viewing = g } label: {
            HStack(spacing: 12) {
                Avatar(name: g.name, path: Avatar.user(g.id, version), size: 48)
                    .padding(3)
                    .overlay(Circle().stroke(g.unseen ? Theme.green : Theme.outline, lineWidth: 2))
                VStack(alignment: .leading) {
                    Text(g.name).font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                    Text(listTime(g.items.last?.createdAt ?? 0)).font(.system(size: 13)).foregroundColor(Theme.muted)
                }
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
    }

    @ViewBuilder var dialogs: some View {
        if writing {
            TextStatusDialog(close: { writing = false }) { text, bg in
                writing = false
                store.run {
                    try await Net.call("POST", "/api/statuses", ["text": text, "bg": bg])
                    await load()
                }
            }
        } else if let d = photo {
            PhotoStatusDialog(close: { photo = nil }) { caption in
                photo = nil
                let encoded = caption.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
                store.run {
                    try await Net.upload("POST", "/api/statuses/photo", d.data, headers: ["x-caption": encoded])
                    await load()
                }
            }
        }
    }

    func load() async {
        guard let r = try? await Net.call("GET", "/api/statuses") else { return }
        mine = r.obj("mine").map { StatusGroup($0) }
        others = r.list("others").map { StatusGroup($0) }
    }

    func picked(_ p: Picked?) {
        picking = false
        guard let p = p else { return }
        guard let jpeg = UIImage(data: p.data)?.scaled(1280).jpegData(compressionQuality: 0.8) else {
            store.notice = "Resim okunamadı."
            return
        }
        photo = PhotoDraft(data: jpeg)
    }
}

struct TextStatusDialog: View {
    let close: () -> Void
    let post: (String, String) -> Void
    @State var text = ""
    @State var bg = statusColors[0]

    var body: some View {
        AppDialog(title: "Yazılı durum", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Paylaş", onConfirm: {
            let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty { post(String(t.prefix(700)), bg) }
        }) {
            Text(text.isEmpty ? "Bir şeyler yaz" : text)
                .font(.system(size: 20))
                .foregroundColor(.white)
                .multilineTextAlignment(.center)
                .padding(12)
                .frame(maxWidth: .infinity, minHeight: 150, maxHeight: 150)
                .background(Color(hex: bg))
                .cornerRadius(12)
            MField(label: "Metin", text: $text)
            HStack(spacing: 8) {
                ForEach(statusColors, id: \.self) { c in
                    Button { bg = c } label: {
                        Circle()
                            .fill(Color(hex: c))
                            .frame(width: 32, height: 32)
                            .overlay(Circle().stroke(Theme.onSurface, lineWidth: c == bg ? 3 : 0))
                    }
                }
            }
        }
    }
}

struct PhotoStatusDialog: View {
    let close: () -> Void
    let post: (String) -> Void
    @State var caption = ""

    var body: some View {
        AppDialog(title: "Fotoğraf durumu", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Paylaş",
                  onConfirm: { post(String(caption.trimmingCharacters(in: .whitespaces).prefix(300))) }) {
            MField(label: "Açıklama (isteğe bağlı)", text: $caption)
        }
    }
}

struct StatusViewer: View {
    @EnvironmentObject var store: Store
    let group: StatusGroup
    let own: Bool
    let done: () -> Void
    @State var index: Int
    @State var image: UIImage? = nil
    @State var viewers: String? = nil
    @State var paused = false

    init(group: StatusGroup, own: Bool, done: @escaping () -> Void) {
        self.group = group
        self.own = own
        self.done = done
        _index = State(initialValue: group.items.firstIndex { !$0.viewed } ?? 0)
    }

    var item: StatusItem { group.items[min(index, group.items.count - 1)] }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black.ignoresSafeArea()
                content
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onEnded { g in
                        if g.location.x < geo.size.width / 3 { previous() } else { next() }
                    })
                VStack(spacing: 8) {
                    bars
                    header
                    Spacer()
                    if own { ownBar }
                }
                .padding(10)
                if let v = viewers {
                    AppDialog(title: "Görenler", onDismiss: { viewers = nil; paused = false }, confirmTitle: "Tamam",
                              onConfirm: { viewers = nil; paused = false }) {
                        Text(v).font(.system(size: 14))
                    }
                }
            }
        }
        .task(id: index) { await load() }
        .task(id: "\(index)-\(paused)") {
            if paused { return }
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            if !Task.isCancelled { next() }
        }
    }

    var bars: some View {
        HStack(spacing: 4) {
            ForEach(group.items.indices, id: \.self) { i in
                Capsule().fill(i <= index ? Color.white : Color.white.opacity(0.33)).frame(height: 3)
            }
        }
    }

    var header: some View {
        HStack(spacing: 8) {
            Avatar(name: group.name, size: 34)
            VStack(alignment: .leading) {
                Text(own ? "Durumum" : group.name).font(.system(size: 15, weight: .bold)).foregroundColor(.white)
                Text(listTime(item.createdAt)).font(.system(size: 12)).foregroundColor(Color.white.opacity(0.8))
            }
            Spacer()
            MTextButton(title: "Kapat", color: .white, action: done)
        }
    }

    @ViewBuilder var content: some View {
        if item.kind == "image" {
            ZStack(alignment: .bottom) {
                if let i = image {
                    Image(uiImage: i).resizable().scaledToFit().frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                if !item.caption.isEmpty {
                    Text(item.caption)
                        .font(.system(size: 16))
                        .foregroundColor(.white)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .padding(12)
                        .background(Color.black.opacity(0.6))
                        .padding(.bottom, own ? 56 : 0)
                }
            }
        } else {
            ZStack {
                Color(hex: item.bg).ignoresSafeArea()
                Text(item.text)
                    .font(.system(size: 26, weight: .semibold))
                    .foregroundColor(.white)
                    .multilineTextAlignment(.center)
                    .padding(28)
            }
        }
    }

    var ownBar: some View {
        HStack {
            Button(action: showViewers) {
                HStack(spacing: 6) {
                    Ic(.info, 18, .white)
                    Text("Görüntülenme: \(item.views)").foregroundColor(.white)
                }
                .padding(10)
            }
            Spacer()
            Button(action: remove) {
                HStack(spacing: 6) {
                    Ic(.trash, 18, .white)
                    Text("Sil").foregroundColor(.white)
                }
                .padding(10)
            }
        }
    }

    func next() {
        if index + 1 < group.items.count { index += 1 } else { done() }
    }

    func previous() {
        if index > 0 { index -= 1 }
    }

    func load() async {
        image = nil
        if item.kind == "image" {
            image = await ImageCache.load("/api/statuses/\(item.id)/media")
        }
        if !own {
            _ = try? await Net.call("POST", "/api/statuses/\(item.id)/view")
        }
    }

    func showViewers() {
        paused = true
        let id = item.id
        Task {
            let r = (try? await Net.call("GET", "/api/statuses/\(id)/views")) ?? [:]
            let lines = r.list("views").map { $0.str("name") }
            viewers = lines.isEmpty ? "Henüz kimse görmedi." : lines.joined(separator: "\n")
        }
    }

    func remove() {
        let id = item.id
        Task {
            do {
                try await Net.call("DELETE", "/api/statuses/\(id)")
            } catch {
                store.fail(error)
            }
            done()
        }
    }
}
