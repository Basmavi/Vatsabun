import SwiftUI
import UIKit

// Android Ui.kt ile ayni renkler ve ortak bilesenler.

extension UIColor {
    convenience init(hex: String) {
        let v = UInt64(hex.replacingOccurrences(of: "#", with: ""), radix: 16) ?? 0x18B764
        self.init(red: CGFloat((v >> 16) & 255) / 255, green: CGFloat((v >> 8) & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1)
    }
}

enum Theme {
    /// 0 sistem, 1 acik, 2 koyu, 3 siyah
    static var mode: Int { UserDefaults.standard.integer(forKey: "theme") }

    static func dyn(_ light: String, _ dark: String, _ black: String? = nil) -> Color {
        Color(UIColor { t in
            if t.userInterfaceStyle != .dark { return UIColor(hex: light) }
            if mode == 3, let b = black { return UIColor(hex: b) }
            return UIColor(hex: dark)
        })
    }

    static var background: Color { dyn("#FFFFFF", "#0B141A", "#000000") }
    static var onSurface: Color { dyn("#111B21", "#E9EDEF") }
    static var surface: Color { dyn("#FFFFFF", "#111B21", "#000000") }
    static var surfaceVariant: Color { dyn("#F0F2F0", "#202C33") }
    static var muted: Color { dyn("#5E6B66", "#9FB0B8") }
    static var primary: Color { dyn("#0E9A52", "#18B764") }
    static var error: Color { dyn("#D32F2F", "#FF6B6B") }
    static var outline: Color { dyn("#79747E", "#938F99") }
    static var dialog: Color { dyn("#ECE6F0", "#2B2930") }
    static var indicator: Color { dyn("#E8DEF8", "#4A4458") }
    static var inputBg: Color { dyn("#F0F2F5", "#1F2C34") }
    static var green: Color { Color(hex: "#18B764") }
    static var orange: Color { Color(hex: "#FF8A00") }

    static func brand(_ accent: String) -> LinearGradient {
        if accent.isEmpty {
            return LinearGradient(colors: [green, orange], startPoint: .leading, endPoint: .trailing)
        }
        let c = UInt64(accent.replacingOccurrences(of: "#", with: ""), radix: 16) ?? 0x18B764
        let darker = Color(red: Double((c >> 16) & 255) / 255 * 0.7, green: Double((c >> 8) & 255) / 255 * 0.7, blue: Double(c & 255) / 255 * 0.7)
        return LinearGradient(colors: [Color(hex: accent), darker], startPoint: .leading, endPoint: .trailing)
    }

    static func chatBackground(_ custom: String) -> Color {
        custom.isEmpty ? dyn("#EFE7DC", "#0B141A", "#000000") : Color(hex: custom)
    }

    static func bubble(mine: Bool, out: String, inner: String) -> Color {
        if mine { return out.isEmpty ? dyn("#D9FDD3", "#005C4B") : Color(hex: out) }
        return inner.isEmpty ? dyn("#FFFFFF", "#202C33") : Color(hex: inner)
    }

    static func link(_ custom: String) -> Color {
        if custom.isEmpty { return dyn("#0B62C4", "#8FD3FF") }
        return readable(custom) == Color.white ? Color(hex: "#8FD3FF") : Color(hex: "#0B62C4")
    }

    /// Ozel balon renginin uzerinde okunur yazi rengi.
    static func readable(_ custom: String) -> Color {
        if custom.isEmpty { return dyn("#111B21", "#FFFFFF") }
        let c = UInt64(custom.replacingOccurrences(of: "#", with: ""), radix: 16) ?? 0
        func lin(_ x: UInt64) -> Double {
            let v = Double(x & 255) / 255
            return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
        }
        let lum = 0.2126 * lin(c >> 16) + 0.7152 * lin(c >> 8) + 0.0722 * lin(c)
        return lum > 0.5 ? Color(hex: "#111B21") : .white
    }
}

/// Yesil->turuncu gecisli ust baslik (durum cubugunun altina da boyanir).
struct GradientBar<Content: View>: View {
    @AppStorage("accent") var accent = ""
    let content: Content

    init(@ViewBuilder content: () -> Content) { self.content = content() }

    var body: some View {
        content
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.brand(accent).ignoresSafeArea(edges: .top))
    }
}

struct BackBar: View {
    let title: String
    var subtitle: String? = nil
    let onBack: () -> Void

    var body: some View {
        GradientBar {
            HStack(spacing: 4) {
                BackArrow(action: onBack)
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).font(.system(size: 19, weight: .bold)).foregroundColor(.white).lineLimit(1)
                    if let s = subtitle {
                        Text(s).font(.system(size: 12)).foregroundColor(Color.white.opacity(0.92))
                    }
                }
                Spacer()
            }
            .padding(.trailing, 8)
            .padding(.vertical, 6)
        }
    }
}

struct BackArrow: View {
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: "arrow.left")
                .font(.system(size: 20, weight: .medium))
                .foregroundColor(.white)
                .frame(width: 48, height: 48)
        }
    }
}

private let avatarPalette = ["#18B764", "#FF8A00", "#3F8EFC", "#8E5CF5", "#E5484D", "#12A5A5", "#D6409F", "#6B7A00"]

/// Java String.hashCode: ayni kisi iki platformda da ayni renkte gorunsun.
private func nameColor(_ name: String) -> Color {
    var h: Int32 = 0
    for u in name.utf16 { h = h &* 31 &+ Int32(u) }
    return Color(hex: avatarPalette[Int(h & 0x7fffffff) % avatarPalette.count])
}

struct Avatar: View {
    let name: String
    var path: String? = nil
    var size: CGFloat = 48
    var group = false
    @State var image: UIImage? = nil

    static func user(_ id: String, _ v: Int) -> String? { v > 0 ? "/api/avatars/user/\(id)?v=\(v)" : nil }
    static func group(_ id: String, _ v: Int) -> String? { v > 0 ? "/api/avatars/chat/\(id)?v=\(v)" : nil }

    var initial: String {
        name.trimmingCharacters(in: .whitespaces).prefix(1).uppercased()
    }

    var body: some View {
        ZStack {
            nameColor(name)
            if group {
                Ic(.group, size * 0.5, .white)
            } else {
                Text(initial.isEmpty ? "?" : initial)
                    .font(.system(size: size * 0.44, weight: .bold))
                    .foregroundColor(.white)
            }
            if let img = image {
                Image(uiImage: img).resizable().scaledToFill().frame(width: size, height: size)
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .task(id: path ?? "") {
            if let p = path {
                image = await ImageCache.load(p)
            } else {
                image = nil
            }
        }
    }
}

struct VerifiedBadge: View {
    var size: CGFloat = 16
    var body: some View {
        Ic(.check, size * 0.7, .white)
            .frame(width: size, height: size)
            .background(Theme.green)
            .clipShape(Circle())
    }
}

struct CountBadge: View {
    let n: Int
    var body: some View {
        if n > 0 {
            Text(n > 99 ? "99+" : "\(n)")
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(.white)
                .padding(.horizontal, 7)
                .padding(.vertical, 2)
                .background(Theme.orange)
                .clipShape(Capsule())
        }
    }
}

struct BrandLogo: View {
    let size: CGFloat
    var body: some View {
        Image(uiImage: UIImage(named: "logo.png") ?? UIImage())
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
    }
}

struct SectionTitle: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(Theme.primary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.top, 18)
            .padding(.bottom, 6)
    }
}

struct InfoRow: View {
    let title: String
    let value: String
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.system(size: 12)).foregroundColor(Theme.muted)
            Text(value).font(.system(size: 15)).foregroundColor(Theme.onSurface)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

struct HLine: View {
    var inset: CGFloat = 0
    var body: some View {
        Theme.surfaceVariant.frame(height: 1).padding(.leading, inset)
    }
}

// MARK: - Material benzeri denetimler

struct MButton: View {
    let title: String
    var icon: G? = nil
    var color: Color = Theme.primary
    var full = true
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let i = icon { Ic(i, 18, .white) }
                Text(title).font(.system(size: 14, weight: .semibold))
            }
            .foregroundColor(.white)
            .padding(.horizontal, 24)
            .frame(height: 40)
            .frame(maxWidth: full ? .infinity : nil)
            .background(color)
            .clipShape(Capsule())
            .opacity(enabled ? 1 : 0.4)
        }
        .disabled(!enabled)
    }
}

struct MOutlinedButton: View {
    let title: String
    var icon: G? = nil
    var full = false
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                if let i = icon { Ic(i, 18, Theme.primary) }
                Text(title).font(.system(size: 14, weight: .semibold))
            }
            .foregroundColor(Theme.primary)
            .padding(.horizontal, 14)
            .frame(height: 40)
            .frame(maxWidth: full ? .infinity : nil)
            .overlay(Capsule().stroke(Theme.outline, lineWidth: 1))
            .opacity(enabled ? 1 : 0.4)
        }
        .disabled(!enabled)
    }
}

struct MTextButton: View {
    let title: String
    var color: Color = Theme.primary
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundColor(color)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .opacity(enabled ? 1 : 0.4)
        }
        .disabled(!enabled)
    }
}

/// OutlinedTextField karsiligi.
struct MField: View {
    let label: String
    @Binding var text: String
    var secure = false
    var keyboard: UIKeyboardType = .default
    var plain = false // otomatik buyuk harf/duzeltme kapali

    var body: some View {
        ZStack(alignment: .leading) {
            RoundedRectangle(cornerRadius: 4).stroke(Theme.outline, lineWidth: 1)
            if text.isEmpty {
                Text(label).font(.system(size: 16)).foregroundColor(Theme.muted).padding(.horizontal, 16)
            }
            field.padding(.horizontal, 16)
        }
        .frame(height: 56)
        .overlay(alignment: .topLeading) {
            if !text.isEmpty {
                Text(label)
                    .font(.system(size: 12))
                    .foregroundColor(Theme.muted)
                    .padding(.horizontal, 4)
                    .background(Theme.background)
                    .offset(x: 12, y: -8)
            }
        }
        .padding(.top, 4)
    }

    @ViewBuilder var field: some View {
        if secure {
            SecureField("", text: $text)
        } else {
            TextField("", text: $text)
                .keyboardType(keyboard)
                .autocapitalization(plain || keyboard != .default ? .none : .sentences)
                .disableAutocorrection(plain || keyboard != .default)
        }
    }
}

struct RadioRow: View {
    let label: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                ZStack {
                    Circle().stroke(selected ? Theme.primary : Theme.muted, lineWidth: 2).frame(width: 20, height: 20)
                    if selected { Circle().fill(Theme.primary).frame(width: 10, height: 10) }
                }
                Text(label).font(.system(size: 15)).foregroundColor(Theme.onSurface)
            }
            .padding(.vertical, 8)
        }
    }
}

struct CheckRow: View {
    let label: String
    let on: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 2).fill(on ? Theme.primary : Color.clear).frame(width: 18, height: 18)
                    RoundedRectangle(cornerRadius: 2).stroke(on ? Theme.primary : Theme.muted, lineWidth: 2).frame(width: 18, height: 18)
                    if on { Ic(.check, 16, .white) }
                }
                Text(label).font(.system(size: 15)).foregroundColor(Theme.onSurface)
                Spacer()
            }
            .padding(.vertical, 10)
        }
    }
}

/// Android AlertDialog gorunumu.
struct AppDialog<Content: View>: View {
    let title: String
    var dismissTitle: String? = nil
    var onDismiss: () -> Void
    var confirmTitle: String? = nil
    var confirmColor: Color = Theme.primary
    var onConfirm: (() -> Void)? = nil
    var scrollHeight: CGFloat? = nil
    let content: Content

    init(title: String, dismissTitle: String? = nil, onDismiss: @escaping () -> Void, confirmTitle: String? = nil,
         confirmColor: Color = Theme.primary, onConfirm: (() -> Void)? = nil, scrollHeight: CGFloat? = nil,
         @ViewBuilder content: () -> Content) {
        self.title = title
        self.dismissTitle = dismissTitle
        self.onDismiss = onDismiss
        self.confirmTitle = confirmTitle
        self.confirmColor = confirmColor
        self.onConfirm = onConfirm
        self.scrollHeight = scrollHeight
        self.content = content()
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.4)
                .ignoresSafeArea()
                .onTapGesture(perform: onDismiss)
            VStack(alignment: .leading, spacing: 8) {
                Text(title).font(.system(size: 24)).foregroundColor(Theme.onSurface).padding(.bottom, 8)
                if let h = scrollHeight {
                    ScrollView { VStack(alignment: .leading, spacing: 0) { content } }.frame(maxHeight: h)
                } else {
                    VStack(alignment: .leading, spacing: 8) { content }
                }
                HStack {
                    Spacer()
                    if let d = dismissTitle { MTextButton(title: d, action: onDismiss) }
                    if let c = confirmTitle { MTextButton(title: c, color: confirmColor) { onConfirm?() } }
                }
                .padding(.top, 8)
            }
            .padding(24)
            .frame(maxWidth: 400)
            .background(Theme.dialog)
            .cornerRadius(28)
            .padding(.horizontal, 28)
        }
    }
}

/// Menu satiri (ikon + yazi).
struct DialogItem: View {
    var icon: G? = nil
    var text: String? = nil
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                if let i = icon {
                    Ic(i, 22, Theme.onSurface)
                } else if let t = text {
                    Text(t).font(.system(size: 13, weight: .heavy)).foregroundColor(Theme.onSurface).frame(width: 22)
                }
                Text(label).font(.system(size: 17)).foregroundColor(Theme.onSurface)
                Spacer()
            }
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
    }
}

// MARK: - Zaman bicimleri
private func formatter(_ f: String) -> DateFormatter {
    let d = DateFormatter()
    d.locale = Locale(identifier: "tr_TR")
    d.dateFormat = f
    return d
}

func listTime(_ ms: Double) -> String {
    if ms <= 0 { return "" }
    let date = Date(timeIntervalSince1970: ms / 1000)
    if Calendar.current.isDateInToday(date) { return formatter("HH:mm").string(from: date) }
    if Calendar.current.isDateInYesterday(date) { return "Dün" }
    return formatter("dd.MM.yyyy").string(from: date)
}

func sizeText(_ b: Int) -> String {
    if b < 1024 { return "\(b) B" }
    if b < 1024 * 1024 { return String(format: "%.1f KB", locale: Locale(identifier: "tr_TR"), Double(b) / 1024) }
    return String(format: "%.1f MB", locale: Locale(identifier: "tr_TR"), Double(b) / 1024 / 1024)
}
