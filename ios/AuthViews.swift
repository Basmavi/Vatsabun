import SwiftUI
import UIKit

// Android AuthUi.kt karsiligi.
// mode: 0 giris, 1 kayit, 2 dogrulama kodu, 3 kurtarma (e-posta), 4 kurtarma (kod + yeni parola), 5 iki adimli giris

struct AuthView: View {
    @EnvironmentObject var store: Store
    @State var mode = 0
    @State var email = ""
    @State var password = ""
    @State var name = ""
    @State var phone = ""
    @State var code = ""
    @State var code2 = ""
    @State var recoveryKey = ""
    @State var noKey = false
    @State var ticket: (String, String?)? = nil
    @State var step: TwoFactorStep? = nil
    @State var busy = false
    @State var error = ""
    @State var info = ""

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                GradientBar {
                    VStack(spacing: 4) {
                        BrandLogo(size: 96)
                        Text("Vatsabun").font(.system(size: 30, weight: .bold)).foregroundColor(.white).padding(.top, 4)
                        Text("Uçtan uca şifreli mesajlaşma").font(.system(size: 14)).foregroundColor(Color.white.opacity(0.92))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 24)
                    .padding(.bottom, 28)
                }
                form
                    .padding(20)
                    .frame(maxWidth: 500)
            }
        }
        .background(Theme.background.ignoresSafeArea())
    }

    var title: String {
        switch mode {
        case 0: return "Giriş yap"
        case 1: return "Hesap oluştur"
        case 3, 4: return "Hesabı kurtar"
        case 5: return "Giriş kodları"
        default: return "E-postanı doğrula"
        }
    }

    var buttonTitle: String {
        switch mode {
        case 0, 5: return "Giriş yap"
        case 1: return "Kayıt ol"
        case 3: return "Kod gönder"
        case 4: return "Parolayı yenile"
        default: return "Doğrula"
        }
    }

    func note(_ text: String) -> some View {
        Text(text).font(.system(size: 13)).foregroundColor(Theme.muted)
    }

    var form: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.system(size: 22, weight: .bold))
            fields
            if !info.isEmpty { Text(info).font(.system(size: 14)).foregroundColor(Theme.primary) }
            if !error.isEmpty { Text(error).font(.system(size: 14)).foregroundColor(Theme.error) }
            Button(action: submit) {
                ZStack {
                    if busy {
                        ProgressView()
                    } else {
                        Text(buttonTitle).font(.system(size: 16, weight: .semibold)).foregroundColor(.white)
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: 50)
                .background(Theme.primary)
                .clipShape(Capsule())
            }
            .disabled(busy)
            links.frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder var fields: some View {
        if mode == 1 { MField(label: "Adın", text: $name) }
        MField(label: mode == 0 ? "E-posta veya telefon" : "E-posta", text: $email, keyboard: .emailAddress)
            .disabled(mode == 2 || mode == 4 || mode == 5)
        if mode == 3 {
            note("E-postana bir kod göndereceğiz. Kurtarma anahtarın varsa tüm mesajların geri gelir; yoksa yeni parolayla hesap sıfırlanır ve eski mesajlar kaybolur.")
        }
        if mode == 4 { MField(label: "6 haneli kod", text: $code, keyboard: .numberPad) }
        if mode != 2 && mode != 3 && mode != 5 {
            MField(label: mode == 4 ? "Yeni parola" : "Parola", text: $password, secure: true)
        }
        if mode == 4 {
            MField(label: "Kurtarma anahtarı", text: $recoveryKey, plain: true).disabled(noKey)
            note("XXXXX-XXXXX-XXXXX-XXXXX-XXXXX")
            CheckRow(label: "Anahtarım yok — hesabı sıfırla (eski mesajlar kaybolur)", on: noKey) { noKey.toggle() }
        }
        if mode == 1 {
            MField(label: "Telefon (isteğe bağlı)", text: $phone, keyboard: .phonePad)
            note("Boş bırakabilirsin. Girersen insanlar seni numarayla da bulabilir.")
        }
        if mode == 5 {
            MField(label: "E-posta kodu (6 hane)", text: $code, keyboard: .numberPad)
            if step?.needsPhone == true { MField(label: "Telefon (SMS) kodu (6 hane)", text: $code2, keyboard: .numberPad) }
        }
        if mode == 2 {
            note("Kod 10 dakika geçerli. Gelen kutunda yoksa spam klasörüne de bak.")
            MField(label: "6 haneli kod", text: $code, keyboard: .numberPad)
        }
    }

    @ViewBuilder var links: some View {
        VStack(spacing: 0) {
            if mode == 2 {
                MTextButton(title: "Kodu tekrar gönder", enabled: !busy) {
                    run {
                        try await store.resend(email)
                        info = "Yeni kod gönderildi."
                    }
                }
                MTextButton(title: "Geri dön") { back() }
            } else if mode == 3 || mode == 4 || mode == 5 {
                MTextButton(title: "Geri dön") { back() }
            } else {
                if mode == 0 {
                    MTextButton(title: "Parolamı unuttum") {
                        back()
                        mode = 3
                        password = ""
                    }
                }
                MTextButton(title: mode == 0 ? "Hesabın yok mu? Kayıt ol" : "Zaten hesabın var mı? Giriş yap") {
                    mode = mode == 0 ? 1 : 0
                    error = ""
                    info = ""
                }
                note("Ücretsiz sunucu uykudaysa ilk istek 1 dakika sürebilir.").padding(.top, 6)
            }
        }
    }

    func back() {
        mode = 0
        error = ""
        info = ""
        ticket = nil
        step = nil
        code = ""
        code2 = ""
    }

    func run(_ work: @escaping @MainActor () async throws -> Void) {
        busy = true
        error = ""
        info = ""
        Task {
            do { try await work() } catch { self.error = error.localizedDescription }
            busy = false
        }
    }

    func submit() {
        let em = email.trimmingCharacters(in: .whitespacesAndNewlines)
        switch mode {
        case 0:
            if em.isEmpty || password.isEmpty {
                error = "E-posta (ya da telefon) ve parolayı gir."
                return
            }
            run {
                do {
                    if let s = try await store.login(em, password) {
                        step = s
                        code = ""
                        code2 = ""
                        mode = 5
                        info = s.needsPhone ? "E-postana ve telefonuna birer kod gönderdik. İkisini de gir." : "E-postana bir kod gönderdik."
                    }
                } catch let f as Failure where f.message == errorText("not_verified") {
                    mode = 2
                    try await store.resend(em)
                    info = "E-postana bir doğrulama kodu gönderdik."
                }
            }
        case 1:
            if name.trimmingCharacters(in: .whitespaces).isEmpty { error = "Adını gir."; return }
            if !em.contains("@") || !em.contains(".") { error = "Geçerli bir e-posta gir."; return }
            if password.count < 6 { error = "Parola en az 6 karakter olmalı."; return }
            run {
                try await store.register(email: em, password: password, name: name, phone: phone)
                code = ""
                mode = 2
                info = "\(em) adresine 6 haneli bir kod gönderdik."
            }
        case 3:
            if !em.contains("@") { error = "Hesabının e-posta adresini gir."; return }
            run {
                try await store.recoverRequest(em)
                code = ""
                mode = 4
                info = "Hesap varsa \(em) adresine 6 haneli bir kod gönderdik."
            }
        case 4:
            if code.count != 6 && ticket == nil { error = "6 haneli kodu gir."; return }
            if password.count < 6 { error = "Yeni parola en az 6 karakter olmalı."; return }
            run {
                var t: (String, String?)
                if let saved = ticket {
                    t = saved
                } else {
                    t = try await store.recoverCheck(em, code)
                    ticket = t
                }
                if t.1 != nil && recoveryKey.trimmingCharacters(in: .whitespaces).isEmpty && !noKey {
                    error = "Bu hesapta kurtarma anahtarı var. Anahtarını gir; yoksa aşağıdaki kutuyu işaretle (eski mesajlar kaybolur)."
                    return
                }
                try await store.recoverFinish(email: em, token: t.0, backup: t.1, newPassword: password,
                                              recoveryKey: noKey ? "" : recoveryKey)
            }
        case 5:
            guard let s = step else { return }
            if code.count != 6 || (s.needsPhone && code2.count != 6) { error = "6 haneli kod(lar)ı gir."; return }
            run { try await store.finishTwoFactor(s, code, code2) }
        default:
            if code.count != 6 { error = "6 haneli kodu gir."; return }
            run { try await store.verify(email, password, code) }
        }
    }
}
