import SwiftUI
import UIKit
import AVKit

// Android ChatUi.kt / Extra25.kt / Features.kt balonlarinin karsiligi.

struct BubbleActions {
    var menu: (Msg) -> Void
    var image: (UIImage, FileInfo) -> Void
    var once: (UIImage) -> Void
    var video: (URL) -> Void
    var share: (URL) -> Void
    var addTodo: (Msg) -> Void
}

struct BubbleShape: Shape {
    let mine: Bool

    func path(in r: CGRect) -> Path {
        let big: CGFloat = 12
        let bl: CGFloat = mine ? 12 : 2
        let br: CGFloat = mine ? 2 : 12
        var p = Path()
        p.move(to: CGPoint(x: r.minX + big, y: r.minY))
        p.addArc(tangent1End: CGPoint(x: r.maxX, y: r.minY), tangent2End: CGPoint(x: r.maxX, y: r.maxY), radius: big)
        p.addArc(tangent1End: CGPoint(x: r.maxX, y: r.maxY), tangent2End: CGPoint(x: r.minX, y: r.maxY), radius: br)
        p.addArc(tangent1End: CGPoint(x: r.minX, y: r.maxY), tangent2End: CGPoint(x: r.minX, y: r.minY), radius: bl)
        p.addArc(tangent1End: CGPoint(x: r.minX, y: r.minY), tangent2End: CGPoint(x: r.maxX, y: r.minY), radius: big)
        p.closeSubpath()
        return p
    }
}

struct Bubble: View {
    @EnvironmentObject var store: Store
    @AppStorage("outColor") var outColor = ""
    @AppStorage("inColor") var inColor = ""
    let msg: Msg
    let actions: BubbleActions

    var mine: Bool { msg.senderId == store.me?.id }
    var textColor: Color { Theme.readable(mine ? outColor : inColor) }
    var softColor: Color { textColor.opacity(0.6) }
    var side: CGFloat { max(44, UIScreen.main.bounds.width - 316) }

    var body: some View {
        HStack(spacing: 0) {
            if mine { Spacer(minLength: side) }
            VStack(alignment: mine ? .trailing : .leading, spacing: 0) {
                bubble
                reactionsLine
            }
            if !mine { Spacer(minLength: side) }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 2)
    }

    var bubble: some View {
        VStack(alignment: .trailing, spacing: 2) {
            VStack(alignment: .leading, spacing: 3) {
                senderLine
                replyLine
                content
            }
            footer
        }
        .foregroundColor(textColor)
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(BubbleShape(mine: mine).fill(Theme.bubble(mine: mine, out: outColor, inner: inColor))
            .shadow(color: Color.black.opacity(0.18), radius: 0.8, x: 0, y: 0.6))
        .contentShape(Rectangle())
        .onTapGesture {}
        .onLongPressGesture { if msg.status == 2 || (msg.num > 0 && !msg.isDeleted) { actions.menu(msg) } }
    }

    @ViewBuilder var senderLine: some View {
        if !mine && store.chat(msg.chatId)?.isGroup == true {
            Text(store.senderName(msg.chatId, msg.senderId)).font(.system(size: 13, weight: .bold)).foregroundColor(Theme.orange)
        }
    }

    @ViewBuilder var replyLine: some View {
        if let r = msg.reply {
            VStack(alignment: .leading, spacing: 1) {
                Text(r.who).font(.system(size: 12, weight: .bold)).foregroundColor(Theme.orange)
                Text(r.text).font(.system(size: 13)).lineLimit(2)
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(textColor.opacity(0.08))
            .cornerRadius(6)
        }
    }

    @ViewBuilder var content: some View {
        switch msg.kind {
        case .text:
            LinkText(text: msg.text, linkColor: Theme.link(mine ? outColor : inColor))
        case .deleted:
            HStack(spacing: 6) {
                Ic(.block, 16, softColor)
                Text("Bu mesaj silindi").font(.system(size: 15)).italic().foregroundColor(softColor)
            }
        case .unreadable:
            HStack(spacing: 6) {
                Ic(.lock, 16, softColor)
                Text("Bu mesaj çözülemedi").font(.system(size: 15)).italic().foregroundColor(softColor)
            }
        case .code(let c):
            CodeContent(code: c)
        case .file(let f):
            if msg.once {
                OnceContent(msg: msg, actions: actions)
            } else {
                FileContent(chatId: msg.chatId, file: f, actions: actions)
            }
        case .poll(let q, let options, let multi):
            PollContent(msg: msg, question: q, options: options, multi: multi, ink: textColor)
        case .loc(let lat, let lon, let until):
            LocationContent(msg: msg, lat: lat, lon: lon, until: until, ink: textColor)
        case .todo(let title, let items):
            TodoContent(msg: msg, title: title, items: items, ink: textColor, actions: actions)
        case .todoAdd:
            EmptyView()
        }
    }

    var footer: some View {
        HStack(spacing: 4) {
            if store.isStarred(msg) { Ic(.starOn, 12, Theme.orange) }
            if msg.edited && !msg.isDeleted { Text("düzenlendi ·") }
            Text(timeText(msg.createdAt))
            if mine && !msg.isDeleted { tick }
        }
        .font(.system(size: 11))
        .foregroundColor(softColor)
    }

    @ViewBuilder var tick: some View {
        if msg.status == 0 {
            Ic(.clock, 14, softColor)
        } else if msg.status == 2 {
            Button { store.retry(msg) } label: {
                Text("Gönderilemedi · tekrar dene").font(.system(size: 11, weight: .bold)).foregroundColor(Theme.error)
            }
        } else if store.readByAll(msg) {
            Ic(.check2, 16, Color(hex: "#34B7F1"))
        } else {
            Ic(.check, 16, softColor)
        }
    }

    @ViewBuilder var reactionsLine: some View {
        if let r = store.reactions[msg.num], !r.isEmpty, msg.num > 0 {
            Text(Array(Set(r.values)).sorted().joined(separator: "") + (r.count > 1 ? " \(r.count)" : ""))
                .font(.system(size: 13))
                .foregroundColor(.white)
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(Capsule().fill(Color(hex: "#2A2F32")))
                .padding(.horizontal, 6)
                .offset(y: -6)
                .padding(.bottom, -6)
        }
    }
}

/// Android highlight(): yorum, dizgi, anahtar sozcuk ve sayilari renklendirir.
func highlight(_ code: String) -> Text {
    let base = Color(hex: "#E6E6E6")
    let pattern = "(//[^\\n]*|#[^\\n]*)|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|\\b(fun|val|var|class|object|if|else|for|while|return|import|package|def|function|const|let|public|private|static|void|int|new|true|false|null|try|catch|when|await|async)\\b|\\b(\\d+(?:\\.\\d+)?)\\b"
    if code.count > 6000 { return Text(code).foregroundColor(base) }
    guard let re = try? NSRegularExpression(pattern: pattern) else { return Text(code).foregroundColor(base) }
    let ns = code as NSString
    var out = Text("")
    var last = 0
    let colors = ["#7F8C8D", "#98C379", "#C678DD", "#D19A66"]
    for m in re.matches(in: code, range: NSRange(location: 0, length: ns.length)).prefix(600) {
        if m.range.location > last {
            out = out + Text(ns.substring(with: NSRange(location: last, length: m.range.location - last))).foregroundColor(base)
        }
        var color = colors[3]
        for g in 1...3 where m.range(at: g).location != NSNotFound {
            color = colors[g - 1]
            break
        }
        out = out + Text(ns.substring(with: m.range)).foregroundColor(Color(hex: color))
        last = m.range.location + m.range.length
    }
    if last < ns.length { out = out + Text(ns.substring(from: last)).foregroundColor(base) }
    return out
}

struct CodeContent: View {
    @EnvironmentObject var store: Store
    let code: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Kod").font(.system(size: 12)).foregroundColor(Color(hex: "#9E9E9E"))
                Spacer()
                Button("Kopyala") {
                    UIPasteboard.general.string = code
                    store.notice = "Kod kopyalandı."
                }
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(Theme.orange)
                .padding(8)
            }
            .padding(.leading, 10)
            ScrollView(.horizontal) {
                highlight(code)
                    .font(.system(size: 13, design: .monospaced))
                    .fixedSize(horizontal: true, vertical: true)
                    .padding(.horizontal, 10)
                    .padding(.bottom, 10)
            }
        }
        .frame(width: 260)
        .background(Color(hex: "#1E1E1E"))
        .cornerRadius(8)
    }
}

struct PollContent: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let question: String
    let options: [String]
    let multi: Bool
    let ink: Color

    var votes: [String: [Int]] { store.votes[msg.num] ?? [:] }
    var mine: [Int] { votes[store.me?.id ?? ""] ?? [] }
    var total: Int { votes.values.filter { !$0.isEmpty }.count }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 6) {
                Ic(.poll, 18, ink)
                Text("Anket").font(.system(size: 12)).foregroundColor(ink.opacity(0.6))
            }
            Text(question).font(.system(size: 16, weight: .bold)).padding(.top, 2)
            Text(multi ? "Birden çok seçenek seçebilirsin" : "Tek seçenek").font(.system(size: 11)).foregroundColor(ink.opacity(0.6))
            ForEach(options.indices, id: \.self) { i in
                Button { pick(i) } label: { option(i) }
                    .padding(.top, 6)
            }
            Text("\(total) oy").font(.system(size: 11)).foregroundColor(ink.opacity(0.6)).padding(.top, 4)
        }
        .frame(width: 240)
    }

    func option(_ i: Int) -> some View {
        let n = votes.values.filter { $0.contains(i) }.count
        let selected = mine.contains(i)
        let fraction: CGFloat = total == 0 ? 0 : CGFloat(n) / CGFloat(total)
        return ZStack(alignment: .leading) {
            ink.opacity(0.08)
            Theme.orange.opacity(0.35).frame(width: 240 * min(1, fraction))
            HStack(spacing: 6) {
                if selected { Ic(.check, 16, ink) }
                Text(options[i]).font(.system(size: 14)).lineLimit(1)
                Spacer()
                Text("\(n)").font(.system(size: 13, weight: .semibold))
            }
            .foregroundColor(ink)
            .padding(.horizontal, 10)
        }
        .frame(width: 240, height: 38)
        .cornerRadius(8)
    }

    func pick(_ i: Int) {
        if msg.num <= 0 { return }
        let selected = mine.contains(i)
        var next: [Int] = []
        if multi {
            next = selected ? mine.filter { $0 != i } : mine + [i]
        } else if !selected {
            next = [i]
        }
        store.vote(msg, next.sorted())
    }
}

struct TodoContent: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let title: String
    let items: [String]
    let ink: Color
    let actions: BubbleActions

    var all: [String] {
        var out = items
        for m in store.messages[msg.chatId] ?? [] where m.num > 0 {
            if case .todoAdd(let ref, let text) = m.kind, ref == msg.num { out.append(text) }
        }
        return Array(out.prefix(100))
    }

    var votes: [String: [Int]] { store.votes[msg.num] ?? [:] }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).font(.system(size: 16, weight: .bold))
            ForEach(Array(all.enumerated()), id: \.offset) { pair in
                Button { toggle(pair.offset) } label: { line(pair.offset, pair.element) }
            }
            if msg.num > 0 && all.count < 100 {
                Button { actions.addTodo(msg) } label: {
                    Text("+ Madde ekle").font(.system(size: 14)).foregroundColor(Theme.orange).padding(.vertical, 6)
                }
            }
        }
        .frame(width: 240, alignment: .leading)
    }

    func line(_ i: Int, _ text: String) -> some View {
        let by = votes.filter { $0.value.contains(i) }.map { store.senderName(msg.chatId, $0.key) }
        let done = !by.isEmpty
        return HStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 5).fill(done ? Theme.orange : ink.opacity(0.15)).frame(width: 20, height: 20)
                if done { Ic(.check, 16, .white) }
            }
            VStack(alignment: .leading) {
                Text(text).font(.system(size: 15)).strikethrough(done).multilineTextAlignment(.leading)
                if done {
                    Text(by.joined(separator: ", ")).font(.system(size: 11)).foregroundColor(ink.opacity(0.6))
                }
            }
            Spacer()
        }
        .foregroundColor(ink)
        .padding(.vertical, 7)
        .contentShape(Rectangle())
    }

    func toggle(_ i: Int) {
        if msg.num <= 0 { return }
        var mine = votes[store.me?.id ?? ""] ?? []
        if let k = mine.firstIndex(of: i) { mine.remove(at: k) } else { mine.append(i) }
        store.vote(msg, mine.sorted())
    }
}

struct LocationContent: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let lat: Double
    let lon: Double
    let until: Double
    let ink: Color

    var label: String {
        if until <= 0 { return "Konum" }
        return until > Date().timeIntervalSince1970 * 1000 ? "Canlı konum · " + listTime(until) + " saatine kadar" : "Canlı konum (bitti)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button {
                if let url = URL(string: "https://maps.apple.com/?q=\(lat),\(lon)") { UIApplication.shared.open(url) }
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Ic(.loc, 28, ink)
                        VStack(alignment: .leading) {
                            Text(label).font(.system(size: 15, weight: .semibold))
                            Text(String(format: "%.5f, %.5f", lat, lon)).font(.system(size: 12)).foregroundColor(ink.opacity(0.6))
                        }
                    }
                    Text("Haritada aç").font(.system(size: 13)).foregroundColor(Theme.orange)
                }
                .foregroundColor(ink)
            }
            if until > Date().timeIntervalSince1970 * 1000 && msg.senderId == store.me?.id && store.liveChatId == msg.chatId {
                MTextButton(title: "Paylaşımı durdur") { store.stopLive() }
            }
        }
        .frame(minWidth: 200, alignment: .leading)
        .padding(.vertical, 4)
    }
}

struct OnceContent: View {
    @EnvironmentObject var store: Store
    let msg: Msg
    let actions: BubbleActions
    @State var busy = false

    var mine: Bool { msg.senderId == store.me?.id }

    var status: String {
        if msg.openedAt > 0 { return "Açıldı" }
        if msg.num <= 0 { return "yükleniyor…" }
        if mine { return "Henüz açılmadı" }
        return busy ? "açılıyor…" : "açmak için dokun"
    }

    var body: some View {
        Button(action: open) {
            HStack(spacing: 8) {
                Ic(.image, 26)
                VStack(alignment: .leading) {
                    Text("Tek seferlik fotoğraf").font(.system(size: 15, weight: .semibold))
                    Text(status).font(.system(size: 12)).opacity(0.6)
                }
            }
            .padding(.vertical, 6)
        }
    }

    func open() {
        if mine || msg.openedAt > 0 || busy || msg.num <= 0 { return }
        busy = true
        Task {
            do {
                let data = try await store.openOnce(msg)
                if let img = UIImage(data: data) { actions.once(img) }
            } catch {
                store.fail(error)
            }
            busy = false
        }
    }
}

struct FileContent: View {
    let chatId: String
    let file: FileInfo
    let actions: BubbleActions

    var body: some View {
        if file.id.isEmpty {
            HStack(spacing: 8) {
                ProgressView()
                Text("Yükleniyor: " + fileLabel(file)).font(.system(size: 14))
            }
        } else if file.name == videoNoteName {
            VideoNoteContent(chatId: chatId, file: file)
        } else if file.mime.hasPrefix("image/") {
            ImageContent(chatId: chatId, file: file, actions: actions)
        } else if file.mime.hasPrefix("audio/") {
            AudioContent(chatId: chatId, file: file)
        } else {
            DocumentContent(chatId: chatId, file: file, actions: actions)
        }
    }
}

struct ImageContent: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let file: FileInfo
    let actions: BubbleActions
    @State var image: UIImage? = nil
    @State var failed = false

    var side: CGFloat { file.name == stickerName ? 140 : 220 }

    var body: some View {
        Group {
            if let img = image {
                picture(img)
            } else if failed {
                MTextButton(title: "Tekrar dene") { Task { await load() } }
            } else {
                ProgressView().frame(width: side, height: side)
            }
        }
        .task(id: file.id) { await load() }
    }

    @ViewBuilder func picture(_ img: UIImage) -> some View {
        if file.mime == "image/gif" {
            AnimatedImageView(image: img).frame(width: side, height: side)
        } else {
            Image(uiImage: img)
                .resizable()
                .scaledToFit()
                .frame(maxWidth: side, maxHeight: side + 60)
                .cornerRadius(8)
                .onTapGesture { actions.image(img, file) }
        }
    }

    func load() async {
        failed = false
        let key = ("file:" + file.id) as NSString
        if let hit = ImageCache.shared.object(forKey: key) {
            image = hit
            return
        }
        do {
            let url = try await store.fetchFile(chatId, file)
            let data = try Data(contentsOf: url)
            let img = file.mime == "image/gif" ? animatedImage(data) : UIImage(data: data)?.scaled(1600)
            if let i = img { ImageCache.shared.setObject(i, forKey: key) }
            image = img
            failed = img == nil
        } catch {
            failed = true
        }
    }
}

struct AudioContent: View {
    @EnvironmentObject var store: Store
    @ObservedObject var player = Player.shared
    let chatId: String
    let file: FileInfo
    @State var url: URL? = nil
    @State var busy = false

    var playing: Bool { url != nil && player.current == url }

    var body: some View {
        Button(action: play) {
            HStack(spacing: 10) {
                Ic(playing ? .pause : .play, 30)
                VStack(alignment: .leading) {
                    Text(file.dur > 0 ? "Sesli mesaj" : file.name).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                    Text(busy ? "yükleniyor…" : (file.dur > 0 ? durationText(file.dur) : sizeText(file.size)))
                        .font(.system(size: 12)).opacity(0.6)
                }
            }
            .frame(minWidth: 180, alignment: .leading)
            .padding(.vertical, 4)
        }
    }

    func play() {
        busy = true
        Task {
            do {
                let local = try await store.fetchFile(chatId, file)
                url = local
                player.toggle(local)
            } catch {
                store.fail(error)
            }
            busy = false
        }
    }
}

struct VideoNoteContent: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let file: FileInfo
    @State var player: AVPlayer? = nil
    @State var busy = false

    var body: some View {
        ZStack {
            Color.black
            if let p = player {
                VideoPlayer(player: p)
                    .onDisappear { p.pause() }
            } else {
                Button(action: load) {
                    if busy {
                        Text("yükleniyor…").font(.system(size: 13)).foregroundColor(.white)
                    } else {
                        Ic(.play, 48, .white)
                    }
                }
            }
        }
        .frame(width: 200, height: 200)
        .clipShape(Circle())
    }

    func load() {
        busy = true
        Task {
            do {
                let url = try await store.fetchFile(chatId, file)
                try? AVAudioSession.sharedInstance().setCategory(.playback)
                let p = AVPlayer(url: url)
                player = p
                p.play()
            } catch {
                store.fail(error)
            }
            busy = false
        }
    }
}

struct DocumentContent: View {
    @EnvironmentObject var store: Store
    let chatId: String
    let file: FileInfo
    let actions: BubbleActions
    @State var busy = false

    var isVideo: Bool { file.mime.hasPrefix("video/") }

    var body: some View {
        Button(action: open) {
            HStack(spacing: 10) {
                Ic(isVideo ? .video : .doc, 28)
                VStack(alignment: .leading) {
                    Text(file.name).font(.system(size: 15, weight: .semibold)).lineLimit(2).multilineTextAlignment(.leading)
                    Text(sizeText(file.size) + (busy ? " · yükleniyor…" : " · açmak için dokun")).font(.system(size: 12)).opacity(0.6)
                }
            }
            .padding(.vertical, 4)
        }
    }

    func open() {
        busy = true
        Task {
            do {
                let url = try await store.fetchFile(chatId, file)
                if isVideo { actions.video(url) } else { actions.share(url) }
            } catch {
                store.fail(error)
            }
            busy = false
        }
    }
}
