import SwiftUI
import UIKit
import WebRTC

/// Arama ekrani her seyin (acik sayfalar dahil) ustunde dursun diye ayri pencerede gosterilir.
@MainActor
enum CallWindow {
    static var window: UIWindow? = nil

    static func update() {
        // @Published didSet icinden cagrildigi icin bir sonraki turda calis
        DispatchQueue.main.async { Task { @MainActor in apply() } }
    }

    private static func apply() {
        let m = CallManager.shared
        if m.phase == .idle {
            window?.isHidden = true
            window = nil
            return
        }
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else { return }
        if window == nil {
            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            let w = UIWindow(windowScene: scene)
            w.windowLevel = UIWindow.Level.alert - 1
            let host = UIHostingController(rootView: CallOverlay(calls: m))
            host.view.backgroundColor = UIColor.clear
            w.rootViewController = host
            w.isHidden = false
            window = w
        }
        let bounds = scene.coordinateSpace.bounds
        if m.minimized && m.phase != .incoming && m.phase != .ended {
            let top = scene.statusBarManager?.statusBarFrame.height ?? 24
            window?.frame = CGRect(x: (bounds.width - 230) / 2, y: top, width: 230, height: 32)
        } else {
            window?.frame = bounds
        }
    }
}

struct VideoRenderView: UIViewRepresentable {
    let track: RTCVideoTrack
    var mirror = false
    var fit = false

    final class Holder {
        var track: RTCVideoTrack? = nil
    }

    func makeCoordinator() -> Holder { Holder() }

    func makeUIView(context: Context) -> RTCMTLVideoView {
        let v = RTCMTLVideoView(frame: .zero)
        v.clipsToBounds = true
        return v
    }

    func updateUIView(_ view: RTCMTLVideoView, context: Context) {
        view.videoContentMode = fit ? .scaleAspectFit : .scaleAspectFill
        view.transform = mirror ? CGAffineTransform(scaleX: -1, y: 1) : .identity
        if context.coordinator.track !== track {
            context.coordinator.track?.remove(view)
            track.add(view)
            context.coordinator.track = track
        }
    }

    static func dismantleUIView(_ view: RTCMTLVideoView, coordinator: Holder) {
        coordinator.track?.remove(view)
        coordinator.track = nil
    }
}

private func callTime(_ start: Date?, _ now: Date) -> String {
    let s = max(0, Int(now.timeIntervalSince(start ?? now)))
    return String(format: "%02d:%02d", s / 60, s % 60)
}

struct CallOverlay: View {
    @ObservedObject var calls: CallManager
    @ObservedObject var prefs = CallPrefs.shared
    @State var drag: CGFloat = 0
    @State var dragging = ""
    @State var now = Date()
    @State var routes = false
    let clock = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        Group {
            if calls.minimized && calls.phase != .incoming && calls.phase != .ended {
                pill
            } else {
                full
            }
        }
        .onReceive(clock) { now = $0 }
    }

    var pill: some View {
        Button {
            calls.minimized = false
        } label: {
            HStack(spacing: 6) {
                Ic(.phone, 14, .white)
                Text("Aramaya dön  " + (calls.phase == .active ? callTime(calls.startedAt, now) : calls.status))
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(.white)
                    .lineLimit(1)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 5)
            .background(Color(hex: "#1FA855"))
            .clipShape(Capsule())
        }
    }

    var line: String {
        if calls.phase == .active {
            if !calls.status.isEmpty { return calls.status }
            return prefs.on(.timer) ? callTime(calls.startedAt, now) : ""
        }
        return calls.status
    }

    var showGrid: Bool { calls.group && calls.phase != .incoming && calls.phase != .ended }

    var remote: CallPeer? {
        if calls.group { return nil }
        guard let p = calls.peers.first, p.track != nil, p.cam || p.screen else { return nil }
        return p
    }

    var full: some View {
        ZStack {
            CallBackground().ignoresSafeArea()
            if let p = remote, let t = p.track {
                VideoRenderView(track: t, fit: p.screen).ignoresSafeArea()
            }
            VStack(spacing: 0) {
                Spacer().frame(height: showGrid ? 8 : 24)
                if remote == nil && !showGrid && prefs.avatarSize > 0 {
                    Spacer().frame(height: 40)
                    Avatar(name: calls.peerName, size: prefs.avatarSize, group: calls.group)
                    Spacer().frame(height: 18)
                }
                Text(calls.peerName).font(.system(size: prefs.nameFont, weight: .bold)).foregroundColor(.white)
                Text(line).font(.system(size: 15)).foregroundColor(Color.white.opacity(0.8))
                if calls.screenOn {
                    Text("VatsaBun ekranın paylaşılıyor")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(Color(hex: "#FF8A00"))
                        .padding(.top, 6)
                }
                if showGrid {
                    grid.padding(.vertical, 10)
                } else {
                    Spacer()
                }
                buttons
            }
            .padding(20)

            if calls.phase != .incoming && calls.phase != .ended {
                VStack {
                    HStack {
                        Button {
                            calls.minimized = true
                        } label: {
                            Image(systemName: "arrow.left")
                                .font(.system(size: 20))
                                .foregroundColor(.white)
                                .frame(width: 44, height: 44)
                                .background(Color.black.opacity(0.4))
                                .clipShape(Circle())
                        }
                        Spacer()
                        if !calls.group, !prefs.on(.selfSide) { selfView }
                    }
                    if !calls.group, prefs.on(.selfSide) {
                        HStack {
                            selfView
                            Spacer()
                        }
                    }
                    Spacer()
                }
                .padding(10)
            }

            if routes {
                AppDialog(title: "Ses çıkışı", dismissTitle: "Kapat", onDismiss: { routes = false }) {
                    ForEach(calls.routes()) { r in
                        Button {
                            calls.setRoute(r.id)
                            routes = false
                        } label: {
                            HStack(spacing: 14) {
                                Ic(r.icon, 24)
                                Text(r.label)
                                    .font(.system(size: 16, weight: calls.route == r.id ? .bold : .regular))
                                    .foregroundColor(.primary)
                                Spacer()
                            }
                            .padding(.vertical, 12)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder var selfView: some View {
        if let mine = calls.localTrack, calls.camOn, !calls.screenOn {
            VideoRenderView(track: mine, mirror: calls.frontCamera)
                .frame(width: prefs.on(.selfSize) ? 136 : 96, height: prefs.on(.selfSize) ? 192 : 136)
                .background(Color.black)
                .cornerRadius(12)
        }
    }

    /// Grup aramasi: ben + digerleri, ikiserli doseme.
    var grid: some View {
        let tiles: [CallPeer?] = [nil] + calls.peers.map { Optional($0) }
        let perRow = tiles.count <= 2 ? 1 : 2
        let rows = (tiles.count + perRow - 1) / perRow
        return VStack(spacing: 8) {
            ForEach(0..<rows, id: \.self) { r in
                HStack(spacing: 8) {
                    ForEach(0..<perRow, id: \.self) { c in
                        if r * perRow + c < tiles.count {
                            tile(tiles[r * perRow + c])
                        } else {
                            Color.clear
                        }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    func tile(_ p: CallPeer?) -> some View {
        let name = p?.name ?? "Sen"
        let track = p == nil ? calls.localTrack : p?.track
        let show = p == nil ? (calls.camOn && !calls.screenOn) : (p?.cam == true || p?.screen == true)
        let waiting = p != nil && p?.connected != true
        return ZStack(alignment: .bottomLeading) {
            Color(hex: "#1F2C34")
            if let t = track, show {
                VideoRenderView(track: t, mirror: p == nil && calls.frontCamera, fit: p?.screen == true)
            } else {
                Avatar(name: name, size: 64)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Text(waiting ? name + " · bağlanıyor" : name)
                .font(.system(size: 12))
                .foregroundColor(.white)
                .lineLimit(1)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(Color.black.opacity(0.6))
                .cornerRadius(6)
                .padding(6)
        }
        .cornerRadius(14)
    }

    @ViewBuilder var buttons: some View {
        if calls.phase == .incoming {
            HStack {
                Spacer()
                if prefs.on(.answer) {
                    swipeUp("reject", .phoneOff, "Reddet", Color(hex: "#D93025")) { calls.reject() }
                    Spacer()
                    swipeUp("accept", calls.video ? .video : .phone, "Kabul et", Color(hex: "#1FA855")) { calls.accept() }
                } else {
                    round(.phoneOff, "Reddet", bg: Color(hex: "#D93025")) { calls.reject() }
                    Spacer()
                    round(calls.video ? .video : .phone, "Kabul et", bg: Color(hex: "#1FA855")) { calls.accept() }
                }
                Spacer()
            }
            .padding(.bottom, 24)
        } else if calls.phase != .ended {
            VStack(spacing: 14) {
                HStack {
                    Spacer()
                    round(calls.micOn ? .mic : .micOff, calls.micOn ? "Sessiz" : "Sesi aç", on: !calls.micOn) { calls.toggleMic() }
                    Spacer()
                    round(.speaker, "Ses") { routes = true }
                    Spacer()
                    round(calls.camOn ? .camera : .cameraOff, "Kamera", on: calls.camOn) { calls.toggleCam() }
                    Spacer()
                }
                HStack {
                    Spacer()
                    if calls.camOn && !calls.screenOn {
                        round(.flip, "Çevir") { calls.switchCamera() }
                        Spacer()
                    }
                    if calls.phase == .active {
                        round(.screen, calls.screenOn ? "Paylaşımı durdur" : "Ekran paylaş", on: calls.screenOn) { calls.toggleScreen() }
                        Spacer()
                    }
                    round(.phoneOff, "Kapat", bg: Color(hex: "#D93025")) { calls.hangUp() }
                    Spacer()
                }
            }
            .padding(.bottom, 8)
        }
    }

    func circle(_ ic: G, _ fg: Color, _ bg: Color) -> some View {
        let size = prefs.buttonSize
        return Ic(ic, size * 0.46, fg)
            .frame(width: size, height: size)
            .background(bg)
            .cornerRadius(prefs.on(.btnShape) ? 16 : size / 2)
    }

    func round(_ ic: G, _ label: String, on: Bool = false, bg: Color = Color.white.opacity(0.2), _ action: @escaping () -> Void) -> some View {
        VStack(spacing: 4) {
            Button(action: action) {
                circle(ic, on ? .black : .white, on ? Color.white : bg)
            }
            if prefs.on(.labels) { Text(label).font(.system(size: 11)).foregroundColor(.white) }
        }
    }

    /// "Yukari kaydir" ile cevaplama/reddetme.
    func swipeUp(_ id: String, _ ic: G, _ label: String, _ bg: Color, _ action: @escaping () -> Void) -> some View {
        VStack(spacing: 6) {
            Text("Yukarı kaydır").font(.system(size: 11)).foregroundColor(Color.white.opacity(0.6))
            circle(ic, .white, bg)
            if prefs.on(.labels) { Text(label).font(.system(size: 11)).foregroundColor(.white) }
        }
        .offset(x: 0, y: dragging == id ? drag : 0)
        .gesture(
            DragGesture()
                .onChanged { v in
                    dragging = id
                    drag = min(0, max(-120, v.translation.height))
                }
                .onEnded { v in
                    drag = 0
                    if v.translation.height <= -90 { action() }
                }
        )
    }
}
