import SwiftUI
import UIKit

// Android InfoUi.kt ("Bilgiler" sekmesi) karsiligi.

struct Announcement: Identifiable {
    let id: String
    let text: String
    let at: Double
}

struct BannedUser: Identifiable {
    let id: String
    let name: String
}

struct SettingsPage: Identifiable {
    let id: String
    let icon: G
    let title: String
    let sub: String
}

private let settingsPages = [
    SettingsPage(id: "profile", icon: .edit, title: "Profil ve gizlilik", sub: "Rehber, fotoğraf, kim görebilir"),
    SettingsPage(id: "security", icon: .lock, title: "Hesap ve güvenlik", sub: "E-posta, kurtarma anahtarı, iki adımlı giriş, çıkış"),
    SettingsPage(id: "look", icon: .image, title: "Görünüm", sub: "Tema ve renkler"),
    SettingsPage(id: "calls", icon: .phone, title: "Aramalar ve arama ekranı", sub: "Görünüm, zil, titreşim"),
    SettingsPage(id: "notif", icon: .chat, title: "Bildirim ve arka plan", sub: "iOS sınırları"),
    SettingsPage(id: "data", icon: .up, title: "Veri ve kalite", sub: "Arama çözünürlüğü, veri tasarrufu"),
    SettingsPage(id: "news", icon: .community, title: "Duyurular", sub: "VatsaBun duyuruları"),
    SettingsPage(id: "about", icon: .info, title: "Hakkında ve güncelleme", sub: "Sürüm, sunucu, iletişim"),
]

private enum InfoDialog {
    case edit, logout, delete, recovery, people, color(String)
    case twoFactor(Bool)
}

private let swatches = [
    "#000000", "#FFFFFF", "#18B764", "#FF8A00", "#3F8EFC", "#8E5CF5",
    "#E53935", "#EC407A", "#FFEB3B", "#D9FDD3", "#EFE7DC", "#1F2937",
]

struct SettingsView: View {
    @EnvironmentObject var store: Store
    @ObservedObject var updater = Updater.shared
    @AppStorage("theme") var theme = 0
    @AppStorage("accent") var accent = ""
    @AppStorage("outColor") var outColor = ""
    @AppStorage("inColor") var inColor = ""
    @AppStorage("bgColor") var bgColor = ""
    @AppStorage("callQuality") var callQuality = 75
    @AppStorage("dataSaver") var dataSaver = false
    @State private var dialog: InfoDialog? = nil
    @State var page: String? = nil
    @State var pickPhoto = false
    @State var visibility = "everyone"
    @State var allow: Set<String> = []
    @State var announcements: [Announcement] = []
    @State var banned: [BannedUser] = []
    @State var broadcast = ""
    @State var banQuery = ""
    @State var found: [Person] = []

    var body: some View {
        Group {
            if let p = page { subPage(p) } else { mainList }
        }
        .overlay(dialogView)
        .sheet(isPresented: $pickPhoto) { PhotoPicker(videos: false, done: setPhoto) }
        .task { await load() }
    }

    var mainList: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                profileCard
                HLine()
                navRow(.star, "Yıldızlı mesajlar") { store.push(.starred) }
                navRow(.qr, "QR kodum / QR tara") { store.push(.qr) }
                HLine()
                ForEach(settingsPages) { p in pageRow(p) }
            }
            .padding(.bottom, 100)
        }
    }

    func pageRow(_ p: SettingsPage) -> some View {
        Button { page = p.id } label: {
            HStack(spacing: 14) {
                Ic(p.icon, 22, Theme.orange)
                VStack(alignment: .leading, spacing: 2) {
                    Text(p.title).font(.system(size: 16)).foregroundColor(Theme.onSurface)
                    Text(p.sub).font(.system(size: 12)).foregroundColor(Theme.muted)
                }
                Spacer()
                Text("›").font(.system(size: 22)).foregroundColor(Theme.muted)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
    }

    func subPage(_ p: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Button { page = nil } label: {
                HStack(spacing: 12) {
                    Text("‹").font(.system(size: 26)).foregroundColor(Theme.orange)
                    Text(settingsPages.first { $0.id == p }?.title ?? "").font(.system(size: 18, weight: .bold)).foregroundColor(Theme.onSurface)
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            HLine()
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    pageContent(p)
                }
                .padding(.bottom, 100)
            }
            .id(p)
        }
    }

    @ViewBuilder func pageContent(_ p: String) -> some View {
        switch p {
        case "profile":
            ContactsSection()
            photoSection
            privacySection
        case "security":
            InfoRow(title: "E-posta", value: store.me?.email ?? "")
            InfoRow(title: "Telefon (isteğe bağlı)", value: (store.me?.phone ?? "").isEmpty ? "Eklenmedi" : (store.me?.phone ?? ""))
            securitySection
            twoFactorSection
            accountSection
        case "look":
            appearanceSection
            colorSection
        case "calls":
            CallSettingsSection()
        case "notif":
            SectionTitle("ARKA PLAN")
            note("iOS, kapalı uygulamaya ücretli Apple geliştirici hesabı olmadan bildirim göndertmez. Uygulama arka plana geçince kısa bir süre bağlı kalır.")
        case "data":
            callSection
        case "news":
            announcementSection
            adminSection
        default:
            aboutSection
        }
    }

    func navRow(_ icon: G, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Ic(icon, 22, Theme.onSurface)
                Text(label).font(.system(size: 16)).foregroundColor(Theme.onSurface)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
    }

    func note(_ text: String) -> some View {
        Text(text).font(.system(size: 12)).foregroundColor(Theme.muted)
            .padding(.horizontal, 16)
            .padding(.vertical, 2)
    }

    var avatarPath: String? {
        guard let m = store.me else { return nil }
        return Avatar.user(m.id, m.avatarV)
    }

    var profileCard: some View {
        Button { dialog = .edit } label: {
            HStack(spacing: 14) {
                Avatar(name: store.me?.name ?? "?", path: avatarPath, size: 64)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(store.me?.name ?? "").font(.system(size: 20, weight: .bold)).foregroundColor(Theme.onSurface)
                        if store.me?.official == true { VerifiedBadge(size: 18) }
                    }
                    Text((store.me?.about ?? "").isEmpty ? "Müsait" : (store.me?.about ?? "")).font(.system(size: 14)).foregroundColor(Theme.muted)
                    Text("Düzenlemek için dokun").font(.system(size: 12)).foregroundColor(Theme.orange)
                }
                Spacer()
            }
            .padding(16)
            .contentShape(Rectangle())
        }
    }

    @ViewBuilder var securitySection: some View {
        SectionTitle("GÜVENLİK")
        InfoRow(title: "Mesaj ve dosya şifreleme", value: "AES-256-GCM (cihazında şifrelenir, sunucu içeriği okuyamaz)")
        InfoRow(title: "Anahtar paylaşımı", value: "ECDH P-384 + HKDF-SHA512")
        InfoRow(title: "Bütünlük", value: "Dosyalar SHA-512 ile doğrulanır; parolan sunucuya gönderilmez (PBKDF2-SHA512)")
        SectionTitle("HESAP KURTARMA")
        InfoRow(title: "Kurtarma anahtarı", value: store.me?.hasRecovery == true
                ? "Oluşturuldu. Parolanı unutursan e-posta kodu + anahtarınla tüm mesajların geri gelir."
                : "Henüz yok. Parolanı unutursan mesajların kurtarılamaz; bir anahtar oluşturmanı öneririz.")
        MButton(title: store.me?.hasRecovery == true ? "Yeni kurtarma anahtarı oluştur" : "Kurtarma anahtarı oluştur") {
            dialog = .recovery
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    @ViewBuilder var appearanceSection: some View {
        SectionTitle("GÖRÜNÜM")
        HStack(spacing: 0) {
            ForEach(Array(["Sistem", "Açık", "Koyu", "Siyah"].enumerated()), id: \.offset) { pair in
                RadioRow(label: pair.element, selected: theme == pair.offset) { theme = pair.offset }
                    .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, 8)
    }

    @ViewBuilder var photoSection: some View {
        SectionTitle("PROFİL FOTOĞRAFI")
        HStack(spacing: 14) {
            Avatar(name: store.me?.name ?? "?", path: avatarPath, size: 72)
            VStack(alignment: .leading, spacing: 4) {
                MButton(title: "Fotoğraf seç", full: false) { pickPhoto = true }
                if (store.me?.avatarV ?? 0) > 0 {
                    MTextButton(title: "Fotoğrafı kaldır") { store.run { try await store.setAvatar(nil) } }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    @ViewBuilder var privacySection: some View {
        SectionTitle("PROFİLİMİ KİM GÖREBİLİR")
        VStack(alignment: .leading, spacing: 0) {
            RadioRow(label: "Herkes", selected: visibility == "everyone") { save("everyone", allow) }
            RadioRow(label: "Kayıtlı kişilerim (ortak sohbetim olanlar)", selected: visibility == "contacts") { save("contacts", allow) }
            RadioRow(label: "Yalnız seçtiğim kişiler", selected: visibility == "selected") { save("selected", allow) }
            if visibility == "selected" {
                MTextButton(title: "Kişileri seç (\(allow.count))") { dialog = .people }
            }
        }
        .padding(.horizontal, 16)
        note("Profil fotoğrafın, hakkında yazın ve durumların bu ayara göre görünür.")
    }

    @ViewBuilder var twoFactorSection: some View {
        SectionTitle("İKİ / ÜÇ ADIMLI DOĞRULAMA")
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Girişte ek kod iste").font(.system(size: 15))
                Text("Parolanın yanında e-postana kod gelir. Telefon eklediysen ve sunucuda SMS hizmeti varsa ikinci bir kod da gelir.")
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
            }
            Spacer()
            Toggle("", isOn: Binding(get: { store.me?.twoFactor == true }, set: { dialog = .twoFactor($0) })).labelsHidden()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    @ViewBuilder var announcementSection: some View {
        SectionTitle("VATSABUN DUYURULARI")
        if announcements.isEmpty { note("Henüz duyuru yok.") }
        ForEach(announcements) { a in
            VStack(alignment: .leading, spacing: 2) {
                LinkText(text: a.text, size: 14)
                Text(timeText(a.at)).font(.system(size: 11)).foregroundColor(Theme.muted)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
        }
    }

    @ViewBuilder var adminSection: some View {
        if store.me?.official == true {
            SectionTitle("YÖNETİCİ PANELİ")
            VStack(alignment: .leading, spacing: 8) {
                MField(label: "Herkese duyuru (şifresiz)", text: $broadcast)
                MButton(title: "Herkese gönder", enabled: !broadcast.trimmingCharacters(in: .whitespaces).isEmpty, action: send)
                Text("Kullanıcı banla").font(.system(size: 15, weight: .semibold)).padding(.top, 8)
                HStack {
                    MField(label: "E-posta veya telefon", text: $banQuery, keyboard: .emailAddress)
                    MButton(title: "Ara", full: false) {
                        store.run { found = try await store.searchUsers(banQuery) }
                    }
                }
                ForEach(found) { p in
                    HStack {
                        Text(p.name)
                        Spacer()
                        MTextButton(title: "Banla", color: Theme.error) { ban(p.id, true) }
                    }
                }
                ForEach(banned) { u in
                    HStack {
                        Text(u.name + " (banlı)")
                        Spacer()
                        MTextButton(title: "Banı kaldır") { ban(u.id, false) }
                    }
                }
            }
            .padding(.horizontal, 16)
        }
    }

    @ViewBuilder var colorSection: some View {
        SectionTitle("RENKLER")
        colorRow("Üst bar ve vurgu", accent, "accent")
        colorRow("Gönderdiğim mesaj", outColor, "outColor")
        colorRow("Gelen mesaj", inColor, "inColor")
        colorRow("Sohbet arka planı", bgColor, "bgColor")
        MTextButton(title: "Renkleri varsayılana döndür") {
            accent = ""
            outColor = ""
            inColor = ""
            bgColor = ""
        }
        .padding(.horizontal, 8)
    }

    func colorRow(_ title: String, _ current: String, _ key: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.system(size: 15))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    Button { UserDefaults.standard.set("", forKey: key) } label: {
                        Text("Varsayılan")
                            .font(.system(size: 12, weight: current.isEmpty ? .bold : .regular))
                            .foregroundColor(Theme.onSurface)
                            .padding(.horizontal, 10)
                            .frame(height: 32)
                            .overlay(Capsule().stroke(current.isEmpty ? Theme.primary : Theme.outline, lineWidth: current.isEmpty ? 2 : 1))
                    }
                    ForEach(swatches, id: \.self) { c in
                        Button { UserDefaults.standard.set(c, forKey: key) } label: {
                            Circle()
                                .fill(Color(hex: c))
                                .frame(width: 32, height: 32)
                                .overlay(Circle().stroke(current == c ? Theme.primary : Theme.outline, lineWidth: current == c ? 3 : 1))
                        }
                    }
                }
                .padding(2)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    @ViewBuilder var callSection: some View {
        SectionTitle("ARAMA KALİTESİ VE VERİ")
        Text("Arama ve ekran paylaşımı çözünürlüğü").font(.system(size: 15)).padding(.horizontal, 16).padding(.vertical, 4)
        VStack(alignment: .leading, spacing: 0) {
            ForEach([100, 75, 50], id: \.self) { q in
                RadioRow(label: "%\(q)" + (q == 75 ? " (önerilen)" : ""), selected: callQuality == q) { callQuality = q }
            }
        }
        .padding(.horizontal, 16)
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Veri tasarrufu").font(.system(size: 15))
                Text("Aramalarda en düşük çözünürlük ve akıcılık kullanılır.").font(.system(size: 12)).foregroundColor(Theme.muted)
            }
            Spacer()
            Toggle("", isOn: $dataSaver).labelsHidden()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    @ViewBuilder var aboutSection: some View {
        SectionTitle("SUNUCU")
        InfoRow(title: "Adres", value: server)
        InfoRow(title: "Durum", value: store.connected ? "Bağlı" : "Bağlanıyor… (ücretsiz sunucu uykudaysa 1 dakikaya kadar sürebilir)")
        SectionTitle("İLETİŞİM")
        if !contactEmail.isEmpty { InfoRow(title: "Geliştirici", value: contactEmail) }
        InfoRow(title: "Sürüm", value: "VatsaBun \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") (build \(Updater.build))")
        MButton(title: updater.url != nil ? "Yeni sürümü indir (\(updater.latest))" : (updater.checking ? "Denetleniyor…" : "Güncellemeleri denetle")) {
            if let u = updater.url {
                UIApplication.shared.open(u)
                return
            }
            Task {
                let result = await updater.check(force: true)
                if result == true {
                    store.notice = "Yeni sürüm var! Üstteki banda dokun."
                } else if result == false {
                    store.notice = "Uygulama güncel."
                } else {
                    store.notice = "Güncelleme denetlenemedi (depo herkese açık olmalı)."
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    @ViewBuilder var accountSection: some View {
        SectionTitle("HESAP")
        VStack(spacing: 8) {
            MButton(title: "Çıkış yap") { dialog = .logout }
            MButton(title: "Hesabımı sil", color: Theme.error) { dialog = .delete }
        }
        .padding(.horizontal, 16)
    }

    @ViewBuilder var dialogView: some View {
        if let d = dialog {
            switch d {
            case .edit:
                EditProfileDialog(close: closeDialog)
            case .logout:
                AppDialog(title: "Çıkış yapılsın mı?", dismissTitle: "Vazgeç", onDismiss: closeDialog,
                          confirmTitle: "Çıkış yap", onConfirm: { closeDialog(); store.logout() }) {
                    Text("Tekrar girişte parolanla eski mesajlarını açabilirsin. Parolanı unutursan mesajlar kurtarılamaz.").font(.system(size: 14))
                }
            case .delete:
                PasswordDialog(title: "Hesap silinsin mi?",
                               message: "Hesabın sunucudan silinir ve gruplardan çıkarılırsın. Bu geri alınamaz. Onaylamak için parolanı gir.",
                               confirm: "Sil", color: Theme.error, close: closeDialog) { pw in
                    try await store.deleteAccount(pw)
                }
            case .twoFactor(let on):
                PasswordDialog(title: on ? "Doğrulamayı aç" : "Doğrulamayı kapat", message: "Onaylamak için parolanı gir.",
                               confirm: "Onayla", color: Theme.primary, close: closeDialog) { pw in
                    try await store.setTwoFactor(on, pw)
                }
            case .recovery:
                RecoveryKeyDialog(close: closeDialog)
            case .people:
                AppDialog(title: "Kimler görebilsin?", dismissTitle: "Vazgeç", onDismiss: closeDialog,
                          confirmTitle: "Kaydet", onConfirm: { save(visibility, allow); closeDialog() }, scrollHeight: 280) {
                    if store.contacts.isEmpty { Text("Henüz kişin yok.") }
                    ForEach(store.contacts) { p in
                        CheckRow(label: p.name, on: allow.contains(p.id)) {
                            if allow.contains(p.id) { allow.remove(p.id) } else { allow.insert(p.id) }
                        }
                    }
                }
            case .color:
                EmptyView()
            }
        }
    }

    func closeDialog() { dialog = nil }

    func load() async {
        if let r = try? await Net.call("GET", "/api/me/privacy") {
            visibility = r.str("visibility")
            allow = Set(r.list("allow").map { $0.str("id") })
        }
        if let r = try? await Net.call("GET", "/api/broadcasts") {
            announcements = r.list("broadcasts").map { Announcement(id: $0.str("id"), text: $0.str("text"), at: $0.dbl("createdAt")) }
        }
        if store.me?.official == true { await loadBanned() }
    }

    func loadBanned() async {
        if let r = try? await Net.call("GET", "/api/admin/banned") {
            banned = r.list("users").map { BannedUser(id: $0.str("id"), name: $0.str("name")) }
        }
    }

    func save(_ v: String, _ list: Set<String>) {
        visibility = v
        store.run { try await Net.call("PUT", "/api/me/privacy", ["visibility": v, "allow": Array(list)]) }
    }

    func send() {
        let text = broadcast
        store.run {
            let r = try await Net.call("POST", "/api/admin/broadcast", ["text": text])
            store.notice = "Gönderildi (\(r.int("recipients")) kişi)."
            broadcast = ""
            await load()
        }
    }

    func ban(_ userId: String, _ on: Bool) {
        store.run {
            try await Net.call("POST", "/api/admin/ban", ["userId": userId, "banned": on])
            found = []
            await loadBanned()
        }
    }

    func setPhoto(_ p: Picked?) {
        pickPhoto = false
        guard let p = p, let jpeg = UIImage(data: p.data)?.squareJPEG(512) else { return }
        store.run { try await store.setAvatar(jpeg) }
    }
}

struct EditProfileDialog: View {
    @EnvironmentObject var store: Store
    let close: () -> Void
    @State var name = ""
    @State var about = ""
    @State var phone = ""
    @State var error = ""

    var body: some View {
        AppDialog(title: "Profili düzenle", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Kaydet", onConfirm: save) {
            MField(label: "Ad", text: $name)
            MField(label: "Hakkımda", text: $about)
            MField(label: "Telefon (isteğe bağlı)", text: $phone, keyboard: .phonePad)
            if !error.isEmpty { Text(error).font(.system(size: 13)).foregroundColor(Theme.error) }
        }
        .onAppear {
            name = store.me?.name ?? ""
            about = store.me?.about ?? ""
            phone = store.me?.phone ?? ""
        }
    }

    func save() {
        if name.trimmingCharacters(in: .whitespaces).isEmpty { return }
        Task {
            do {
                try await store.updateProfile(name: String(name.prefix(40)), about: String(about.prefix(140)), phone: phone)
                close()
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}

struct PasswordDialog: View {
    let title: String
    let message: String
    let confirm: String
    let color: Color
    let close: () -> Void
    let action: @MainActor (String) async throws -> Void
    @State var password = ""
    @State var error = ""
    @State var busy = false

    var body: some View {
        AppDialog(title: title, dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: confirm, confirmColor: color, onConfirm: run) {
            Text(message).font(.system(size: 14))
            MField(label: "Parola", text: $password, secure: true)
            if !error.isEmpty { Text(error).font(.system(size: 13)).foregroundColor(Theme.error) }
        }
    }

    func run() {
        if password.isEmpty || busy { return }
        busy = true
        error = ""
        Task {
            do {
                try await action(password)
                close()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

/// Kurtarma anahtarini uretir ve bir kez gosterir.
struct RecoveryKeyDialog: View {
    @EnvironmentObject var store: Store
    let close: () -> Void
    @State var key = ""
    @State var error = ""
    @State var busy = false

    var body: some View {
        AppDialog(title: key.isEmpty ? "Kurtarma anahtarı" : "Anahtarını kaydet!",
                  dismissTitle: key.isEmpty ? "Sonra" : nil,
                  onDismiss: { if key.isEmpty { close() } },
                  confirmTitle: key.isEmpty ? (busy ? "Üretiliyor…" : "Oluştur") : "Kaydettim",
                  onConfirm: { if key.isEmpty { create() } else { close() } }) {
            if key.isEmpty {
                Text("Parolanı unutursan bu anahtar ve e-posta kodunla hesabını mesajlarınla birlikte geri açarsın. Anahtarı sunucu bilmez; kaybedersen yeniden üretmen gerekir. Yeni anahtar üretince eskisi geçersiz olur.")
                    .font(.system(size: 14))
            } else {
                Text(key).font(.system(size: 20, weight: .bold, design: .monospaced))
                Text("Bunu bir yere yaz ya da kopyalayıp güvenli bir yerde sakla. Bir daha gösterilmez.").font(.system(size: 13))
                MTextButton(title: "Kopyala") {
                    UIPasteboard.general.string = key
                    store.notice = "Kopyalandı."
                }
            }
            if !error.isEmpty { Text(error).font(.system(size: 13)).foregroundColor(Theme.error) }
        }
    }

    func create() {
        if busy { return }
        busy = true
        error = ""
        Task {
            do {
                key = try await store.createRecoveryKey()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}
