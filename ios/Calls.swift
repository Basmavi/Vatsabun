import SwiftUI
import UIKit
import AVFoundation
import AudioToolbox
import ReplayKit
import WebRTC

/// Android CallManager ile ayni sinyal protokolu (birebir "call", grup "gcall").
enum CallPhase { case idle, outgoing, incoming, connecting, active, ended }

final class CallPeer: Identifiable {
    let id: String
    let name: String
    var track: RTCVideoTrack? = nil
    var cam = false
    var screen = false
    var connected = false
    var pc: RTCPeerConnection? = nil
    var sender: RTCRtpSender? = nil
    var proxy: PeerProxy? = nil
    var remoteSet = false
    var pendingIce: [RTCIceCandidate] = []
    init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

/// RTCPeerConnection geri cagrilari WebRTC is parcacigindan gelir; ana aktore tasinir.
final class PeerProxy: NSObject, RTCPeerConnectionDelegate {
    var onIce: ((String, Int32, String) -> Void)? = nil
    var onState: ((RTCPeerConnectionState) -> Void)? = nil
    var onVideo: ((RTCVideoTrack) -> Void)? = nil

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        onIce?(candidate.sdpMid ?? "", candidate.sdpMLineIndex, candidate.sdp)
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        onState?(newState)
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didStartReceivingOn transceiver: RTCRtpTransceiver) {
        if let t = transceiver.receiver.track as? RTCVideoTrack { onVideo?(t) }
    }
}

struct AudioRoute: Identifiable {
    let id: String
    let label: String
    let icon: G
}

@MainActor
final class CallManager: ObservableObject {
    static let shared = CallManager()
    weak var store: Store? = nil

    @Published var phase: CallPhase = .idle { didSet { CallWindow.update() } }
    @Published var minimized = false { didSet { CallWindow.update() } }
    @Published var status = ""
    var chatId = ""
    var peerName = ""
    var video = false
    var micOn = true
    var camOn = false
    var screenOn = false
    var group = false
    var frontCamera = true
    var startedAt: Date? = nil
    var peers: [CallPeer] = []
    var localTrack: RTCVideoTrack? = nil
    var route = ""

    private var callId = ""
    private var peerId = ""
    private var isCaller = false
    private var factory: RTCPeerConnectionFactory? = nil
    private var audioTrack: RTCAudioTrack? = nil
    private var videoSource: RTCVideoSource? = nil
    private var videoTrackOut: RTCVideoTrack? = nil
    private var camera: RTCCameraVideoCapturer? = nil
    private var screenCapturer: RTCVideoCapturer? = nil
    private var mediaReady = false
    private var joined = false
    private var hadPeer = false
    private var earlyIce: [String: [RTCIceCandidate]] = [:]
    private var iceServers: [RTCIceServer] = []
    private var ringTimer: Timer? = nil
    private var flashTimer: Timer? = nil
    private var flashOn = false
    private var timeout: Task<Void, Never>? = nil
    private var serial = 0

    var inCall: Bool { phase != .idle }

    private func refresh() { objectWillChange.send() }

    private func after(_ seconds: Double, _ body: @escaping @MainActor () -> Void) {
        timeout?.cancel()
        let n = serial
        timeout = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            if !Task.isCancelled && self?.serial == n { body() }
        }
    }

    private func send(_ kind: String, _ data: String? = nil, to: String? = nil) {
        var j: JSON = ["type": group ? "gcall" : "call", "chatId": chatId, "callId": callId, "kind": kind, "video": video]
        if let d = data { j["data"] = d }
        if group, let t = to { j["to"] = t }
        store?.sendSignal(j)
    }

    private static func json(_ j: JSON) -> String {
        guard let d = try? JSONSerialization.data(withJSONObject: j) else { return "{}" }
        return String(data: d, encoding: .utf8) ?? "{}"
    }

    private static func parse(_ s: String) -> JSON {
        (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? JSON ?? [:]
    }

    private func allow(_ withVideo: Bool) async -> Bool {
        let mic = await AVCaptureDevice.requestAccess(for: .audio)
        if withVideo { _ = await AVCaptureDevice.requestAccess(for: .video) }
        return mic
    }

    // MARK: - Baslat / karsila
    func start(_ chat: Chat, video withVideo: Bool) {
        if inCall { minimized = false; return }
        guard let st = store else { return }
        let other = st.other(chat)
        if !chat.isGroup && other == nil { return }
        Task {
            if !(await allow(withVideo)) {
                st.notice = "Arama için mikrofon izni gerekli."
                return
            }
            if inCall { return }
            reset()
            group = chat.isGroup
            chatId = chat.id
            peerName = st.title(chat)
            video = withVideo
            camOn = withVideo && !CallPrefs.shared.on(.camOff)
            isCaller = true
            callId = String(UUID().uuidString.lowercased().prefix(24))
            if group {
                status = "Bağlanıyor..."
                phase = .connecting
                if await prepare() { joinRoom() }
            } else {
                peerId = other?.id ?? ""
                status = "Aranıyor..."
                phase = .outgoing
                send("invite")
                after(45) { [weak self] in self?.hangUp("Cevap yok") }
            }
        }
    }

    func accept() {
        if phase != .incoming { return }
        stopRing()
        timeout?.cancel()
        status = "Bağlanıyor..."
        phase = .connecting
        Task {
            if !(await allow(video)) {
                store?.notice = "Arama için mikrofon izni gerekli."
                if !group { send("reject") }
                finish("")
                return
            }
            camOn = video && !CallPrefs.shared.on(.camOff)
            if !(await prepare()) { return }
            if group {
                joinRoom()
            } else {
                _ = addPeer(peerId)
                send("accept")
                after(30) { [weak self] in self?.hangUp("Bağlantı kurulamadı") }
            }
        }
    }

    func reject() {
        if phase != .incoming { return }
        if !group { send("reject") }
        finish("")
    }

    func hangUp(_ text: String = "") {
        if phase == .idle || phase == .ended { return }
        if group {
            if joined { send("leave") }
        } else {
            send("end")
        }
        finish(text)
    }

    private func joinRoom() {
        joined = true
        send("join")
        after(30) { [weak self] in self?.hangUp("Bağlantı kurulamadı") }
    }

    /// WebSocket yeniden baglandi: grup odasindan dusmusuzdur.
    func onReconnect() {
        if !group || !joined || !mediaReady || phase == .ended || phase == .idle { return }
        for p in peers { removePeer(p.id) }
        send("join")
    }

    // MARK: - Gelen sinyal
    func onSignal(_ j: JSON) {
        let isGroupMessage = j.str("type") == "gcall"
        let kind = j.str("kind")
        let id = j.str("callId")
        let chat = j.str("chatId")
        let from = j.str("from")
        let data = j.str("data")

        if kind == "invite" || kind == "ring" {
            if inCall {
                if kind == "invite" && id != callId {
                    store?.sendSignal(["type": "call", "chatId": chat, "callId": id, "kind": "busy", "video": false])
                }
                return
            }
            guard let st = store, let c = st.chat(chat) else { return }
            reset()
            chatId = chat
            callId = id
            peerId = from
            group = isGroupMessage
            peerName = st.title(c)
            video = j.bool("video")
            isCaller = false
            status = group ? (video ? "Görüntülü grup araması" : "Sesli grup araması")
                : (video ? "Görüntülü arama" : "Sesli arama")
            phase = .incoming
            startRing()
            st.localNotify(title: peerName, body: status)
            after(45) { [weak self] in
                guard let self = self else { return }
                if self.group { self.finish("Cevapsız arama") } else { self.hangUp("Cevap yok") }
            }
            return
        }

        if !inCall || phase == .ended || chat != chatId || isGroupMessage != group { return }
        if isGroupMessage && kind == "peers" {
            if !joined { return }
            callId = id
            timeout?.cancel()
            if startedAt == nil { startedAt = Date() }
            let list = (try? JSONSerialization.jsonObject(with: Data(data.utf8))) as? [String] ?? []
            status = list.isEmpty ? "Diğerleri bekleniyor..." : "Bağlanıyor..."
            phase = .active
            for uid in list {
                if let p = addPeer(uid) { makeOffer(p) }
            }
            if list.isEmpty {
                after(60) { [weak self] in
                    guard let self = self, !self.hadPeer else { return }
                    self.hangUp("Cevap yok")
                }
            }
            refresh()
            return
        }
        if id != callId { return }
        switch kind {
        case "unreachable": finish("Kullanıcıya ulaşılamıyor")
        case "busy": finish("Meşgul")
        case "reject": finish("Reddedildi")
        case "end", "ended": finish(phase == .incoming ? "Cevapsız arama" : "Arama bitti")
        case "full": finish("Arama dolu (en fazla 6 kişi)")
        case "accept":
            if isCaller && phase == .outgoing {
                timeout?.cancel()
                status = "Bağlanıyor..."
                phase = .connecting
                Task {
                    if !(await prepare()) { return }
                    if let p = addPeer(peerId) { makeOffer(p) }
                    after(30) { [weak self] in self?.hangUp("Bağlantı kurulamadı") }
                }
            }
        case "joined":
            if joined {
                hadPeer = true
                if !peers.contains(where: { $0.id == from }) {
                    peers.append(CallPeer(id: from, name: store?.senderName(chatId, from) ?? peerName))
                }
                refresh()
            }
        case "left":
            removePeer(from)
            if phase == .active && peers.isEmpty { status = "Diğerleri bekleniyor..." }
            applyBitrate()
            refresh()
        default:
            if !group || joined { onPeerSignal(kind, group ? from : peerId, data) }
        }
    }

    private func onPeerSignal(_ kind: String, _ from: String, _ data: String) {
        let o = CallManager.parse(data)
        switch kind {
        case "offer":
            guard let peer = addPeer(from), let pc = peer.pc else { return }
            pc.setRemoteDescription(RTCSessionDescription(type: .offer, sdp: o.str("s"))) { [weak self] error in
                Task { @MainActor in
                    guard let self = self, error == nil, peer.pc === pc else { return }
                    peer.remoteSet = true
                    self.flushIce(peer)
                    self.makeAnswer(peer)
                }
            }
        case "answer":
            guard let peer = peers.first(where: { $0.id == from }), let pc = peer.pc else { return }
            pc.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: o.str("s"))) { [weak self] error in
                Task { @MainActor in
                    guard let self = self, error == nil, peer.pc === pc else { return }
                    peer.remoteSet = true
                    self.flushIce(peer)
                }
            }
        case "ice":
            let c = RTCIceCandidate(sdp: o.str("c"), sdpMLineIndex: Int32(o.int("i")), sdpMid: o.str("m"))
            let peer = peers.first { $0.id == from }
            if let p = peer, let pc = p.pc {
                if p.remoteSet { pc.add(c) { _ in } } else { p.pendingIce.append(c) }
            } else {
                earlyIce[from, default: []].append(c)
            }
        case "video":
            if let p = peers.first(where: { $0.id == from }) {
                p.cam = o.bool("cam")
                p.screen = o.bool("screen")
                refresh()
            }
        default: break
        }
    }

    private func flushIce(_ peer: CallPeer) {
        guard let pc = peer.pc else { return }
        for c in peer.pendingIce { pc.add(c) { _ in } }
        peer.pendingIce = []
    }

    // MARK: - Medya
    private func prepare() async -> Bool {
        let n = serial
        var servers: [RTCIceServer] = []
        if let r = try? await Net.call("GET", "/api/calls/ice") {
            for s in r.list("iceServers") {
                var urls = s["urls"] as? [String] ?? []
                if let one = s["urls"] as? String { urls = [one] }
                if urls.isEmpty { continue }
                if let u = s.optStr("username") {
                    servers.append(RTCIceServer(urlStrings: urls, username: u, credential: s.str("credential")))
                } else {
                    servers.append(RTCIceServer(urlStrings: urls))
                }
            }
        }
        if servers.isEmpty { servers = [RTCIceServer(urlStrings: ["stun:stun.l.google.com:19302"])] }
        if n != serial || !inCall || phase == .ended { return false }
        iceServers = servers
        createMedia()
        return true
    }

    private func makeFactory() -> RTCPeerConnectionFactory {
        if let f = factory { return f }
        _ = RTCInitializeSSL()
        let f = RTCPeerConnectionFactory(encoderFactory: RTCDefaultVideoEncoderFactory(),
                                         decoderFactory: RTCDefaultVideoDecoderFactory())
        factory = f
        return f
    }

    private func createMedia() {
        if mediaReady { return }
        let f = makeFactory()
        let none = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        let audio = f.audioSource(with: none)
        audioTrack = f.audioTrack(with: audio, trackId: "a0")
        audioTrack?.isEnabled = micOn
        let source = f.videoSource()
        videoSource = source
        videoTrackOut = f.videoTrack(with: source, trackId: "v0")
        mediaReady = true
        UIApplication.shared.isIdleTimerDisabled = CallPrefs.shared.on(.keepOn)
        if video && camOn { startCamera() }
        // Goruntulu/grup: hoparlor, sesli birebir: ahize
        setRoute(video || group || CallPrefs.shared.on(.speaker) ? "speaker" : "ear")
        updateProximity()
    }

    private func addPeer(_ userId: String) -> CallPeer? {
        if !mediaReady { return nil }
        var existing = peers.first { $0.id == userId }
        if let p = existing, p.pc != nil { return p }
        if existing == nil {
            let p = CallPeer(id: userId, name: group ? (store?.senderName(chatId, userId) ?? peerName) : peerName)
            peers.append(p)
            existing = p
        }
        guard let peer = existing else { return nil }
        if group { hadPeer = true }

        let config = RTCConfiguration()
        config.iceServers = iceServers
        config.sdpSemantics = .unifiedPlan
        config.continualGatheringPolicy = .gatherContinually
        let proxy = PeerProxy()
        let none = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        guard let pc = makeFactory().peerConnection(with: config, constraints: none, delegate: proxy) else { return nil }
        peer.proxy = proxy
        peer.pc = pc
        proxy.onIce = { [weak self] mid, index, sdp in
            Task { @MainActor in
                guard let self = self, peer.pc === pc else { return }
                self.send("ice", CallManager.json(["m": mid, "i": Int(index), "c": sdp]), to: peer.id)
            }
        }
        proxy.onState = { [weak self] state in
            Task { @MainActor in
                if peer.pc === pc { self?.onState(peer, state) }
            }
        }
        proxy.onVideo = { [weak self] track in
            Task { @MainActor in
                if peer.pc === pc {
                    peer.track = track
                    self?.refresh()
                }
            }
        }
        if let a = audioTrack { _ = pc.add(a, streamIds: ["vs"]) }
        if let v = videoTrackOut { peer.sender = pc.add(v, streamIds: ["vs"]) }
        if let early = earlyIce[userId] {
            peer.pendingIce += early
            earlyIce[userId] = nil
        }
        applyBitrate()
        refresh()
        return peer
    }

    private func onState(_ peer: CallPeer, _ state: RTCPeerConnectionState) {
        switch state {
        case .connected:
            peer.connected = true
            status = ""
            if !group && phase == .connecting {
                timeout?.cancel()
                startedAt = Date()
                phase = .active
                buzz()
            }
            announceVideo()
            applyBitrate()
            setRoute(route)
        case .failed:
            peer.connected = false
            if !group { hangUp("Bağlantı koptu") }
        case .disconnected:
            peer.connected = false
            if !group && phase == .active { status = "Bağlantı zayıf..." }
        default:
            break
        }
        refresh()
    }

    private func removePeer(_ userId: String) {
        guard let peer = peers.first(where: { $0.id == userId }) else { return }
        let pc = peer.pc
        peer.pc = nil
        peer.proxy = nil
        peer.sender = nil
        peer.track = nil
        peers.removeAll { $0.id == userId }
        earlyIce[userId] = nil
        pc?.close()
    }

    private func applyBitrate() {
        var bps = 900_000
        if group { bps = max(150_000, bps / max(1, peers.count)) }
        for peer in peers {
            guard let s = peer.sender else { continue }
            let p = s.parameters
            for e in p.encodings { e.maxBitrateBps = NSNumber(value: bps) }
            s.parameters = p
        }
    }

    private func makeOffer(_ peer: CallPeer) {
        guard let pc = peer.pc else { return }
        let none = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        pc.offer(for: none) { [weak self] sdp, _ in
            Task { @MainActor in
                guard let self = self, let d = sdp, peer.pc === pc else { return }
                pc.setLocalDescription(d) { _ in }
                self.send("offer", CallManager.json(["s": d.sdp]), to: peer.id)
            }
        }
    }

    private func makeAnswer(_ peer: CallPeer) {
        guard let pc = peer.pc else { return }
        let none = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        pc.answer(for: none) { [weak self] sdp, _ in
            Task { @MainActor in
                guard let self = self, let d = sdp, peer.pc === pc else { return }
                pc.setLocalDescription(d) { _ in }
                self.send("answer", CallManager.json(["s": d.sdp]), to: peer.id)
            }
        }
    }

    // MARK: - Kamera / ekran / ses
    private func announceVideo() {
        updateProximity()
        if !inCall { return }
        let data = CallManager.json(["cam": camOn && !screenOn, "screen": screenOn])
        if group {
            for p in peers { send("video", data, to: p.id) }
        } else {
            send("video", data)
        }
    }

    private var saver: Bool { UserDefaults.standard.bool(forKey: "dataSaver") }
    /// Bilgiler > Arama ve veri: cozunurluk yuzdesi (veri tasarrufunda %50).
    private var scale: Int32 {
        if saver { return 50 }
        let q = UserDefaults.standard.integer(forKey: "callQuality")
        return q == 100 || q == 50 ? Int32(q) : 75
    }

    private func startCamera() {
        guard let source = videoSource, camera == nil else { return }
        let devices = RTCCameraVideoCapturer.captureDevices()
        let wanted: AVCaptureDevice.Position = frontCamera ? .front : .back
        guard let device = devices.first(where: { $0.position == wanted }) ?? devices.first else {
            camOn = false
            return
        }
        // 960 genislige en yakin bicim
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        func distance(_ f: AVCaptureDevice.Format) -> Int {
            Int(abs(CMVideoFormatDescriptionGetDimensions(f.formatDescription).width - 960))
        }
        guard let format = formats.min(by: { distance($0) < distance($1) }) else {
            camOn = false
            return
        }
        let capturer = RTCCameraVideoCapturer(delegate: source)
        capturer.startCapture(with: device, format: format, fps: saver ? 15 : 24)
        videoSource?.adaptOutputFormat(toWidth: 960 * scale / 100, height: 540 * scale / 100, fps: saver ? 15 : 24)
        camera = capturer
        localTrack = videoTrackOut
        camOn = true
    }

    private func stopCamera() {
        camera?.stopCapture()
        camera = nil
        localTrack = nil
    }

    func toggleMic() {
        micOn.toggle()
        audioTrack?.isEnabled = micOn
        refresh()
    }

    func toggleCam() {
        if screenOn || !mediaReady { return }
        if camOn {
            stopCamera()
            camOn = false
            announceVideo()
            refresh()
        } else {
            Task {
                if await AVCaptureDevice.requestAccess(for: .video) {
                    startCamera()
                    announceVideo()
                    refresh()
                }
            }
        }
    }

    func switchCamera() {
        if !camOn || screenOn { return }
        frontCamera.toggle()
        camera?.stopCapture { [weak self] in
            Task { @MainActor in
                guard let self = self, self.inCall else { return }
                self.camera = nil
                self.startCamera()
                self.refresh()
            }
        }
    }

    /// iOS'ta uzanti olmadan yalnizca Vatsabun ekrani paylasilabilir (ReplayKit).
    func toggleScreen() {
        if screenOn {
            stopScreen()
            return
        }
        guard let source = videoSource else { return }
        let recorder = RPScreenRecorder.shared()
        let capturer = RTCVideoCapturer(delegate: source)
        screenCapturer = capturer
        source.adaptOutputFormat(toWidth: 720 * scale / 100, height: 1280 * scale / 100, fps: saver ? 8 : 12)
        recorder.startCapture(handler: { sample, type, _ in
            guard type == .video, let buffer = CMSampleBufferGetImageBuffer(sample) else { return }
            let time = Int64(CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sample)) * 1_000_000_000)
            let frame = RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: buffer), rotation: ._0, timeStampNs: time)
            source.capturer(capturer, didCapture: frame)
        }, completionHandler: { [weak self] error in
            Task { @MainActor in
                guard let self = self else { return }
                if error != nil {
                    self.store?.notice = "Ekran paylaşımı başlatılamadı."
                    return
                }
                if !self.inCall {
                    RPScreenRecorder.shared().stopCapture { _ in }
                    return
                }
                self.stopCamera()
                self.camOn = false
                self.screenOn = true
                self.announceVideo()
                self.refresh()
            }
        })
    }

    private func stopScreen() {
        if !screenOn { return }
        RPScreenRecorder.shared().stopCapture { _ in }
        screenCapturer = nil
        screenOn = false
        videoSource?.adaptOutputFormat(toWidth: 960 * scale / 100, height: 540 * scale / 100, fps: saver ? 15 : 24)
        if video && inCall { startCamera() }
        announceVideo()
        refresh()
    }

    func routes() -> [AudioRoute] {
        var out = [AudioRoute(id: "speaker", label: "Hoparlör", icon: .speaker)]
        if UIDevice.current.userInterfaceIdiom == .phone { out.append(AudioRoute(id: "ear", label: "Ahize", icon: .ear)) }
        for i in AVAudioSession.sharedInstance().availableInputs ?? [] {
            if i.portType == .bluetoothHFP { out.append(AudioRoute(id: "bt", label: "Bluetooth: " + i.portName, icon: .bluetooth)) }
            if i.portType == .headsetMic { out.append(AudioRoute(id: "wired", label: "Kulaklık (kablolu)", icon: .headset)) }
        }
        return out
    }

    func setRoute(_ id: String) {
        route = id
        let s = AVAudioSession.sharedInstance()
        let inputs = s.availableInputs ?? []
        let headset = inputs.first { $0.portType == .bluetoothHFP || $0.portType == .headsetMic }
        if id == "speaker" {
            // Kulaklik takiliysa sesi hoparlore zorlama
            try? s.overrideOutputAudioPort(headset == nil ? .speaker : .none)
        } else {
            try? s.overrideOutputAudioPort(.none)
            let type: AVAudioSession.Port = id == "bt" ? .bluetoothHFP : (id == "wired" ? .headsetMic : .builtInMic)
            if let input = inputs.first(where: { $0.portType == type }) { try? s.setPreferredInput(input) }
        }
        updateProximity()
        refresh()
    }

    // MARK: - Zil
    private func startRing() {
        stopRing()
        ringOnce()
        ringTimer = Timer.scheduledTimer(withTimeInterval: 2.5, repeats: true) { _ in
            Task { @MainActor in CallManager.shared.ringOnce() }
        }
        if CallPrefs.shared.on(.flash) {
            flashTimer = Timer.scheduledTimer(withTimeInterval: 0.45, repeats: true) { _ in
                Task { @MainActor in CallManager.shared.blink() }
            }
        }
    }

    private func ringOnce() {
        if phase != .incoming { return }
        let prefs = CallPrefs.shared
        let pick = min(max(prefs.value(.tone), 0), callTones.count - 1)
        let sound = SystemSoundID(callTones[pick].1)
        if sound != 0 {
            // AlertSound titresimle birlikte calar, SystemSound yalniz ses
            if prefs.on(.vibrate) { AudioServicesPlayAlertSound(sound) } else { AudioServicesPlaySystemSound(sound) }
        } else if prefs.on(.vibrate) {
            AudioServicesPlaySystemSound(kSystemSoundID_Vibrate)
        }
    }

    private func blink() {
        if flashTimer == nil { return }
        flashOn.toggle()
        torch(flashOn)
    }

    private func torch(_ on: Bool) {
        guard let device = AVCaptureDevice.default(for: .video), device.hasTorch else { return }
        if (try? device.lockForConfiguration()) != nil {
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
        }
    }

    private func stopRing() {
        ringTimer?.invalidate()
        ringTimer = nil
        if flashTimer != nil {
            flashTimer?.invalidate()
            flashTimer = nil
            flashOn = false
            torch(false)
        }
    }

    private func buzz() {
        if CallPrefs.shared.on(.buzz) { AudioServicesPlaySystemSound(kSystemSoundID_Vibrate) }
    }

    /// Sesli aramada telefon kulaktayken ekran kapansin.
    private func updateProximity() {
        let want = inCall && phase != .incoming && phase != .ended && !video && !camOn && !screenOn
            && route == "ear" && CallPrefs.shared.on(.proximity)
        UIDevice.current.isProximityMonitoringEnabled = want
    }

    // MARK: - Bitis
    private func finish(_ text: String) {
        if phase == .idle { return }
        serial += 1
        timeout?.cancel()
        stopRing()
        if phase == .active { buzz() }
        cleanup()
        status = text.isEmpty ? "Arama bitti" : text
        minimized = false
        phase = .ended
        let n = serial
        Task {
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            if serial == n && phase == .ended {
                status = ""
                phase = .idle
            }
        }
    }

    private func cleanup() {
        if screenOn {
            RPScreenRecorder.shared().stopCapture { _ in }
            screenOn = false
            screenCapturer = nil
        }
        stopCamera()
        for p in peers { removePeer(p.id) }
        audioTrack = nil
        videoTrackOut = nil
        videoSource = nil
        mediaReady = false
        joined = false
        earlyIce = [:]
        camOn = false
        UIApplication.shared.isIdleTimerDisabled = false
        UIDevice.current.isProximityMonitoringEnabled = false
    }

    private func reset() {
        serial += 1
        timeout?.cancel()
        micOn = !CallPrefs.shared.on(.micOff)
        screenOn = false
        camOn = false
        frontCamera = !CallPrefs.shared.on(.backCam)
        startedAt = nil
        status = ""
        mediaReady = false
        joined = false
        hadPeer = false
        group = false
        peers = []
        earlyIce = [:]
        minimized = false
    }

    func shutdown() {
        if inCall { hangUp() }
        stopRing()
    }
}
