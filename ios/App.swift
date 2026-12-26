import SwiftUI
import UIKit
import UserNotifications

@main
struct VatsabunApp: App {
    @StateObject var store = Store()

    init() {
        UITextView.appearance().backgroundColor = .clear
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }
    var body: some Scene {
        WindowGroup { RootView().environmentObject(store) }
    }
}

extension Color {
    init(hex: String) {
        let v = UInt64(hex.replacingOccurrences(of: "#", with: ""), radix: 16) ?? 0x18B764
        self.init(red: Double((v >> 16) & 255) / 255, green: Double((v >> 8) & 255) / 255, blue: Double(v & 255) / 255)
    }
}

struct RootView: View {
    @EnvironmentObject var store: Store
    @Environment(\.scenePhase) var phase
    @AppStorage("theme") var theme = 0

    var scheme: ColorScheme? {
        if theme == 1 { return .light }
        if theme >= 2 { return .dark }
        return nil
    }

    var body: some View {
        content
            .id(theme) // siyah tema renkleri yeniden hesaplansin
            .accentColor(Theme.primary)
            .preferredColorScheme(scheme)
            .onChange(of: phase) { p in
                if p == .active { store.resume() } else if p == .background { store.wentBackground() }
            }
            .onOpenURL { url in store.receiveShared(url) }
            .overlay(snackbar, alignment: .bottom)
    }

    /// Android Snackbar gibi: birkac saniye gorunup kaybolur.
    @ViewBuilder var snackbar: some View {
        if let text = store.notice {
            Text(text)
                .font(.system(size: 14))
                .foregroundColor(Theme.dyn("#F4EFF4", "#313033"))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
                .background(Theme.dyn("#313033", "#E6E1E5"))
                .cornerRadius(4)
                .padding(.horizontal, 12)
                .padding(.bottom, 84)
                .onTapGesture { store.notice = nil }
                .task(id: text) {
                    try? await Task.sleep(nanoseconds: 4_000_000_000)
                    if !Task.isCancelled && store.notice == text { store.notice = nil }
                }
        }
    }

    @ViewBuilder var content: some View {
        if store.me == nil {
            AuthView()
        } else {
            SignedInRoot()
        }
    }
}

