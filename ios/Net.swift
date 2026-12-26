import Foundation
import Security

typealias JSON = [String: Any]

extension Dictionary where Key == String, Value == Any {
    func str(_ k: String) -> String { self[k] as? String ?? "" }
    func optStr(_ k: String) -> String? { self[k] as? String }
    func dbl(_ k: String) -> Double {
        if let n = self[k] as? NSNumber { return n.doubleValue }
        return Double(self[k] as? String ?? "") ?? 0
    }
    func int(_ k: String) -> Int { Int(dbl(k)) }
    func bool(_ k: String) -> Bool { (self[k] as? NSNumber)?.boolValue ?? false }
    func obj(_ k: String) -> JSON? { self[k] as? JSON }
    func list(_ k: String) -> [JSON] { self[k] as? [JSON] ?? [] }
}

func errorText(_ code: String) -> String {
    switch code {
    case "wrong_credentials": return "E-posta ya da parola yanlış."
    case "not_verified": return "Hesap doğrulanmamış. \"Hesap oluştur\" ile tekrar kod iste."
    case "banned": return "Bu hesap banlanmış."
    case "too_many_requests", "too_many_attempts": return "Çok fazla deneme. Biraz bekle."
    case "too_soon": return "Kod az önce gönderildi, biraz bekle."
    case "invalid_email": return "E-posta geçersiz."
    case "invalid_phone": return "Telefon numarası geçersiz."
    case "invalid_name": return "Ad geçersiz."
    case "email_taken": return "Bu e-posta zaten kayıtlı."
    case "phone_taken": return "Bu numara başka hesapta kayıtlı."
    case "mail_failed": return "E-posta gönderilemedi."
    case "invalid_code": return "Kod yanlış."
    case "code_expired": return "Kodun süresi dolmuş."
    case "forbidden": return "Buna yetkin yok."
    case "not_found": return "Bulunamadı."
    case "too_large": return "Dosya çok büyük."
    case "protected": return "Resmi hesaba bu işlem yapılamaz."
    case "already_opened": return "Bu fotoğraf zaten açılmış."
    default: return "Sunucu hatası: " + code
    }
}

enum Net {
    static var token: String? = nil

    static func request(_ method: String, _ path: String, json: JSON? = nil, bytes: Data? = nil,
                        headers: [String: String] = [:]) async throws -> (Int, Data) {
        guard let url = URL(string: server + path) else { throw Failure(message: "Geçersiz adres") }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 90 // Render uyuyorsa uyanmasi surebilir
        if let t = token { req.setValue("Bearer " + t, forHTTPHeaderField: "Authorization") }
        if let j = json {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: j)
        } else if let b = bytes {
            req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
            req.httpBody = b
        }
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        let (data, res) = try await URLSession.shared.data(for: req)
        let status = (res as? HTTPURLResponse)?.statusCode ?? 0
        if status >= 400 {
            let body = (try? JSONSerialization.jsonObject(with: data)) as? JSON ?? [:]
            throw Failure(message: errorText(body.optStr("error") ?? "\(status)"), status: status)
        }
        return (status, data)
    }

    @discardableResult
    static func call(_ method: String, _ path: String, _ json: JSON? = nil) async throws -> JSON {
        let (_, data) = try await request(method, path, json: json)
        return (try? JSONSerialization.jsonObject(with: data)) as? JSON ?? [:]
    }

    static func data(_ path: String) async throws -> Data {
        try await request("GET", path).1
    }

    @discardableResult
    static func upload(_ method: String, _ path: String, _ bytes: Data, headers: [String: String] = [:]) async throws -> JSON {
        let (_, data) = try await request(method, path, bytes: bytes, headers: headers)
        return (try? JSONSerialization.jsonObject(with: data)) as? JSON ?? [:]
    }
}

// Oturum ve yerel sirlar: once Anahtarlik; calismazsa (iDroid, ad-hoc imza) korumali dosya.
enum Vault {
    private static func query(_ name: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "vatsabun", kSecAttrAccount as String: name]
    }

    private static func fileURL(_ name: String) -> URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("vault-" + name)
    }

    static func save(_ name: String, _ data: Data) {
        SecItemDelete(query(name) as CFDictionary)
        var q = query(name)
        q[kSecValueData as String] = data
        q[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        if SecItemAdd(q as CFDictionary, nil) == errSecSuccess {
            try? FileManager.default.removeItem(at: fileURL(name))
        } else {
            try? data.write(to: fileURL(name), options: [.atomic, .completeFileProtection])
        }
    }

    static func load(_ name: String) -> Data? {
        var q = query(name)
        q[kSecReturnData as String] = true
        var out: AnyObject?
        if SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess { return out as? Data }
        return try? Data(contentsOf: fileURL(name))
    }

    static func clear(_ name: String) {
        SecItemDelete(query(name) as CFDictionary)
        try? FileManager.default.removeItem(at: fileURL(name))
    }
}
