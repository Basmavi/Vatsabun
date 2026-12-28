import SwiftUI
import UIKit
import AVFoundation
import AudioToolbox

// Android CallPrefs.kt + CallSettingsUi.kt karsiligi: arama ekrani ayarlari.

/// Ayar anahtari ve varsayilan degeri. 0/1 olanlar ac-kapa.
enum CallOpt: String, CaseIterable {
    case bg, avatar, nameSize, btnSize, btnShape, labels, timer, selfSide, selfSize, answer
    case tone, vibrate, flash, buzz, speaker, backCam, camOff, micOff, proximity, keepOn

    var key: String { "cs_" + rawValue }
    var def: Int {
        switch self {
        case .avatar: return 2
        case .btnSize, .labels, .timer, .vibrate, .buzz, .proximity, .keepOn: return 1
        default: return 0
        }
    }
}

@MainActor
final class CallPrefs: ObservableObject {
    static let shared = CallPrefs()
    /// Arka plan fotografi degisince ekran yenilensin diye.
    @Published var photoVersion = 0

    func value(_ o: CallOpt) -> Int { UserDefaults.standard.object(forKey: o.key) as? Int ?? o.def }
    func on(_ o: CallOpt) -> Bool { value(o) != 0 }
    func set(_ o: CallOpt, _ v: Int) {
        objectWillChange.send()
        UserDefaults.standard.set(v, forKey: o.key)
    }

    static var photoURL: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("call_bg.jpg")
    }

    func setPhoto(_ data: Data) {
        try? data.write(to: CallPrefs.photoURL)
        photoVersion += 1
        set(.bg, callGradients.count - 1)
    }

    func reset() {
        for o in CallOpt.allCases { set(o, o.def) }
        try? FileManager.default.removeItem(at: CallPrefs.photoURL)
        photoVersion += 1
    }

    var avatarSize: CGFloat {
        switch value(.avatar) {
        case 0: return 0
        case 1: return 80
        case 3: return 160
        default: return 110
        }
    }
    var nameFont: CGFloat { value(.nameSize) == 1 ? 32 : 24 }
    var buttonSize: CGFloat {
        switch value(.btnSize) {
        case 0: return 48
        case 2: return 68
        default: return 56
        }
    }
}

/// iOS kendi zil seslerini vermedigi icin sistem seslerinden secilir. 0: sessiz.
let callTones: [(String, Int)] = [("Zil 1", 1005), ("Zil 2", 1013), ("Zil 3", 1007), ("Sessiz", 0)]

let callGradients: [(String, String, String)] = [
    ("Koyu", "#101418", "#101418"),
    ("Yeşil", "#12533C", "#101418"),
    ("Mor", "#3B2170", "#101418"),
    ("Mavi", "#12427A", "#101418"),
    ("Gün batımı", "#8A3A22", "#2B1B4D"),
    ("Siyah", "#000000", "#000000"),
    ("Fotoğrafım", "#101418", "#101418"),
]

@MainActor
struct CallBackground: View {
    @ObservedObject var prefs = CallPrefs.shared

    var body: some View {
        let pick = min(max(prefs.value(.bg), 0), callGradients.count - 1)
        let g = callGradients[pick]
        ZStack {
            LinearGradient(colors: [Color(hex: g.1), Color(hex: g.2)], startPoint: .top, endPoint: .bottom)
            if pick == callGradients.count - 1, let image = UIImage(contentsOfFile: CallPrefs.photoURL.path) {
                GeometryReader { geo in
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                }
                .id(prefs.photoVersion)
                Color.black.opacity(0.5)
            }
        }
    }
}

/// "Aramalar ve arama ekrani" sayfasi.
struct CallSettingsSection: View {
    @ObservedObject var prefs = CallPrefs.shared
    @State var pickPhoto = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Group {
                SectionTitle("GELEN ARAMA")
                note("iOS'ta uygulama kapalıyken gelen arama ekranı açılamaz; bunun için ücretli Apple geliştirici hesabı gerekir. Uygulama açıkken arama ekranı kendiliğinden gelir.")
                SectionTitle("ARAMA EKRANI GÖRÜNÜMÜ")
                preview
                choice("Arka plan", .bg, callGradients.map { $0.0 })
                MButton(title: "Arka plan fotoğrafı seç", full: false) { pickPhoto = true }.padding(.horizontal, 16)
                choice("Profil resmi", .avatar, ["Gizle", "Küçük", "Orta", "Büyük"])
                choice("İsim yazısı", .nameSize, ["Normal", "Büyük"])
            }
            Group {
                choice("Düğme boyutu", .btnSize, ["Küçük", "Orta", "Büyük"])
                choice("Düğme şekli", .btnShape, ["Yuvarlak", "Köşeli"])
                toggle("Düğme yazıları", .labels)
                toggle("Arama süresi", .timer)
                choice("Kendi görüntüm", .selfSide, ["Sağ üstte", "Sol üstte"])
                choice("Kendi görüntü boyutu", .selfSize, ["Küçük", "Büyük"])
                choice("Cevaplama", .answer, ["Dokunarak", "Yukarı kaydırarak"])
            }
            Group {
                SectionTitle("ZİL VE UYARI")
                choice("Zil sesi", .tone, callTones.map { $0.0 })
                toggle("Çalarken titreşim", .vibrate)
                toggle("Çalarken flaş yanıp sönsün", .flash)
                toggle("Bağlanınca ve bitince titret", .buzz)
            }
            Group {
                SectionTitle("ARAMA SIRASINDA")
                toggle("Sesli aramada hoparlör açık başlasın", .speaker)
                toggle("Mikrofon kapalı başlasın", .micOff)
                toggle("Görüntülü aramada kamera kapalı başlasın", .camOff)
                toggle("Arka kamerayla başlasın", .backCam)
                toggle("Kulağa yaklaşınca ekran kapansın", .proximity)
                toggle("Arama ekranı açık kalsın", .keepOn)
                MTextButton(title: "Arama ayarlarını varsayılana döndür") { prefs.reset() }.padding(.horizontal, 8)
            }
        }
        .sheet(isPresented: $pickPhoto) {
            PhotoPicker(videos: false) { picked in
                pickPhoto = false
                if let p = picked, let jpeg = UIImage(data: p.data)?.jpegData(compressionQuality: 0.8) {
                    prefs.setPhoto(jpeg)
                }
            }
        }
    }

    var preview: some View {
        ZStack {
            CallBackground()
            VStack(spacing: 6) {
                if prefs.avatarSize > 0 { Avatar(name: "VatsaBun", size: prefs.avatarSize) }
                Text("Örnek arama").font(.system(size: prefs.nameFont, weight: .bold)).foregroundColor(.white)
                Text(prefs.on(.timer) ? "00:42" : "Sesli arama").font(.system(size: 13)).foregroundColor(Color.white.opacity(0.8))
                Spacer()
                HStack {
                    Spacer()
                    sample(.mic, "Sessiz", Color.white.opacity(0.2))
                    Spacer()
                    sample(.speaker, "Ses", Color.white.opacity(0.2))
                    Spacer()
                    sample(.phoneOff, "Kapat", Color(hex: "#D93025"))
                    Spacer()
                }
            }
            .padding(14)
        }
        .frame(height: 340)
        .cornerRadius(20)
        .padding(16)
    }

    func sample(_ ic: G, _ label: String, _ bg: Color) -> some View {
        VStack(spacing: 4) {
            Ic(ic, prefs.buttonSize * 0.46, .white)
                .frame(width: prefs.buttonSize, height: prefs.buttonSize)
                .background(bg)
                .cornerRadius(prefs.on(.btnShape) ? 16 : prefs.buttonSize / 2)
            if prefs.on(.labels) { Text(label).font(.system(size: 11)).foregroundColor(.white) }
        }
    }

    func note(_ text: String) -> some View {
        Text(text).font(.system(size: 12)).foregroundColor(Theme.muted).padding(.horizontal, 16).padding(.vertical, 4)
    }

    func choice(_ title: String, _ o: CallOpt, _ labels: [String]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.system(size: 15))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(0..<labels.count, id: \.self) { i in
                        Button { prefs.set(o, i) } label: {
                            Text(labels[i])
                                .font(.system(size: 13, weight: prefs.value(o) == i ? .bold : .regular))
                                .foregroundColor(Theme.onSurface)
                                .padding(.horizontal, 12)
                                .frame(height: 32)
                                .overlay(Capsule().stroke(prefs.value(o) == i ? Theme.primary : Theme.outline, lineWidth: prefs.value(o) == i ? 2 : 1))
                        }
                    }
                }
                .padding(2)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    func toggle(_ title: String, _ o: CallOpt) -> some View {
        HStack {
            Text(title).font(.system(size: 15))
            Spacer()
            Toggle("", isOn: Binding(get: { prefs.on(o) }, set: { prefs.set(o, $0 ? 1 : 0) })).labelsHidden()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }
}
