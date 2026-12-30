import SwiftUI
import UIKit

// Android DetailsUi.kt ChatDetailsScreen karsiligi.

private enum DetailDialog {
    case add, rename, leave, pin, alias
}

struct ChatInfoView: View {
    @EnvironmentObject var store: Store
    let chatId: String
    @State private var dialog: DetailDialog? = nil
    @State var newName = ""
    @State var aliasFor: Member? = nil
    @State var pickPhoto = false
    @State var error = ""

    var body: some View {
        VStack(spacing: 0) {
            BackBar(title: store.chat(chatId)?.isGroup == true ? "Grup bilgisi" : "Kişi bilgisi") { store.pop() }
            if let c = store.chat(chatId) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        head(c)
                        HLine()
                        encryption(c)
                        ttlSection(c)
                        lockSection
                        if c.isGroup { members(c) }
                        if !error.isEmpty { Text(error).foregroundColor(Theme.error).padding(16) }
                        MButton(title: c.isGroup ? "Gruptan ayrıl" : "Sohbeti sil", color: Theme.error) { dialog = .leave }
                            .padding(16)
                    }
                    .padding(.bottom, 24)
                }
            } else {
                Spacer()
            }
        }
        .overlay(dialogView)
        .sheet(isPresented: $pickPhoto) { PhotoPicker(videos: false, done: setPhoto) }
        .onChange(of: store.chat(chatId) == nil) { gone in
            if gone { store.stack = [] }
        }
    }

    func head(_ c: Chat) -> some View {
        VStack(spacing: 4) {
            Avatar(name: store.title(c), path: store.photoPath(c), size: 88, group: c.isGroup)
            Text(store.title(c)).font(.system(size: 22, weight: .bold)).padding(.top, 6)
            if c.isGroup {
                Text("\(c.members.count) üye").foregroundColor(Theme.muted)
            } else if let about = store.other(c)?.about, !about.isEmpty {
                Text(about).foregroundColor(Theme.muted)
            }
            if !c.isGroup, let o = store.other(c) {
                if o.name != o.profileName {
                    Text("Profil adı: \(o.profileName)").font(.system(size: 13)).foregroundColor(Theme.muted)
                }
                MTextButton(title: "İsim ver") { askAlias(o) }
            }
            if c.isGroup && store.isAdmin(c) {
                MTextButton(title: "Grup adını değiştir") {
                    newName = c.name
                    dialog = .rename
                }
                HStack {
                    MTextButton(title: "Grup fotoğrafı değiştir") { pickPhoto = true }
                    if c.avatarV > 0 {
                        MTextButton(title: "Kaldır") {
                            act {
                                try await Net.call("DELETE", "/api/chats/\(chatId)/avatar")
                                await store.refreshChats()
                            }
                        }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(20)
    }

    @ViewBuilder func encryption(_ c: Chat) -> some View {
        SectionTitle("ŞİFRELEME")
        if c.isGroup {
            InfoRow(title: "Grup anahtarı", value: "AES-256-GCM · her üyeye ECDH (P-384) ile ayrı sarılır")
        } else {
            InfoRow(title: "Güvenlik kodu (SHA-512)", value: store.safetyCode(c))
            note("Karşındaki kişiyle bu kodu (yüz yüze veya telefonla) karşılaştır. İkiniz de aynı kodu görüyorsanız görüşmenize kimse karışmamıştır.")
        }
    }

    func note(_ text: String) -> some View {
        Text(text).font(.system(size: 12)).foregroundColor(Theme.muted).padding(.horizontal, 16)
    }

    @ViewBuilder func ttlSection(_ c: Chat) -> some View {
        let canEdit = !c.isGroup || store.isAdmin(c)
        SectionTitle("KAYBOLAN MESAJLAR")
        VStack(alignment: .leading, spacing: 0) {
            ForEach([0, 86400, 604800, 2592000], id: \.self) { s in
                RadioRow(label: ttlName(s), selected: c.ttl == s) {
                    if canEdit { store.setTtl(chatId, s) }
                }
                .opacity(canEdit ? 1 : 0.5)
            }
        }
        .padding(.horizontal, 16)
        note(canEdit ? "Açıkken bundan sonra gönderilen mesajlar seçilen süre sonunda herkesten silinir. Süre mesajın gönderildiği andan başlar; alıcı ekran görüntüsü alabilir."
             : "Bu ayarı yalnızca grup yöneticisi değiştirebilir.")
    }

    @ViewBuilder var lockSection: some View {
        SectionTitle("GİZLİLİK")
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Sohbeti kilitle").font(.system(size: 16))
                Text("Sohbet listeden gizlenir; \"Kilitli sohbetler\" bölümünden PIN ile açılır.")
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
            }
            Spacer()
            Toggle("", isOn: Binding(get: { store.isLocked(chatId) }, set: { on in
                if on && store.extras.pin.isEmpty {
                    dialog = .pin
                } else {
                    store.setLocked(chatId, on)
                }
            }))
            .labelsHidden()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    @ViewBuilder func members(_ c: Chat) -> some View {
        SectionTitle("ÜYELER")
        if store.isAdmin(c) {
            Button { dialog = .add } label: {
                HStack(spacing: 12) {
                    Avatar(name: "+", size: 40)
                    Text("Üye ekle").font(.system(size: 16, weight: .semibold)).foregroundColor(Theme.primary)
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .contentShape(Rectangle())
            }
        }
        note("Bir üyeye yalnız senin göreceğin isim vermek için üstüne dokun.")
        ForEach(c.members) { m in
            HStack(spacing: 12) {
                Avatar(name: m.name, path: Avatar.user(m.id, m.avatarV), size: 40)
                VStack(alignment: .leading) {
                    HStack(spacing: 4) {
                        Text(m.id == store.me?.id ? "\(m.name) (sen)" : m.name).font(.system(size: 15, weight: .semibold))
                        if m.official { VerifiedBadge(size: 14) }
                    }
                    Text([m.role == "admin" ? "yönetici" : "", m.online ? "çevrimiçi" : ""].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.system(size: 12))
                        .foregroundColor(Theme.muted)
                }
                Spacer()
                if store.isAdmin(c) && m.id != store.me?.id && !m.official {
                    MTextButton(title: "Çıkar", color: Theme.error) {
                        act { try await store.removeMember(chatId, m.id) }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
            .onTapGesture { if m.id != store.me?.id { askAlias(m) } }
        }
    }

    func askAlias(_ m: Member) {
        aliasFor = m
        newName = Names.aliasOf(m.id)
        dialog = .alias
    }

    @ViewBuilder var dialogView: some View {
        if let d = dialog, let c = store.chat(chatId) {
            switch d {
            case .alias:
                AppDialog(title: "İsim ver", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Kaydet", onConfirm: {
                    if let m = aliasFor {
                        Names.setAlias(m.id, newName)
                        store.applyNames()
                    }
                    close()
                }) {
                    Text("Profil adı: \(aliasFor?.profileName ?? ""). Verdiğin ismi yalnız sen görürsün; boş bırakırsan kaldırılır.")
                        .font(.system(size: 13))
                    MField(label: "İsim", text: $newName)
                }
            case .add:
                AppDialog(title: "Üye ekle", onDismiss: close, confirmTitle: "Kapat", onConfirm: close, scrollHeight: 360) {
                    UserSearch(actionLabel: "Ekle", exclude: Set(c.members.map { $0.id })) { u in
                        close()
                        act { try await store.addMember(chatId, u.id, u.publicKey) }
                    }
                    Text("Yeni üye, gruptaki eski mesajları da okuyabilir.").font(.system(size: 12)).foregroundColor(Theme.muted)
                }
            case .rename:
                AppDialog(title: "Grup adı", dismissTitle: "Vazgeç", onDismiss: close, confirmTitle: "Kaydet", onConfirm: {
                    let name = String(newName.trimmingCharacters(in: .whitespaces).prefix(60))
                    if name.isEmpty { return }
                    close()
                    act { try await store.renameGroup(chatId, name) }
                }) {
                    MField(label: "Grup adı", text: $newName)
                }
            case .leave:
                AppDialog(title: c.isGroup ? "Gruptan ayrılınsın mı?" : "Sohbet silinsin mi?", dismissTitle: "Vazgeç", onDismiss: close,
                          confirmTitle: c.isGroup ? "Ayrıl" : "Sil", confirmColor: Theme.error, onConfirm: {
                    close()
                    act {
                        try await store.leaveChat(chatId)
                        store.stack = []
                    }
                }) {
                    Text(c.isGroup ? "Gruptaki mesajlara erişimin kapanır." : "Sohbet iki taraf için de sunucudan silinir.").font(.system(size: 14))
                }
            case .pin:
                PinDialog(title: "PIN belirle", hint: "4-8 haneli bir PIN seç. Unutursan kilitli sohbetlere erişemezsin.", onOk: { p in
                    store.setPin(String(p.prefix(8)))
                    store.setLocked(chatId, true)
                    close()
                }, onClose: close)
            }
        }
    }

    func close() { dialog = nil }

    func act(_ work: @escaping @MainActor () async throws -> Void) {
        error = ""
        Task {
            do { try await work() } catch { self.error = error.localizedDescription }
        }
    }

    func setPhoto(_ p: Picked?) {
        pickPhoto = false
        guard let p = p, let jpeg = UIImage(data: p.data)?.squareJPEG(512) else { return }
        act { try await store.setGroupAvatar(chatId, jpeg) }
    }
}
