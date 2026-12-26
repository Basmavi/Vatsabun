import SwiftUI
import UIKit

// Android HomeUi.kt / DetailsUi.kt / Features.kt karsiliklari: ana ekran, listeler, yeni sohbet/grup, QR, yildizlilar.

enum Screen: Hashable {
    case chat(String)
    case details(String)
    case newChat
    case newGroup
    case channels
    case starred
    case qr
}

/// Android SignedInRoot: en ustteki ekran gosterilir, sol kenardan kaydirinca geri gidilir.
struct SignedInRoot: View {
    @EnvironmentObject var store: Store

    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            if store.hasShare {
                ShareScreen()
            } else if let top = store.stack.last {
                screen(top)
                    .id(top)
                    .gesture(DragGesture(minimumDistance: 30).onEnded { g in
                        if g.startLocation.x < 30 && g.translation.width > 80 { store.pop() }
                    })
            } else {
                HomeScreen()
            }
        }
    }

    @ViewBuilder func screen(_ s: Screen) -> some View {
        switch s {
        case .chat(let id): ChatView(chatId: id)
        case .details(let id): ChatInfoView(chatId: id)
        case .newChat: NewChatScreen()
        case .newGroup: NewGroupScreen()
        case .channels: ChannelsView()
        case .starred: StarredScreen()
        case .qr: QrScreen()
        }
    }
}

struct HomeScreen: View {
    @EnvironmentObject var store: Store
    @ObservedObject var updater = Updater.shared
    @State var askedRecovery = false
    @State var needsRecovery = false

    var body: some View {
        VStack(spacing: 0) {
            GradientBar {
                HStack(spacing: 10) {
                    BrandLogo(size: 34)
                    VStack(alignment: .leading, spacing: 0) {
                        Text("Vatsabun").font(.system(size: 22, weight: .bold)).foregroundColor(.white)
                        Text(store.connected ? "Bağlı · uçtan uca şifreli" : "Bağlanıyor…")
                            .font(.system(size: 12))
                            .foregroundColor(Color.white.opacity(0.9))
                    }
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            updateBanner
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay(fab, alignment: .bottomTrailing)
            navigationBar
        }
        .ignoresSafeArea(.keyboard)
        .overlay(recovery)
        .onAppear { if store.me?.hasRecovery == false { needsRecovery = true } }
        .task {
            await updater.check()
            await store.refreshChats()
        }
    }

    @ViewBuilder var updateBanner: some View {
        if let url = updater.url {
            Button {
                UIApplication.shared.open(url)
            } label: {
                HStack(spacing: 8) {
                    Ic(.up, 20, .white)
                    Text("Yeni sürüm var (\(updater.latest)). İndirmek için dokun.")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Theme.orange)
            }
        }
    }

    @ViewBuilder var content: some View {
        switch store.tab {
        case 1: StatusView()
        case 2: CommunitiesView()
        case 3: ChatListTab(groupsOnly: true)
        case 4: SettingsView()
        default: ChatListTab(groupsOnly: false)
        }
    }

    @ViewBuilder var fab: some View {
        if store.tab == 0 || store.tab == 3 {
            Button {
                store.push(store.tab == 0 ? .newChat : .newGroup)
            } label: {
                Ic(.plus, 28, .white)
                    .frame(width: 56, height: 56)
                    .background(Theme.orange)
                    .cornerRadius(16)
                    .shadow(color: Color.black.opacity(0.25), radius: 6, x: 0, y: 3)
            }
            .padding(16)
        }
    }

    var navigationBar: some View {
        let unread = store.chats.reduce(0) { $0 + $1.unread }
        return HStack(spacing: 0) {
            navItem(0, .chat, "Sohbetler", badge: unread)
            navItem(1, .status, "Durumlar")
            navItem(2, .community, "Topluluk")
            navItem(3, .group, "Gruplar")
            navItem(4, .info, "Bilgiler")
        }
        .padding(.top, 12)
        .padding(.bottom, 12)
        .background(Theme.surface.ignoresSafeArea(edges: .bottom))
    }

    func navItem(_ index: Int, _ icon: G, _ label: String, badge: Int = 0) -> some View {
        let selected = store.tab == index
        return Button {
            store.tab = index
        } label: {
            VStack(spacing: 4) {
                HStack(spacing: 4) {
                    Ic(icon, 22, Theme.onSurface)
                    if badge > 0 {
                        Text("\(badge)").font(.system(size: 12, weight: .bold)).foregroundColor(Theme.onSurface)
                    }
                }
                .frame(width: 64, height: 32)
                .background(selected ? Theme.indicator : Color.clear)
                .clipShape(Capsule())
                Text(label)
                    .font(.system(size: 10, weight: selected ? .bold : .medium))
                    .foregroundColor(selected ? Theme.onSurface : Theme.muted)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
    }

    @ViewBuilder var recovery: some View {
        if needsRecovery && !askedRecovery {
            RecoveryKeyDialog(close: { askedRecovery = true })
        }
    }
}

struct ChatListTab: View {
    @EnvironmentObject var store: Store
    let groupsOnly: Bool

    var list: [Chat] {
        store.chats.filter { (!groupsOnly || $0.isGroup) && !store.isLocked($0.id) }
    }

    var body: some View {
        if list.isEmpty {
            VStack(spacing: 0) {
                Spacer()
                BrandLogo(size: 96)
                Text(!store.chatsLoaded ? "Sohbetler yükleniyor…" : (groupsOnly ? "Henüz grubun yok" : "Henüz sohbetin yok"))
                    .font(.system(size: 18, weight: .bold))
                    .padding(.top, 12)
                Text(groupsOnly ? "＋ düğmesiyle arkadaşlarını e-posta adresleriyle bulup grup kur."
                     : "＋ düğmesiyle bir arkadaşını e-posta adresiyle (veya telefon numarasıyla) bul.")
                    .font(.system(size: 14))
                    .foregroundColor(Theme.muted)
                    .multilineTextAlignment(.center)
                    .padding(.top, 6)
                Spacer()
                if !groupsOnly { LockedChatsRow() }
            }
            .padding(.horizontal, 32)
        } else {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(list) { c in
                        ChatRow(chat: c)
                        HLine(inset: 76)
                    }
                    if !groupsOnly { LockedChatsRow() }
                }
                .padding(.bottom, 88)
            }
        }
    }
}

extension Store {
    func photoPath(_ c: Chat) -> String? {
        if c.isGroup { return Avatar.group(c.id, c.avatarV) }
        guard let o = other(c) else { return nil }
        return Avatar.user(o.id, o.avatarV)
    }

    func isOfficialChat(_ c: Chat) -> Bool { !c.isGroup && other(c)?.official == true }
}

struct ChatRow: View {
    @EnvironmentObject var store: Store
    let chat: Chat

    var time: Double {
        let last = chat.last?.dbl("createdAt") ?? 0
        return last > 0 ? last : chat.createdAt
    }

    var body: some View {
        let draft = store.extras.drafts[chat.id] ?? ""
        Button {
            store.push(.chat(chat.id))
        } label: {
            HStack(spacing: 12) {
                ZStack(alignment: .bottomTrailing) {
                    Avatar(name: store.title(chat), path: store.photoPath(chat), size: 52, group: chat.isGroup)
                    if !chat.isGroup && store.other(chat)?.online == true {
                        Circle().fill(Theme.green).frame(width: 13, height: 13).padding(1)
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(store.title(chat))
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundColor(Theme.onSurface)
                            .lineLimit(1)
                        if store.isOfficialChat(chat) { VerifiedBadge(size: 15) }
                    }
                    Text(store.preview(chat))
                        .font(.system(size: 14))
                        .foregroundColor(draft.isEmpty ? Theme.muted : Theme.orange)
                        .lineLimit(1)
                }
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 4) {
                    Text(listTime(time))
                        .font(.system(size: 12))
                        .foregroundColor(chat.unread > 0 ? Theme.orange : Theme.muted)
                    CountBadge(n: chat.unread)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
    }
}

struct PinDialog: View {
    let title: String
    let hint: String
    let onOk: (String) -> Void
    let onClose: () -> Void
    @State var pin = ""

    var body: some View {
        AppDialog(title: title, dismissTitle: "Vazgeç", onDismiss: onClose, confirmTitle: "Tamam",
                  onConfirm: {
                      if pin.count >= 4 {
                          onOk(pin)
                          pin = ""
                      }
                  }) {
            Text(hint).font(.system(size: 13)).foregroundColor(Theme.muted)
            MField(label: "PIN", text: $pin, secure: true)
                .keyboardType(.numberPad)
        }
    }
}

struct LockedChatsRow: View {
    @EnvironmentObject var store: Store
    @State var ask = false
    @State var show = false
    @State var wrong = false

    var locked: [Chat] { store.chats.filter { store.isLocked($0.id) } }

    var body: some View {
        if !locked.isEmpty {
            Button {
                ask = true
            } label: {
                HStack(spacing: 14) {
                    Ic(.lock, 22, Theme.onSurface)
                    Text("Kilitli sohbetler").font(.system(size: 16)).foregroundColor(Theme.onSurface)
                    Spacer()
                }
                .padding(16)
                .contentShape(Rectangle())
            }
            .fullScreenCover(isPresented: $ask) {
                PinDialog(title: "Kilitli sohbetler", hint: wrong ? "PIN yanlış, tekrar dene." : "PIN'ini gir.", onOk: { p in
                    if store.checkPin(p) {
                        wrong = false
                        ask = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { show = true }
                    } else {
                        wrong = true
                    }
                }, onClose: { ask = false; wrong = false })
            }
            .sheet(isPresented: $show) { lockedList }
        }
    }

    var lockedList: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Kilitli sohbetler").font(.system(size: 22))
                Spacer()
                MTextButton(title: "Kapat") { show = false }
            }
            .padding(16)
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(locked) { c in
                        Button {
                            show = false
                            store.push(.chat(c.id))
                        } label: {
                            Text(store.title(c))
                                .font(.system(size: 17))
                                .foregroundColor(Theme.onSurface)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                        }
                    }
                }
            }
        }
    }
}

/// E-posta veya telefonla kisi arar.
struct UserSearch: View {
    @EnvironmentObject var store: Store
    let actionLabel: String
    var exclude: Set<String> = []
    let onPick: (Person) -> Void
    @State var q = ""
    @State var results: [Person]? = nil
    @State var busy = false
    @State var error = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                MField(label: "E-posta veya telefon", text: $q, keyboard: .emailAddress)
                MButton(title: busy ? "…" : "Ara", full: false,
                        enabled: !busy && !q.trimmingCharacters(in: .whitespaces).isEmpty, action: search)
            }
            if !error.isEmpty { Text(error).font(.system(size: 13)).foregroundColor(Theme.error) }
            if let list = results {
                let shown = list.filter { !exclude.contains($0.id) }
                if shown.isEmpty {
                    Text("Bu bilgiyle kayıtlı (ve eklenebilir) kullanıcı bulunamadı. E-postayı tam ve doğru yazdığından emin ol.")
                        .font(.system(size: 13))
                        .foregroundColor(Theme.muted)
                }
                ForEach(shown) { u in
                    Button {
                        onPick(u)
                    } label: {
                        HStack(spacing: 12) {
                            Avatar(name: u.name, path: Avatar.user(u.id, u.avatarV), size: 44)
                            VStack(alignment: .leading) {
                                Text(u.name).font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                                if !u.about.isEmpty {
                                    Text(u.about).font(.system(size: 13)).foregroundColor(Theme.muted)
                                }
                            }
                            Spacer()
                            Text(actionLabel).font(.system(size: 14, weight: .semibold)).foregroundColor(Theme.primary)
                        }
                        .padding(.vertical, 6)
                        .contentShape(Rectangle())
                    }
                }
            }
        }
    }

    func search() {
        busy = true
        error = ""
        Task {
            do {
                results = try await store.searchUsers(q)
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

struct NewChatScreen: View {
    @EnvironmentObject var store: Store
    @State var busy = false
    @State var error = ""

    var body: some View {
        VStack(spacing: 0) {
            BackBar(title: "Yeni sohbet", subtitle: "E-posta veya telefonla kişi bul") { store.pop() }
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Button {
                        store.replaceTop(.newGroup)
                    } label: {
                        HStack(spacing: 12) {
                            Avatar(name: "Grup", size: 44, group: true)
                            Text("Yeni grup").font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                            Spacer()
                        }
                        .padding(.vertical, 6)
                        .contentShape(Rectangle())
                    }
                    Button {
                        store.push(.qr)
                    } label: {
                        HStack(spacing: 12) {
                            Ic(.qr, 30, Theme.onSurface).frame(width: 44)
                            Text("QR ile kişi ekle").font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.onSurface)
                            Spacer()
                        }
                        .padding(.vertical, 6)
                        .contentShape(Rectangle())
                    }
                    HLine()
                    UserSearch(actionLabel: "Sohbet başlat", onPick: open)
                    if !error.isEmpty { Text(error).foregroundColor(Theme.error) }
                    Text("Kişi, Vatsabun'a bu e-posta (veya eklediği telefon numarası) ile kayıt olmuş ve e-postasını doğrulamış olmalı.")
                        .font(.system(size: 12))
                        .foregroundColor(Theme.muted)
                }
                .padding(16)
            }
        }
    }

    func open(_ u: Person) {
        if busy { return }
        busy = true
        error = ""
        Task {
            do {
                let id = try await store.openDirect(u)
                store.replaceTop(.chat(id))
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

struct NewGroupScreen: View {
    @EnvironmentObject var store: Store
    @State var name = ""
    @State var picked: [Person] = []
    @State var busy = false
    @State var error = ""

    var body: some View {
        VStack(spacing: 0) {
            BackBar(title: "Yeni grup", subtitle: "En az bir kişi ekle") { store.pop() }
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    MField(label: "Grup adı", text: $name)
                    if !picked.isEmpty {
                        Text("Eklenenler (\(picked.count))").font(.system(size: 13, weight: .bold)).foregroundColor(Theme.primary)
                        ForEach(picked) { u in
                            HStack(spacing: 10) {
                                Avatar(name: u.name, path: Avatar.user(u.id, u.avatarV), size: 36)
                                Text(u.name)
                                Spacer()
                                MTextButton(title: "Çıkar") { picked.removeAll { $0.id == u.id } }
                            }
                        }
                        HLine()
                    }
                    UserSearch(actionLabel: "Ekle", exclude: Set(picked.map { $0.id })) { u in
                        if !picked.contains(where: { $0.id == u.id }) { picked.append(u) }
                    }
                    if !error.isEmpty { Text(error).foregroundColor(Theme.error) }
                    MButton(title: busy ? "Oluşturuluyor…" : "Grubu oluştur",
                            enabled: !busy && !name.trimmingCharacters(in: .whitespaces).isEmpty && !picked.isEmpty,
                            action: create)
                }
                .padding(16)
            }
        }
    }

    func create() {
        busy = true
        error = ""
        Task {
            do {
                let id = try await store.createGroup(name, picked)
                store.replaceTop(.chat(id))
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

struct QrScreen: View {
    @EnvironmentObject var store: Store
    @State var scanning = false

    var body: some View {
        VStack(spacing: 0) {
            BackBar(title: "QR kodum") { store.pop() }
            ScrollView {
                VStack(spacing: 10) {
                    if scanning {
                        QRScanner(found: handle).frame(height: 360)
                        MTextButton(title: "Vazgeç") { scanning = false }
                    } else {
                        Image(uiImage: qrImage("vatsabun://u/" + (store.me?.id ?? "")))
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 260, height: 260)
                        Text(store.me?.name ?? "").font(.system(size: 18, weight: .bold))
                        Text("Arkadaşın bu kodu \"QR tara\" ile okutunca seninle sohbet açabilir.")
                            .font(.system(size: 13))
                            .foregroundColor(Theme.muted)
                            .multilineTextAlignment(.center)
                        MButton(title: "QR tara", full: false) { scanning = true }
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity)
            }
        }
    }

    func handle(_ text: String) {
        scanning = false
        let prefix = "vatsabun://u/"
        guard text.hasPrefix(prefix) else {
            store.notice = "Bu bir Vatsabun kişi kodu değil."
            return
        }
        let id = String(text.dropFirst(prefix.count))
        Task {
            do {
                let p = try await store.userById(id)
                let chat = try await store.openDirect(p)
                store.replaceTop(.chat(chat))
            } catch {
                store.fail(error)
            }
        }
    }
}

struct StarredScreen: View {
    @EnvironmentObject var store: Store

    var body: some View {
        VStack(spacing: 0) {
            BackBar(title: "Yıldızlı mesajlar") { store.pop() }
            if store.extras.stars.isEmpty {
                Text("Henüz yıldızlı mesajın yok. Bir mesaja uzun basıp \"Yıldızla\"yı seç. Yıldızlar yalnızca bu cihazda saklanır.")
                    .foregroundColor(Theme.muted)
                    .padding(16)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(store.extras.stars) { s in
                        Button {
                            store.replaceTop(.chat(s.chatId))
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                HStack {
                                    Text("\(s.sender) · \(s.chatName)")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(Theme.orange)
                                        .lineLimit(1)
                                    Spacer()
                                    Text(listTime(s.at)).font(.system(size: 11)).foregroundColor(Theme.muted)
                                }
                                Text(s.text).font(.system(size: 15)).foregroundColor(Theme.onSurface).lineLimit(4)
                                    .multilineTextAlignment(.leading)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                        }
                        HLine()
                    }
                }
            }
        }
    }
}

/// Baska bir uygulamadan gelen dosya veya linki kimlere gidecegini secip yollar.
struct ShareScreen: View {
    @EnvironmentObject var store: Store
    @State var picked: [String] = []

    var what: String {
        let n = store.shareItems.count
        return n > 1 ? "\(n) dosya" : (n == 1 ? "1 dosya" : "Metin")
    }

    // sunucu 10 dakikada 120 dosya kabul ediyor
    var limit: Int { min(20, 100 / max(1, store.shareItems.count)) }

    var body: some View {
        VStack(spacing: 0) {
            GradientBar {
                HStack {
                    VStack(alignment: .leading) {
                        Text("Vatsabun'a gönder").font(.system(size: 18, weight: .bold)).foregroundColor(.white)
                        Text("\(what) - kimlere gitsin seç")
                            .font(.system(size: 12))
                            .foregroundColor(Color.white.opacity(0.9))
                    }
                    Spacer()
                    MTextButton(title: "Vazgeç", color: .white) { store.clearShare() }
                }
                .padding(.leading, 16)
                .padding(.trailing, 4)
                .padding(.vertical, 8)
            }
            if store.chats.isEmpty {
                Text(store.chatsLoaded ? "Henüz sohbetin yok. Önce uygulamadan bir sohbet başlat." : "Sohbetler yükleniyor...")
                    .foregroundColor(Theme.muted)
                    .padding(24)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(store.chats.filter { !store.isLocked($0.id) }) { c in
                        PickRow(chat: c, on: picked.contains(c.id), avatar: 46) {
                            picked = store.togglePick(picked, c.id, max: limit)
                        }
                        .padding(.horizontal, 14)
                        HLine(inset: 72)
                    }
                }
            }
            if let t = store.shareText {
                Text(t).font(.system(size: 13)).foregroundColor(Theme.muted).lineLimit(2)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 4)
            }
            MButton(title: picked.isEmpty ? "Gönder" : "Gönder (\(picked.count))", enabled: !picked.isEmpty) {
                store.sendShared(picked)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }
}
