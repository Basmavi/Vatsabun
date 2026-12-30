import SwiftUI
import UIKit
import AVKit

// Android diyaloglari ve goruntuleyiciler.


struct ImageViewer: View {
    let image: UIImage
    @State var scale: CGFloat = 1
    var body: some View {
        Image(uiImage: image)
            .resizable()
            .scaledToFit()
            .scaleEffect(scale)
            .gesture(MagnificationGesture().onChanged { v in scale = max(1, v) })
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.black)
    }
}

struct VideoViewer: View {
    let url: URL
    @State var player: AVPlayer? = nil
    var body: some View {
        VideoPlayer(player: player)
            .onAppear {
                try? AVAudioSession.sharedInstance().setCategory(.playback)
                player = AVPlayer(url: url)
                player?.play()
            }
            .onDisappear { player?.pause() }
    }
}

struct GifThumb: View {
    let address: String
    @State var image: UIImage? = nil
    var body: some View {
        ZStack {
            Color.secondary.opacity(0.15)
            if let i = image {
                AnimatedImageView(image: i).allowsHitTesting(false)
            }
        }
        .frame(height: 100)
        .contentShape(Rectangle())
        .task {
            if let u = URL(string: address), let result = try? await URLSession.shared.data(from: u) {
                image = animatedImage(result.0)
            }
        }
    }
}

struct ScheduledItem: Identifiable {
    let id: Int
    let text: String
    let at: Double
}

/// Ekran goruntusu ve kaydinda bos gorunen resim (tek seferlik fotograf icin).
/// iOS'un parola alani katmanini kullanir; Apple'in belgeledigi bir yol degildir.
struct SecureImage: UIViewRepresentable {
    let image: UIImage

    final class Coordinator { let field = UITextField() }
    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let field = context.coordinator.field
        field.isSecureTextEntry = true
        field.isUserInteractionEnabled = false
        let host = UIView()
        let canvas: UIView = field.subviews.first ?? UIView()
        for v in canvas.subviews { v.removeFromSuperview() }
        let picture = UIImageView(image: image)
        picture.contentMode = .scaleAspectFit
        picture.translatesAutoresizingMaskIntoConstraints = false
        canvas.translatesAutoresizingMaskIntoConstraints = false
        canvas.addSubview(picture)
        host.addSubview(canvas)
        NSLayoutConstraint.activate([
            canvas.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            canvas.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            canvas.topAnchor.constraint(equalTo: host.topAnchor),
            canvas.bottomAnchor.constraint(equalTo: host.bottomAnchor),
            picture.leadingAnchor.constraint(equalTo: canvas.leadingAnchor),
            picture.trailingAnchor.constraint(equalTo: canvas.trailingAnchor),
            picture.topAnchor.constraint(equalTo: canvas.topAnchor),
            picture.bottomAnchor.constraint(equalTo: canvas.bottomAnchor),
        ])
        picture.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        picture.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        return host
    }

    func updateUIView(_ uiView: UIView, context: Context) {}
}

struct OnceViewer: View {
    let image: UIImage
    let close: () -> Void
    @State var captured = UIScreen.main.isCaptured

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if !captured { SecureImage(image: image) }
        }
        .onTapGesture(perform: close)
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
            captured = UIScreen.main.isCaptured
        }
    }
}

// MARK: - Diyaloglar

struct AttachDialog: View {
    let direct: Bool
    let pick: (String) -> Void
    let close: () -> Void

    var body: some View {
        AppDialog(title: "Ne göndermek istersin?", dismissTitle: "Vazgeç", onDismiss: close, scrollHeight: 420) {
            Group {
                DialogItem(icon: .image, label: "Fotoğraf") { pick("photo") }
                DialogItem(icon: .video, label: "Video") { pick("video") }
                DialogItem(icon: .music, label: "Müzik / ses") { pick("music") }
                DialogItem(icon: .doc, label: "Belge / diğer dosya") { pick("document") }
                DialogItem(text: "GIF", label: "GIF ara") { pick("gif") }
                DialogItem(icon: .poll, label: "Anket") { pick("poll") }
                DialogItem(icon: .loc, label: "Konum") { pick("location") }
            }
            Group {
                if direct { DialogItem(icon: .image, label: "Tek seferlik fotoğraf") { pick("once") } }
                if CameraPicker.available { DialogItem(icon: .video, label: "Görüntülü mesaj") { pick("note") } }
                DialogItem(icon: .doc, label: "Kod") { pick("code") }
                DialogItem(icon: .check, label: "Yapılacaklar listesi") { pick("todo") }
                DialogItem(icon: .clock, label: "Mesajı zamanla") { pick("schedule") }
                DialogItem(icon: .image, label: "Çıkartma yap") { pick("sticker") }
                Text("Dosya sınırı 25 MB · sesli mesaj için mikrofon düğmesi (en fazla 5 dk)")
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
                    .padding(.top, 6)
            }
        }
    }
}

struct MessageDialog: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let reply: () -> Void
    let edit: () -> Void
    let forward: () -> Void
    let delete: () -> Void
    let download: (FileInfo) -> Void
    let close: () -> Void

    var mine: Bool { msg.senderId == store.me?.id }
    var pinned: Bool { store.chat(msg.chatId)?.pinned == msg.num }

    var body: some View {
        AppDialog(title: "Mesaj", dismissTitle: "Kapat", onDismiss: close, scrollHeight: 420) {
            if msg.status == 2 {
                DialogItem(icon: .up, label: "Tekrar gönder") { store.retry(msg); close() }
            }
            if msg.num > 0 {
                HStack(spacing: 0) {
                    ForEach(reactionSet, id: \.self) { e in
                        Button {
                            let mineNow = store.reactions[msg.num]?[store.me?.id ?? ""]
                            store.react(msg, mineNow == e ? nil : e)
                            close()
                        } label: {
                            Text(e).font(.system(size: 26)).frame(maxWidth: .infinity)
                        }
                    }
                }
                .padding(.bottom, 8)
                DialogItem(icon: .reply, label: "Yanıtla", action: reply)
                if !msg.once {
                    if let f = msg.file, !f.id.isEmpty, !msg.isDeleted {
                        DialogItem(icon: .download, label: "İndir") { download(f) }
                    }
                    DialogItem(icon: .copy, label: "Kopyala") { UIPasteboard.general.string = copyText; close() }
                    if mine && msg.isPlainText { DialogItem(icon: .edit, label: "Düzenle", action: edit) }
                    DialogItem(icon: store.isStarred(msg) ? .starOn : .star, label: store.isStarred(msg) ? "Yıldızı kaldır" : "Yıldızla") {
                        store.toggleStar(msg)
                        close()
                    }
                    DialogItem(icon: .reply, label: "İlet", action: forward)
                }
                DialogItem(icon: .pin, label: pinned ? "Sabitlemeyi kaldır" : "Sabitle") {
                    store.pin(msg.chatId, pinned ? nil : msg.num)
                    close()
                }
                if mine { DialogItem(icon: .trash, label: "Herkesten sil", action: delete) }
            }
        }
    }

    var copyText: String {
        if case .code(let c) = msg.kind { return c }
        return msg.text
    }
}

struct ForwardDialog: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let close: () -> Void
    @State var picked: [String] = []

    var body: some View {
        AppDialog(title: "Kime iletilsin?", dismissTitle: "Vazgeç", onDismiss: close,
                  confirmTitle: picked.isEmpty ? "İlet" : "İlet (\(picked.count))",
                  confirmColor: picked.isEmpty ? Theme.muted : Theme.primary,
                  onConfirm: {
                      if picked.isEmpty { return }
                      store.forwardMany(msg, to: picked)
                      store.notice = "\(picked.count) sohbete iletiliyor."
                      close()
                  },
                  scrollHeight: 380) {
            ForEach(store.chats.filter { !store.isLocked($0.id) }) { c in
                PickRow(chat: c, on: picked.contains(c.id), avatar: 36) {
                    picked = store.togglePick(picked, c.id, max: 20)
                }
            }
        }
    }
}

struct GifDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let close: () -> Void
    @State var query = ""
    @State var items: [GifItem] = []
    @State var message = ""

    var body: some View {
        AppDialog(title: "GIF", dismissTitle: "Kapat", onDismiss: close) {
            if Gifs.enabled {
                HStack(spacing: 8) {
                    MField(label: "GIF ara", text: $query)
                    MTextButton(title: "Ara") { Task { await load() } }
                }
                if !message.isEmpty { Text(message).font(.system(size: 13)).foregroundColor(Theme.muted) }
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 100))]) {
                        ForEach(items) { item in
                            GifThumb(address: item.preview).onTapGesture { send(item) }
                        }
                    }
                }
                .frame(height: 300)
            } else {
                Text("GIF anahtarı eklenmemiş. GitHub'da KLIPY_KEY gizli anahtarını ekleyip yeniden derle.")
                    .font(.system(size: 14))
            }
        }
        .task { if Gifs.enabled { await load() } }
    }

    func load() async {
        do {
            items = try await Gifs.search(query)
            message = ""
        } catch {
            message = error.localizedDescription
        }
    }

    func send(_ item: GifItem) {
        message = "İndiriliyor…"
        let target = chatId
        let s = store
        Task {
            guard let u = URL(string: item.full), let result = try? await URLSession.shared.data(from: u) else {
                message = "GIF indirilemedi."
                return
            }
            s.sendFile(target, result.0, name: "GIF.gif", mime: "image/gif")
            close()
        }
    }
}

struct PollDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let close: () -> Void
    @State var question = ""
    @State var options = ["", ""]
    @State var multi = false

    var filled: [String] { options.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }

    var body: some View {
        AppDialog(title: "Anket", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Gönder", onConfirm: send, scrollHeight: 340) {
            MField(label: "Soru", text: $question)
            ForEach(options.indices, id: \.self) { i in
                MField(label: "Seçenek \(i + 1)", text: $options[i])
            }
            if options.count < 10 { MTextButton(title: "Seçenek ekle") { options.append("") } }
            CheckRow(label: "Birden çok seçilebilsin", on: multi) { multi.toggle() }
        }
    }

    func send() {
        let q = question.trimmingCharacters(in: .whitespaces)
        if q.isEmpty || filled.count < 2 { return }
        store.send(chatId, ["t": "poll", "q": q, "o": filled, "multi": multi])
        close()
    }
}

struct TodoDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let close: () -> Void
    @State var title = ""
    @State var items = ["", ""]

    var body: some View {
        AppDialog(title: "Yapılacaklar listesi", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Gönder", onConfirm: send, scrollHeight: 340) {
            MField(label: "Başlık", text: $title)
            ForEach(items.indices, id: \.self) { i in
                MField(label: "Madde \(i + 1)", text: $items[i])
            }
            if items.count < 30 { MTextButton(title: "Madde ekle") { items.append("") } }
        }
    }

    func send() {
        let t = title.trimmingCharacters(in: .whitespaces)
        let list = items.map { String($0.trimmingCharacters(in: .whitespaces).prefix(120)) }.filter { !$0.isEmpty }
        if t.isEmpty || list.isEmpty { return }
        store.send(chatId, ["t": "todo", "q": String(t.prefix(80)), "o": Array(list.prefix(30))])
        close()
    }
}

struct AddTodoDialog: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let close: () -> Void
    @State var text = ""

    var body: some View {
        AppDialog(title: "Madde ekle", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Ekle", onConfirm: {
            let t = text.trimmingCharacters(in: .whitespaces)
            if t.isEmpty { return }
            store.send(msg.chatId, ["t": "todoadd", "ref": msg.num, "x": String(t.prefix(120))])
            close()
        }) {
            MField(label: "Madde", text: $text)
        }
    }
}

struct CodeDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    @State var code: String
    let sent: () -> Void
    let close: () -> Void

    var body: some View {
        AppDialog(title: "Kod gönder", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Gönder", onConfirm: {
            if code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return }
            store.send(chatId, ["t": "code", "c": String(code.prefix(20000))])
            sent()
        }) {
            TextEditor(text: $code)
                .font(.system(size: 13, design: .monospaced))
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .frame(height: 240)
                .overlay(RoundedRectangle(cornerRadius: 4).stroke(Theme.outline, lineWidth: 1))
        }
    }
}

struct LocationDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let close: () -> Void

    var body: some View {
        AppDialog(title: "Konum paylaş", dismissTitle: "Vazgeç", onDismiss: close) {
            DialogItem(label: "Şimdiki konumum", action: current)
            DialogItem(label: "Canlı konum · 15 dakika") { store.startLive(chatId, minutes: 15); close() }
            DialogItem(label: "Canlı konum · 1 saat") { store.startLive(chatId, minutes: 60); close() }
            Text("iOS'ta canlı konum yalnızca uygulama açıkken güncellenir.")
                .font(.system(size: 12))
                .foregroundColor(Theme.muted)
        }
    }

    func current() {
        let target = chatId
        let s = store
        s.notice = "Konum alınıyor…"
        close()
        Task {
            if let p = await Locator.shared.current() {
                s.notice = nil
                s.send(target, ["t": "loc", "lat": p.0, "lon": p.1])
            } else {
                s.notice = "Konum alınamadı. Konum iznini kontrol edip tekrar dene."
            }
        }
    }
}

struct ScheduleDialog: View {
    @EnvironmentObject var store: Store
    let chatId: String
    @State var text: String
    let scheduled: () -> Void
    let close: () -> Void
    @State var date = Date().addingTimeInterval(3600)
    @State var pending: [ScheduledItem] = []

    var body: some View {
        AppDialog(title: "Mesajı zamanla", dismissTitle: "Kapat", onDismiss: close, confirmTitle: "Zamanla", onConfirm: save, scrollHeight: 340) {
            MField(label: "Mesaj", text: $text)
            DatePicker("Zaman", selection: $date, in: Date()...)
                .padding(.vertical, 10)
            if !pending.isEmpty { Text("Bekleyenler").font(.system(size: 13, weight: .bold)) }
            ForEach(pending) { item in
                HStack {
                    VStack(alignment: .leading) {
                        Text(item.text).font(.system(size: 14)).lineLimit(2)
                        Text(timeText(item.at)).font(.system(size: 11)).foregroundColor(Theme.muted)
                    }
                    Spacer()
                    MTextButton(title: "İptal") { cancel(item.id) }
                }
            }
        }
        .task { await load() }
    }

    func load() async {
        if let raw = try? await store.scheduled(chatId) {
            pending = raw.map { ScheduledItem(id: $0.0, text: $0.1, at: $0.2) }
        }
    }

    func cancel(_ id: Int) {
        Task {
            do {
                try await store.cancelScheduled(chatId, id)
                await load()
            } catch {
                store.fail(error)
            }
        }
    }

    func save() {
        if text.trimmingCharacters(in: .whitespaces).isEmpty { return }
        if date.timeIntervalSinceNow < 30 {
            store.notice = "İleri bir zaman seç."
            return
        }
        Task {
            do {
                try await store.schedule(chatId, text, date)
                store.notice = "Mesaj zamanlandı: " + timeText(date.timeIntervalSince1970 * 1000)
                scheduled()
            } catch {
                store.fail(error)
            }
        }
    }
}
