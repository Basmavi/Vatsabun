import Foundation

/// Android Updater.kt karsiligi: GitHub Releases'ta daha yeni bir IPA var mi?
@MainActor
final class Updater: ObservableObject {
    static let shared = Updater()

    @Published var url: URL? = nil
    @Published var latest = ""
    @Published var checking = false
    private var lastCheck = Date.distantPast

    static var build: Int { Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "") ?? 0 }

    /// true: yeni surum var, false: guncel, nil: denetlenemedi.
    @discardableResult
    func check(force: Bool = false) async -> Bool? {
        // Surum numarasiz (elle) derlemede denetleme yapma
        if githubRepo.isEmpty || Updater.build < 40 { return nil }
        if !force && Date().timeIntervalSince(lastCheck) < 3600 { return url != nil }
        checking = true
        defer { checking = false }
        guard let api = URL(string: "https://api.github.com/repos/\(githubRepo)/releases/latest") else { return nil }
        var request = URLRequest(url: api)
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.timeoutInterval = 15
        guard let result = try? await URLSession.shared.data(for: request),
              let j = (try? JSONSerialization.jsonObject(with: result.0)) as? [String: Any],
              let tag = j["tag_name"] as? String,
              let number = Int(tag.replacingOccurrences(of: "v", with: "")) else { return nil }
        lastCheck = Date()
        let assets = j["assets"] as? [[String: Any]] ?? []
        let hasIpa = assets.contains { ($0["name"] as? String ?? "").hasSuffix(".ipa") }
        if hasIpa && number > Updater.build, let page = j["html_url"] as? String {
            latest = tag
            url = URL(string: page)
        } else {
            url = nil
        }
        return url != nil
    }
}
