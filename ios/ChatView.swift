import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Sistem secicileri (tam sayfa).
enum ChatSheet: Identifiable {
    case photo, video, once, sticker, music, document, note
    case image(UIImage, FileInfo)
    case export(URL)
    case onceImage(UIImage)
    case videoPlay(URL)
    case share(URL)

    var id: String {
        switch self {
        case .photo: return "photo"
        case .video: return "video"
        case .once: return "once"
        case .sticker: return "sticker"
        case .music: return "music"
        case .document: return "document"
        case .note: return "note"
        case .image: return "image"
        case .export: return "export"
        case .onceImage: return "onceImage"
        case .videoPlay: return "videoPlay"
        case .share: return "share"
        }
    }
}

/// Android tarzi diyaloglar.
enum ChatDialog {
    case attach, gif, poll, todo, code, location, schedule
    case message(Msg)
    case confirmDelete(Msg)
    case forward(Msg)
    case addTodo(Msg)
}

struct ChatView: View {
    @EnvironmentObject var store: Store
    @AppStorage("bgColor") var bgColor = ""
    @AppStorage("inColor") var inColor = ""
    let chatId: String
    @State var draft = ""
    @State var reply: Msg? = nil
    @State var editing: Msg? = nil
    @State var sheet: ChatSheet? = nil
    @State var dialog: ChatDialog? = nil
    @State var jump: Int? = nil
    @State var now = Date()
    @StateObject var recorder = Recorder()

    var chat: Chat? { store.chat(chatId) }
    var list: [Msg] { store.messages[chatId] ?? [] }
    var barColor: Color { Theme.bubble(mine: false, out: "", inner: inColor) }
    var barInk: Color { Theme.readable(inColor) }

    var body: some View {
        VStack(spacing: 0) {
            header
            banners
            messageList
            replyBar
            composer
        }
        .background(Theme.chatBackground(bgColor).ignoresSafeArea())
        .overlay(dialogView)
        .sheet(item: $sheet) { s in sheetView(s) }
        .task { await open() }
        .onDisappear(perform: close)
        .onChange(of: draft) { t in
            if !t.isEmpty { store.sendTyping(chatId) }
        }
        .onChange(of: list.count) { _ in store.markRead(chatId) }
        .onChange(of: recorder.seconds) { s in
            if s >= 300 && recorder.recording { sendVoice() }
        }
        .onChange(of: recorder.denied) { denied in
            if denied {
                store.notice = "Sesli mesaj için mikrofon izni gerekli."
                recorder.denied = false
            }
        }
        .onChange(of: chat == nil) { gone in
            if gone { store.pop() }
        }
    }

    func open() async {
        store.openChatId = chatId
        if draft.isEmpty { draft = store.extras.drafts[chatId] ?? "" }
        await store.loadMessages(chatId)
        store.markRead(chatId)
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            now = Date()
            if !store.connected && Int(now.timeIntervalSince1970) % 3 == 0 { await store.loadMessages(chatId) }
        }
    }

    func close() {
        if store.openChatId == chatId { store.openChatId = nil }
        if editing == nil { store.setDraft(chatId, draft) }
        if recorder.recording { _ = recorder.stop() }
        Player.shared.stop()
    }

    // MARK: ust kisim
    var header: some View {
        GradientBar {
            HStack(spacing: 0) {
                BackArrow { store.pop() }
                Button { store.push(.details(chatId)) } label: {
                    HStack(spacing: 10) {
                        if let c = chat {
                            Avatar(name: store.title(c), path: store.photoPath(c), size: 40, group: c.isGroup)
                            VStack(alignment: .leading, spacing: 0) {
                                HStack(spacing: 5) {
                                    Text(store.title(c)).font(.system(size: 17, weight: .bold)).foregroundColor(.white).lineLimit(1)
                                    if store.isOfficialChat(c) { VerifiedBadge(size: 16) }
                                }
                                if !subtitle.isEmpty {
                                    Text(subtitle).font(.system(size: 12)).foregroundColor(Color.white.opacity(0.92)).lineLimit(1)
                                }
                            }
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                callButton(.phone, video: false)
                callButton(.video, video: true)
            }
            .padding(.trailing, 8)
            .padding(.vertical, 6)
        }
    }

    func callButton(_ icon: G, video: Bool) -> some View {
        Button {
            if let c = chat { CallManager.shared.start(c, video: video) }
        } label: {
            Ic(icon, 24, .white).frame(width: 44, height: 44)
        }
    }

    var subtitle: String {
        guard let c = chat else { return "" }
        let typers = c.members.filter { m in
            guard m.id != store.me?.id, let t = store.typing[chatId + "|" + m.id] else { return false }
            return now.timeIntervalSince(t) < 4
        }
        let firstName: (String) -> String = { $0.components(separatedBy: " ").first ?? $0 }
        var base = ""
        if let first = typers.first {
            base = c.isGroup ? firstName(first.name) + " yazıyor…" : "yazıyor…"
        } else if c.isGroup {
            base = c.members.map { firstName($0.name) }.joined(separator: ", ")
        } else if store.other(c)?.online == true {
            base = "çevrimiçi"
        }
        if c.ttl > 0 {
            return (base.isEmpty ? "" : base + " · ") + "kaybolan mesajlar: " + ttlName(c.ttl)
        }
        return base
    }

    @ViewBuilder var banners: some View {
        if let c = chat, c.pinned > 0, let m = list.first(where: { $0.num == c.pinned && !$0.isDeleted }) {
            HStack(spacing: 8) {
                Ic(.pin, 18, barInk)
                VStack(alignment: .leading, spacing: 0) {
                    Text("Sabitlenmiş mesaj").font(.system(size: 11, weight: .bold)).foregroundColor(Theme.orange)
                    Text(snippet(m)).font(.system(size: 13)).foregroundColor(barInk).lineLimit(1)
                }
                Spacer()
                Button { store.pin(chatId, nil) } label: { Ic(.close, 18, barInk).padding(12) }
            }
            .padding(.leading, 12)
            .padding(.vertical, 2)
            .background(barColor)
            .contentShape(Rectangle())
            .onTapGesture { jump = m.num }
        }
    }

    func snippet(_ m: Msg) -> String {
        if let f = m.file { return fileLabel(f) }
        return m.text
    }

    // MARK: liste
    var shown: [Msg] {
        list.filter { m in
            if case .todoAdd = m.kind { return false }
            return true
        }
    }

    var actions: BubbleActions {
        BubbleActions(
            menu: { dialog = .message($0) },
            image: { sheet = .image($0, $1) },
            once: { sheet = .onceImage($0) },
            video: { sheet = .videoPlay($0) },
            share: { sheet = .share($0) },
            addTodo: { dialog = .addTodo($0) }
        )
    }

    /// Her gunun ilk mesajinin anahtarlari.
    var dayStarts: Set<String> {
        var out = Set<String>()
        var last = ""
        for m in shown {
            let title = dayTitle(m.createdAt)
            if title != last { out.insert(m.key); last = title }
        }
        return out
    }

    var messageList: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if store.hasMore[chatId] == true {
                        MTextButton(title: "Eski mesajları yükle") {
                            Task { await store.loadMessages(chatId, older: true) }
                        }
                    } else {
                        Text("Mesajlar uçtan uca şifrelidir (AES-256). Sunucu içeriği okuyamaz.")
                            .font(.system(size: 12))
                            .foregroundColor(Theme.muted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(barColor)
                            .cornerRadius(10)
                            .padding(8)
                    }
                    let starts = dayStarts
                    ForEach(shown) { m in
                        if starts.contains(m.key) { DayChip(ms: m.createdAt) }
                        Bubble(msg: m, actions: actions).id(m.key)
                    }
                    Color.clear.frame(height: 1).id("bottom")
                }
                .padding(.vertical, 8)
            }
            .onChange(of: list.last?.key) { _ in scrollDown(proxy) }
            .onChange(of: jump) { n in
                if let n = n, let m = list.first(where: { $0.num == n }) {
                    withAnimation { proxy.scrollTo(m.key, anchor: .center) }
                    jump = nil
                }
            }
            .onAppear { scrollDown(proxy) }
        }
    }

    func scrollDown(_ proxy: ScrollViewProxy) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
            proxy.scrollTo("bottom", anchor: .bottom)
        }
    }

    // MARK: yazma alani
    @ViewBuilder var replyBar: some View {
        if let m = editing ?? reply, !recorder.recording {
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    Text(editing != nil ? "Mesajı düzenle" : "Yanıt: " + store.senderName(chatId, m.senderId))
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(Theme.orange)
                    Text(snippet(m)).font(.system(size: 13)).foregroundColor(Theme.muted).lineLimit(1)
                }
                Spacer()
                Button(action: cancelReply) { Ic(.close, 18, barInk).padding(12) }
            }
            .padding(.leading, 12)
            .padding(.vertical, 2)
            .background(barColor)
        }
    }

    func cancelReply() {
        if editing != nil { draft = "" }
        reply = nil
        editing = nil
    }

    @ViewBuilder var composer: some View {
        if recorder.recording {
            recordingBar
        } else {
            textBar
        }
    }

    var recordingBar: some View {
        HStack(spacing: 8) {
            Button { _ = recorder.stop() } label: { Ic(.trash, 24, Theme.onSurface).padding(12) }
            Ic(.rec, 16, Color(hex: "#D32F2F"))
            Text(durationText(recorder.seconds) + " / " + durationText(300))
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(Theme.onSurface)
            Spacer()
            roundButton(action: sendVoice) { sendIcon }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    var sendIcon: some View {
        Image(systemName: "paperplane.fill").font(.system(size: 20)).foregroundColor(.white)
    }

    func roundButton<V: View>(action: @escaping () -> Void, @ViewBuilder label: () -> V) -> some View {
        Button(action: action) {
            label()
                .frame(width: 48, height: 48)
                .background(Theme.brand(UserDefaults.standard.string(forKey: "accent") ?? ""))
                .clipShape(Circle())
        }
    }

    var textBar: some View {
        let hasText = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return HStack(alignment: .bottom, spacing: 6) {
            HStack(alignment: .bottom, spacing: 0) {
                if editing == nil {
                    Button { sheet = .photo } label: { Ic(.image, 22, Theme.onSurface).frame(width: 38, height: 48) }
                        .padding(.leading, 6)
                    Button { dialog = .gif } label: {
                        Text("GIF")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(Theme.onSurface)
                            .padding(.horizontal, 3)
                            .padding(.vertical, 1)
                            .overlay(RoundedRectangle(cornerRadius: 5).stroke(Theme.onSurface, lineWidth: 1.5))
                            .frame(width: 38, height: 48)
                    }
                }
                ZStack(alignment: .topLeading) {
                    // Gorunmez yazi, alanin satir sayisina gore uzamasini saglar (en fazla 4 satir).
                    Text(draft.isEmpty ? " " : draft + " ")
                        .font(.system(size: 16))
                        .lineLimit(4)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .opacity(0)
                    if draft.isEmpty {
                        Text("Mesaj").font(.system(size: 16)).foregroundColor(Theme.muted)
                            .padding(.horizontal, 5).padding(.vertical, 8)
                    }
                    TextEditor(text: $draft)
                        .font(.system(size: 16))
                        .foregroundColor(Theme.onSurface)
                }
                .padding(.horizontal, 6)
                .padding(.vertical, 6)
                if editing == nil {
                    Button { dialog = .attach } label: { Ic(.clip, 22, Theme.onSurface).frame(width: 38, height: 48) }
                        .padding(.trailing, 6)
                }
            }
            .frame(minHeight: 48)
            .fixedSize(horizontal: false, vertical: true)
            .background(Theme.inputBg)
            .cornerRadius(26)
            roundButton(action: primaryAction) {
                if hasText || editing != nil { sendIcon } else { Ic(.mic, 24, .white) }
            }
        }
        .padding(6)
    }

    func primaryAction() {
        if !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            sendDraft()
        } else if editing == nil {
            recorder.start()
        }
    }

    func sendDraft() {
        let text = draft
        if let e = editing {
            store.edit(e, text)
        } else {
            store.sendText(chatId, text, reply: reply.map { store.replyRef($0) })
        }
        draft = ""
        reply = nil
        editing = nil
        store.setDraft(chatId, "")
    }

    func sendVoice() {
        guard let result = recorder.stop() else {
            store.notice = "Kayıt çok kısa, gönderilmedi."
            return
        }
        store.sendFile(chatId, result.0, name: "Sesli mesaj.m4a", mime: "audio/mp4", dur: result.1)
    }

    // MARK: diyaloglar
    @ViewBuilder var dialogView: some View {
        if let d = dialog {
            switch d {
            case .attach:
                AttachDialog(direct: chat?.isGroup == false, pick: attach, close: closeDialog)
            case .gif:
                GifDialog(chatId: chatId, close: closeDialog)
            case .poll:
                PollDialog(chatId: chatId, close: closeDialog)
            case .todo:
                TodoDialog(chatId: chatId, close: closeDialog)
            case .code:
                CodeDialog(chatId: chatId, code: draft, sent: { draft = ""; closeDialog() }, close: closeDialog)
            case .location:
                LocationDialog(chatId: chatId, close: closeDialog)
            case .schedule:
                ScheduleDialog(chatId: chatId, text: draft, scheduled: { draft = ""; closeDialog() }, close: closeDialog)
            case .message(let m):
                MessageDialog(
                    msg: m,
                    reply: { editing = nil; reply = m; closeDialog() },
                    edit: { reply = nil; editing = m; draft = m.text; closeDialog() },
                    forward: { dialog = .forward(m) },
                    delete: { dialog = .confirmDelete(m) },
                    download: { f in closeDialog(); download(f) },
                    close: closeDialog
                )
            case .confirmDelete(let m):
                AppDialog(title: "Mesaj silinsin mi?", dismissTitle: "Vazgeç", onDismiss: closeDialog,
                          confirmTitle: "Sil", onConfirm: { store.delete(m); closeDialog() }) {
                    Text("Mesaj herkesten silinir. Bu geri alınamaz.").font(.system(size: 14))
                }
            case .forward(let m):
                ForwardDialog(msg: m, close: closeDialog)
            case .addTodo(let m):
                AddTodoDialog(msg: m, close: closeDialog)
            }
        }
    }

    func closeDialog() { dialog = nil }

    func attach(_ what: String) {
        dialog = nil
        switch what {
        case "photo": sheet = .photo
        case "video": sheet = .video
        case "music": sheet = .music
        case "document": sheet = .document
        case "once": sheet = .once
        case "note": sheet = .note
        case "sticker": sheet = .sticker
        case "gif": dialog = .gif
        case "poll": dialog = .poll
        case "location": dialog = .location
        case "code": dialog = .code
        case "todo": dialog = .todo
        case "schedule": dialog = .schedule
        default: break
        }
    }

    // MARK: seciciler
    @ViewBuilder func sheetView(_ s: ChatSheet) -> some View {
        switch s {
        case .photo:
            PhotoPicker(videos: false) { picked($0) }
        case .video:
            PhotoPicker(videos: true, videoOnly: true) { picked($0) }
        case .once:
            PhotoPicker(videos: false) { picked($0, once: true) }
        case .sticker:
            PhotoPicker(videos: false) { sticker($0) }
        case .music:
            DocumentPicker(types: [UTType.audio]) { picked($0) }
        case .document:
            DocumentPicker { picked($0) }
        case .note:
            CameraPicker(mode: .note) { url, _ in videoNote(url) }.ignoresSafeArea()
        case .image(let img, let f):
            VStack(spacing: 0) {
                HStack {
                    Spacer()
                    MTextButton(title: "İndir") {
                        sheet = nil
                        download(f)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                ImageViewer(image: img)
            }
        case .export(let url):
            ExportPicker(url: url)
        case .onceImage(let img):
            OnceViewer(image: img) { sheet = nil }
        case .videoPlay(let url):
            Downloadable(url: url, video: true) { VideoViewer(url: url) }
        case .share(let url):
            Downloadable(url: url) { FilePreview(url: url) }
        }
    }

    /// Fotograf ve video galeriye, diger dosyalar secilen klasore.
    func download(_ f: FileInfo) {
        Task { @MainActor in
            do {
                let url = try await store.fetchFile(chatId, f)
                let video = f.mime.hasPrefix("video/")
                if video || f.mime.hasPrefix("image/") {
                    saveToGallery(url, video: video) { ok in
                        if ok { store.notice = "Galeriye kaydedildi." } else { sheet = .export(url) }
                    }
                } else {
                    sheet = .export(url)
                }
            } catch {
                store.fail(error)
            }
        }
    }

    func picked(_ p: Picked?, once: Bool = false) {
        if let p = p {
            let single = once && p.mime.hasPrefix("image/")
            store.sendFile(chatId, p.data, name: single ? "Tek seferlik.jpg" : p.name, mime: p.mime, once: single)
        }
        sheet = nil
    }

    func sticker(_ p: Picked?) {
        if let p = p, let png = UIImage(data: p.data)?.scaled(512).pngData() {
            store.sendFile(chatId, png, name: stickerName, mime: "image/png")
        }
        sheet = nil
    }

    func videoNote(_ url: URL?) {
        sheet = nil
        guard let source = url else { return }
        let target = chatId
        let s = store
        Task {
            guard let out = await exportMp4(source), let data = try? Data(contentsOf: out) else {
                s.notice = "Video hazırlanamadı."
                return
            }
            s.sendFile(target, data, name: videoNoteName, mime: "video/mp4")
        }
    }
}

func ttlName(_ s: Int) -> String {
    switch s {
    case 86400: return "24 saat"
    case 604800: return "7 gün"
    case 2592000: return "30 gün"
    default: return "Kapalı"
    }
}
