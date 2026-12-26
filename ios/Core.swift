import Foundation
import CryptoKit
import CommonCrypto
import Security

let server = "https://vatsabun.onrender.com"

struct Failure: LocalizedError {
    let message: String
    var status: Int = 0
    var errorDescription: String? { message }
}

// MARK: - Sifreleme (Android ile ayni protokol, bkz. PROTOCOL.md)
enum Crypto {
    static func pbkdf2(_ password: String, _ salt: Data, _ length: Int) throws -> Data {
        var out = [UInt8](repeating: 0, count: length)
        let s = [UInt8](salt)
        let status = CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), password, password.utf8.count,
                                          s, s.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA512),
                                          100_000, &out, length)
        if status != 0 { throw Failure(message: "Anahtar türetilemedi") }
        return Data(out)
    }

    static func authSecret(_ email: String, _ password: String) throws -> String {
        let salt = Data(("vatsabun:auth:v2:" + email).utf8)
        return try pbkdf2(password, salt, 64).map { String(format: "%02x", $0) }.joined()
    }

    static func open(_ key: SymmetricKey, _ iv: Data, _ ct: Data, _ aad: Data) throws -> Data {
        if ct.count < 16 { throw Failure(message: "Kısa veri") }
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: iv), ciphertext: ct.dropLast(16), tag: ct.suffix(16))
        return try AES.GCM.open(box, using: key, authenticating: aad)
    }

    static func unwrapPrivateKey(_ password: String, _ wrapped: String) throws -> P384.KeyAgreement.PrivateKey {
        let p = wrapped.split(separator: ".").map(String.init)
        guard p.count == 4, p[0] == "v2",
              let salt = Data(base64Encoded: p[1]), let iv = Data(base64Encoded: p[2]), let ct = Data(base64Encoded: p[3])
        else { throw Failure(message: "Geçersiz anahtar yedeği") }
        let kek = SymmetricKey(data: try pbkdf2(password, salt, 32))
        return try privateKey(try open(kek, iv, ct, Data()))
    }

    static func privateKey(_ pkcs8: Data) throws -> P384.KeyAgreement.PrivateKey {
        if let k = try? P384.KeyAgreement.PrivateKey(derRepresentation: pkcs8) { return k }
        // PKCS#8 icinden 48 baytlik gizli sayiyi elle al
        let b = [UInt8](pkcs8)
        var i = 0
        while i + 5 < b.count {
            if b[i] == 2, b[i + 1] == 1, b[i + 2] == 1, b[i + 3] == 4 {
                let n = Int(b[i + 4])
                if n <= 48, n > 40, i + 5 + n <= b.count {
                    let raw = [UInt8](repeating: 0, count: 48 - n) + b[(i + 5)..<(i + 5 + n)]
                    return try P384.KeyAgreement.PrivateKey(rawRepresentation: Data(raw))
                }
            }
            i += 1
        }
        throw Failure(message: "Özel anahtar okunamadı")
    }

    static func unwrapChatKey(_ priv: P384.KeyAgreement.PrivateKey, _ wrapperPub: String, _ wrapped: String) throws -> SymmetricKey {
        guard let spki = Data(base64Encoded: wrapperPub), let all = Data(base64Encoded: wrapped), all.count > 28
        else { throw Failure(message: "Geçersiz sohbet anahtarı") }
        let pub = try P384.KeyAgreement.PublicKey(derRepresentation: spki)
        let shared = try priv.sharedSecretFromKeyAgreement(with: pub)
        let kw = shared.hkdfDerivedSymmetricKey(using: SHA512.self, salt: Data(count: 64),
                                                sharedInfo: Data("vatsabun:keywrap:v2".utf8), outputByteCount: 32)
        let raw = try open(kw, Data(all.prefix(12)), Data(all.dropFirst(12)), Data())
        return SymmetricKey(data: raw)
    }

    static func encrypt(_ key: SymmetricKey, _ chatId: String, _ sender: String, _ plain: Data) throws -> (String, String) {
        let box = try AES.GCM.seal(try G5B.pack(plain), using: key, authenticating: Data("\(chatId)|\(sender)".utf8))
        return (Data(box.nonce).base64EncodedString(), (box.ciphertext + box.tag).base64EncodedString())
    }

    static func decrypt(_ key: SymmetricKey, _ chatId: String, _ sender: String, _ iv: String, _ ct: String) throws -> Data {
        guard let i = Data(base64Encoded: iv), let c = Data(base64Encoded: ct) else { throw Failure(message: "Bozuk mesaj") }
        return try G5B.unpack(try open(key, i, c, Data("\(chatId)|\(sender)".utf8)))
    }
}

// MARK: - G5B katmani: zstd(2) -> '0'/'1' dizisi -> ters -> SHA-512 + dizi
enum G5B {
    static func pack(_ plain: Data) throws -> Data {
        let input = [UInt8](plain)
        var z = [UInt8](repeating: 0, count: ZSTD_compressBound(input.count))
        let cap = z.count
        let n = ZSTD_compress(&z, cap, input, input.count, 2)
        if ZSTD_isError(n) != 0 { throw Failure(message: "Sıkıştırılamadı") }
        var bits = [UInt8]()
        bits.reserveCapacity(n * 8)
        for byte in z[0..<n] {
            for k in 0..<8 { bits.append(48 + ((byte >> UInt8(7 - k)) & 1)) }
        }
        bits.reverse()
        let body = Data(bits)
        return Data(SHA512.hash(data: body)) + body
    }

    static func unpack(_ payload: Data) throws -> Data {
        let bad = Failure(message: "Mesaj çözülemedi")
        if payload.count < 64 { throw bad }
        let body = Data(payload.dropFirst(64))
        if Data(SHA512.hash(data: body)) != Data(payload.prefix(64)) || body.count % 8 != 0 { throw bad }
        let bits = [UInt8](body.reversed())
        var z = [UInt8](repeating: 0, count: bits.count / 8)
        for i in 0..<z.count {
            var v: UInt8 = 0
            for k in 0..<8 { v = (v << 1) | (bits[i * 8 + k] == 49 ? 1 : 0) }
            z[i] = v
        }
        let size = ZSTD_getFrameContentSize(z, z.count)
        if size == 0 || size > 8_000_000 { throw bad }
        var out = [UInt8](repeating: 0, count: Int(size))
        let cap = out.count
        let n = ZSTD_decompress(&out, cap, z, z.count)
        if ZSTD_isError(n) != 0 { throw bad }
        return Data(out[0..<n])
    }
}

// MARK: - Kimlik, yedek, dosya sifreleme
extension Crypto {
    static func random(_ n: Int) -> Data {
        var b = [UInt8](repeating: 0, count: n)
        _ = SecRandomCopyBytes(kSecRandomDefault, n, &b)
        return Data(b)
    }

    static func newIdentity() -> P384.KeyAgreement.PrivateKey { P384.KeyAgreement.PrivateKey() }

    static func publicB64(_ priv: P384.KeyAgreement.PrivateKey) -> String {
        priv.publicKey.derRepresentation.base64EncodedString()
    }

    static func wrapPrivateKey(_ password: String, _ pkcs8: Data) throws -> String {
        let salt = random(16)
        let kek = SymmetricKey(data: try pbkdf2(password, salt, 32))
        let box = try AES.GCM.seal(pkcs8, using: kek)
        let iv = Data(box.nonce)
        let ct = box.ciphertext + box.tag
        return "v2." + salt.base64EncodedString() + "." + iv.base64EncodedString() + "." + ct.base64EncodedString()
    }

    static func wrapChatKey(_ priv: P384.KeyAgreement.PrivateKey, _ theirPub: String, _ chatKey: Data) throws -> String {
        guard let spki = Data(base64Encoded: theirPub) else { throw Failure(message: "Geçersiz açık anahtar") }
        let pub = try P384.KeyAgreement.PublicKey(derRepresentation: spki)
        let shared = try priv.sharedSecretFromKeyAgreement(with: pub)
        let kw = shared.hkdfDerivedSymmetricKey(using: SHA512.self, salt: Data(count: 64),
                                                sharedInfo: Data("vatsabun:keywrap:v2".utf8), outputByteCount: 32)
        let box = try AES.GCM.seal(chatKey, using: kw)
        var out = Data(box.nonce)
        out.append(box.ciphertext)
        out.append(box.tag)
        return out.base64EncodedString()
    }

    static func encryptFile(_ key: SymmetricKey, _ chatId: String, _ data: Data) throws -> Data {
        let box = try AES.GCM.seal(data, using: key, authenticating: Data("\(chatId)|file".utf8))
        var out = Data(box.nonce)
        out.append(box.ciphertext)
        out.append(box.tag)
        return out
    }

    static func decryptFile(_ key: SymmetricKey, _ chatId: String, _ blob: Data) throws -> Data {
        if blob.count < 28 { throw Failure(message: "Bozuk dosya") }
        return try open(key, Data(blob.prefix(12)), Data(blob.dropFirst(12)), Data("\(chatId)|file".utf8))
    }

    static func sha512Hex(_ d: Data) -> String {
        SHA512.hash(data: d).map { String(format: "%02x", $0) }.joined()
    }

    static func safetyCode(_ a: String, _ b: String) -> String {
        let pair = [a, b].sorted()
        let h = Array(sha512Hex(Data((pair[0] + "|" + pair[1]).utf8)).prefix(32))
        var groups: [String] = []
        for i in 0..<8 { groups.append(String(h[(i * 4)..<(i * 4 + 4)])) }
        return groups.joined(separator: " ")
    }

    static let recoveryAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    static func newRecoveryKey() -> String {
        let letters = Array(recoveryAlphabet)
        var out = ""
        for (i, byte) in random(25).enumerated() {
            if i > 0 && i % 5 == 0 { out += "-" }
            out.append(letters[Int(byte) % 32])
        }
        return out
    }

    static func normalizeRecoveryKey(_ k: String) -> String {
        k.uppercased().filter { recoveryAlphabet.contains($0) }
    }
}
