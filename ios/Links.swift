import SwiftUI

/// Metindeki linkleri bulur. Ayni kural Android tarafinda da var (Links.kt).
enum Links {
    private static let rx = try? NSRegularExpression(
        pattern: #"(?<![@\p{L}\p{N}_.\-/])(?:(?:https?://|www\.)[^\s<>"']+|(?:[a-z0-9-]+\.)+(?:com|net|org|io|app|dev|co|me|tr|edu|gov|info|xyz|gg|tv|ai)(?![@\p{L}\p{N}_\-])(?:[/?#:][^\s<>"']*)?)"#,
        options: [.caseInsensitive])

    static func find(_ text: String) -> [(Range<String.Index>, URL)] {
        guard let rx = rx else { return [] }
        let all = NSRange(text.startIndex..<text.endIndex, in: text)
        var out: [(Range<String.Index>, URL)] = []
        for m in rx.matches(in: text, options: [], range: all) {
            guard let range = Range(m.range, in: text) else { continue }
            var s = String(text[range])
            // cumle sonundaki noktalama linke dahil degil
            while let c = s.last, ".,;:!?…*".contains(c)
                    || (c == ")" && s.filter { $0 == "(" }.count < s.filter { $0 == ")" }.count)
                    || (c == "]" && s.filter { $0 == "[" }.count < s.filter { $0 == "]" }.count) {
                s.removeLast()
            }
            let low = s.lowercased()
            if s.isEmpty || low.hasSuffix("://") || low == "www" { continue }
            let full = low.hasPrefix("http://") || low.hasPrefix("https://") ? s : "https://" + s
            var allowed = CharacterSet.urlFragmentAllowed
            allowed.insert(charactersIn: "#%")
            guard let url = URL(string: full) ?? URL(string: full.addingPercentEncoding(withAllowedCharacters: allowed) ?? "") else { continue }
            out.append((range.lowerBound..<text.index(range.lowerBound, offsetBy: s.count), url))
        }
        return out
    }

    static func attributed(_ text: String) -> AttributedString {
        var out = AttributedString(text)
        for (range, url) in find(text) {
            if let r = Range(range, in: out) { out[r].link = url }
        }
        return out
    }
}

/// Linkleri dokununca acilan metin.
struct LinkText: View {
    let text: String
    var size: CGFloat = 16
    var linkColor: Color = Color(hex: "#0B72E0")

    var body: some View {
        Text(Links.attributed(text))
            .font(.system(size: size))
            .accentColor(linkColor)
    }
}

/// Sohbet secme satiri (coklu secim).
struct PickRow: View {
    @EnvironmentObject var store: Store
    let chat: Chat
    let on: Bool
    let avatar: CGFloat
    let toggle: () -> Void

    var body: some View {
        Button(action: toggle) {
            HStack(spacing: 10) {
                Avatar(name: store.title(chat), path: store.photoPath(chat), size: avatar, group: chat.isGroup)
                Text(store.title(chat)).font(.system(size: 16)).foregroundColor(Theme.onSurface).lineLimit(1)
                Spacer()
                ZStack {
                    RoundedRectangle(cornerRadius: 4).stroke(on ? Theme.primary : Theme.muted, lineWidth: 2)
                    if on {
                        RoundedRectangle(cornerRadius: 4).fill(Theme.primary)
                        Ic(.check, 16, .white)
                    }
                }
                .frame(width: 20, height: 20)
            }
            .padding(.vertical, 8)
            .contentShape(Rectangle())
        }
    }
}
