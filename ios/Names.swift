import SwiftUI
import UIKit
import Contacts
import CryptoKit
import Photos

// Android Names.kt karsiligi. Oncelik: kendi verdigim isim, sonra rehberdeki ad, yoksa profil adi.
// Isimler yalniz bu cihazda saklanir, karsi tarafa hic gonderilmez.
enum Names {
    private static let defaults = UserDefaults.standard
    private static var alias: [String: String] = (defaults.dictionary(forKey: "namesAlias") as? [String: String]) ?? [:]
    private static var contact: [String: String] = (defaults.dictionary(forKey: "namesContact") as? [String: String]) ?? [:]

    static func show(_ id: String, _ profile: String) -> String { alias[id] ?? contact[id] ?? profile }
    static func aliasOf(_ id: String) -> String { alias[id] ?? "" }

    static func setAlias(_ id: String, _ name: String) {
        let n = String(name.trimmingCharacters(in: .whitespaces).prefix(40))
        alias[id] = n.isEmpty ? nil : n
        defaults.set(alias, forKey: "namesAlias")
    }

    static var enabled: Bool { defaults.bool(forKey: "contactsOn") }

    static func disable() {
        contact = [:]
        defaults.set(contact, forKey: "namesContact")
        defaults.set(false, forKey: "contactsOn")
    }

    static var allowed: Bool {
        // iOS 18'deki "sinirli erisim" de izinli sayilir
        let s = CNContactStore.authorizationStatus(for: .contacts)
        return s != .notDetermined && s != .denied && s != .restricted
    }

    static var stale: Bool { Date().timeIntervalSince1970 - defaults.double(forKey: "contactsAt") > 12 * 3600 }

    private static func hash(_ s: String) -> String {
        SHA256.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// Ozet -> rehberdeki ad. En fazla 7500 kayit.
    private static func readBook() throws -> [String: String] {
        let keys: [CNKeyDescriptor] = [CNContactGivenNameKey as CNKeyDescriptor, CNContactFamilyNameKey as CNKeyDescriptor,
                                       CNContactPhoneNumbersKey as CNKeyDescriptor, CNContactEmailAddressesKey as CNKeyDescriptor]
        var out: [String: String] = [:]
        try CNContactStore().enumerateContacts(with: CNContactFetchRequest(keysToFetch: keys)) { c, _ in
            let name = String("\(c.givenName) \(c.familyName)".trimmingCharacters(in: .whitespaces).prefix(40))
            if name.isEmpty { return }
            var found: [String] = []
            for p in c.phoneNumbers {
                let digits = String(p.value.stringValue.filter { "0123456789".contains($0) }.suffix(10))
                if digits.count >= 7 { found.append("p:" + digits) }
            }
            for e in c.emailAddresses {
                let mail = (e.value as String).trimmingCharacters(in: .whitespaces).lowercased()
                if mail.contains("@") { found.append("e:" + mail) }
            }
            for f in found where out.count < 7500 { out[hash(f)] = name }
        }
        return out
    }

    /// Rehberi okur, ozetleri sunucuya sorar; eslesen kisi sayisini doner.
    @MainActor static func sync() async throws -> Int {
        let book = try await Task.detached { try readBook() }.value
        let all = Array(book.keys)
        var found: [String: String] = [:]
        var i = 0
        while i < all.count {
            let part = Array(all[i..<min(i + 2500, all.count)])
            let r = try await Net.call("POST", "/api/contacts/match", ["hashes": part])
            for m in r.list("matches") {
                if let name = book[m.str("hash")] { found[m.str("userId")] = name }
            }
            i += 2500
        }
        contact = found
        defaults.set(contact, forKey: "namesContact")
        defaults.set(true, forKey: "contactsOn")
        defaults.set(Date().timeIntervalSince1970, forKey: "contactsAt")
        return found.count
    }

    static func askPermission(_ done: @escaping (Bool) -> Void) {
        CNContactStore().requestAccess(for: .contacts) { ok, _ in DispatchQueue.main.async { done(ok) } }
    }
}

extension Store {
    /// Rehber ya da verilen isim degisince listeyi yeniden adlandirir.
    func applyNames() {
        var list = chats
        for i in list.indices {
            for k in list[i].members.indices where list[i].members[k].id != me?.id {
                list[i].members[k].name = Names.show(list[i].members[k].id, list[i].members[k].profileName)
            }
        }
        chats = list
    }

    func syncNamesIfNeeded() async {
        if !Names.enabled || !Names.allowed || !Names.stale { return }
        if (try? await Names.sync()) != nil { applyNames() }
    }
}

/// Ayarlar > Profil: rehber erisimi.
struct ContactsSection: View {
    @EnvironmentObject var store: Store
    @State var on = Names.enabled
    @State var busy = false
    @State var info = ""

    var body: some View {
        SectionTitle("REHBER")
        VStack(alignment: .leading, spacing: 8) {
            Text("Rehberinde olan kişiler rehberdeki adıyla görünür. Eşleştirme için numara ve e-posta özetleri sunucuya gönderilir, saklanmaz. Adlar yalnız bu telefonda kalır.")
                .font(.system(size: 12))
                .foregroundColor(Theme.muted)
            MButton(title: busy ? "Eşleştiriliyor…" : (on ? "Rehberi yeniden eşleştir" : "Rehberi kullan"), enabled: !busy) {
                Names.askPermission { ok in
                    if ok { sync() } else { info = "Rehber izni verilmedi. Telefon ayarlarından açabilirsin." }
                }
            }
            if on {
                MTextButton(title: "Rehber adlarını kaldır") {
                    Names.disable()
                    store.applyNames()
                    on = false
                    info = ""
                }
            }
            if !info.isEmpty { Text(info).font(.system(size: 13)) }
        }
        .padding(.horizontal, 16)
    }

    func sync() {
        busy = true
        Task { @MainActor in
            do {
                let n = try await Names.sync()
                store.applyNames()
                on = true
                info = "\(n) kişi rehberinle eşleşti."
            } catch {
                store.fail(error)
            }
            busy = false
        }
    }
}

// MARK: - tarih etiketi
func dayTitle(_ ms: Double) -> String {
    let date = Date(timeIntervalSince1970: ms / 1000)
    if Calendar.current.isDateInToday(date) { return "Bugün" }
    if Calendar.current.isDateInYesterday(date) { return "Dün" }
    let f = DateFormatter()
    f.locale = Locale(identifier: "tr")
    f.dateFormat = "d MMMM yyyy"
    return f.string(from: date)
}

struct DayChip: View {
    let ms: Double
    var body: some View {
        Text(dayTitle(ms))
            .font(.system(size: 13, weight: .semibold))
            .foregroundColor(Theme.muted)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(Color(UIColor.secondarySystemBackground))
            .cornerRadius(10)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity)
    }
}

// MARK: - indirme
struct ExportItem: Identifiable {
    let url: URL
    var id: String { url.path }
}

/// Dosyalar uygulamasinda secilen yere kopyalar.
struct ExportPicker: UIViewControllerRepresentable {
    var url: URL
    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        UIDocumentPickerViewController(forExporting: [named(url)], asCopy: true)
    }

    /// Onbellekteki "abcd1234_ad.pdf" kaydedilirken "ad.pdf" olsun.
    private func named(_ source: URL) -> URL {
        let full = source.lastPathComponent
        guard full.count > 9, full[full.index(full.startIndex, offsetBy: 8)] == "_" else { return source }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("indir")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let target = dir.appendingPathComponent(String(full.dropFirst(9)))
        try? FileManager.default.removeItem(at: target)
        do { try FileManager.default.copyItem(at: source, to: target) } catch { return source }
        return target
    }
    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
}

/// Fotograf ve video galeriye yazilir (yalniz ekleme izni).
func saveToGallery(_ url: URL, video: Bool, done: @escaping (Bool) -> Void) {
    PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
        guard status == .authorized || status == .limited else {
            DispatchQueue.main.async { done(false) }
            return
        }
        PHPhotoLibrary.shared().performChanges({
            PHAssetCreationRequest.forAsset().addResource(with: video ? .video : .photo, fileURL: url, options: nil)
        }) { ok, _ in DispatchQueue.main.async { done(ok) } }
    }
}

/// Goruntuleyicilerin ustune "İndir" dugmesi ekler.
struct Downloadable<Content: View>: View {
    let url: URL
    var video = false
    let content: () -> Content
    @State var export: ExportItem? = nil
    @State var info = ""

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text(info).font(.system(size: 13)).foregroundColor(Theme.muted)
                Spacer()
                MTextButton(title: "İndir") {
                    if video {
                        saveToGallery(url, video: video) { ok in
                            info = ok ? "Galeriye kaydedildi." : "Galeriye kaydedilemedi."
                            if !ok { export = ExportItem(url: url) }
                        }
                    } else {
                        export = ExportItem(url: url)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            content()
        }
        .sheet(item: $export) { ExportPicker(url: $0.url) }
    }
}
