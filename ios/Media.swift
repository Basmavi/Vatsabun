import SwiftUI
import UIKit
import AVFoundation
import AVKit
import PhotosUI
import UniformTypeIdentifiers
import CoreLocation
import ImageIO
import CoreImage.CIFilterBuiltins

struct Picked {
    let name: String
    let mime: String
    let data: Data
}

func stamp() -> String { String(Int(Date().timeIntervalSince1970)) }

extension UIImage {
    func scaled(_ maxSide: CGFloat) -> UIImage {
        let big = max(size.width, size.height)
        if big <= maxSide { return self }
        let ratio = maxSide / big
        let target = CGSize(width: size.width * ratio, height: size.height * ratio)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in
            draw(in: CGRect(origin: .zero, size: target))
        }
    }

    func squareJPEG(_ side: CGFloat) -> Data? {
        let short = min(size.width, size.height)
        if short <= 0 { return nil }
        let ratio = side / short
        let target = CGSize(width: side, height: side)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let img = UIGraphicsImageRenderer(size: target, format: format).image { _ in
            let w = size.width * ratio
            let h = size.height * ratio
            draw(in: CGRect(x: (side - w) / 2, y: (side - h) / 2, width: w, height: h))
        }
        return img.jpegData(compressionQuality: 0.82)
    }
}

func exportMp4(_ url: URL) async -> URL? {
    let asset = AVURLAsset(url: url)
    guard let session = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetMediumQuality) else { return nil }
    let out = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
    session.outputURL = out
    session.outputFileType = .mp4
    await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in
        session.exportAsynchronously { c.resume() }
    }
    return session.status == .completed ? out : nil
}

// MARK: - Galeri (foto/video)
struct PhotoPicker: UIViewControllerRepresentable {
    var videos: Bool
    var videoOnly = false
    var done: (Picked?) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration()
        config.selectionLimit = 1
        config.filter = videoOnly ? PHPickerFilter.videos : (videos ? PHPickerFilter.any(of: [.images, .videos]) : PHPickerFilter.images)
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let done: (Picked?) -> Void
        init(done: @escaping (Picked?) -> Void) { self.done = done }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            guard let provider = results.first?.itemProvider else {
                done(nil)
                return
            }
            let done = self.done
            if provider.hasItemConformingToTypeIdentifier(UTType.movie.identifier) {
                provider.loadFileRepresentation(forTypeIdentifier: UTType.movie.identifier) { url, _ in
                    var picked: Picked? = nil
                    if let u = url, let data = try? Data(contentsOf: u) {
                        let ext = u.pathExtension.lowercased()
                        let mime = ext == "mp4" ? "video/mp4" : "video/quicktime"
                        picked = Picked(name: "video_" + stamp() + "." + ext, mime: mime, data: data)
                    }
                    let result = picked
                    DispatchQueue.main.async { done(result) }
                }
            } else if provider.hasItemConformingToTypeIdentifier(UTType.gif.identifier) {
                provider.loadDataRepresentation(forTypeIdentifier: UTType.gif.identifier) { data, _ in
                    let result = data.map { Picked(name: "gif_" + stamp() + ".gif", mime: "image/gif", data: $0) }
                    DispatchQueue.main.async { done(result) }
                }
            } else {
                provider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, _ in
                    var picked: Picked? = nil
                    if let d = data, let jpeg = UIImage(data: d)?.scaled(2048).jpegData(compressionQuality: 0.85) {
                        picked = Picked(name: "foto_" + stamp() + ".jpg", mime: "image/jpeg", data: jpeg)
                    }
                    let result = picked
                    DispatchQueue.main.async { done(result) }
                }
            }
        }
    }
}

// MARK: - Kamera (foto, video, goruntulu mesaj)
struct CameraPicker: UIViewControllerRepresentable {
    enum Mode { case photo, video, note }
    var mode: Mode
    var done: (URL?, UIImage?) -> Void

    static var available: Bool { UIImagePickerController.isSourceTypeAvailable(.camera) }

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.delegate = context.coordinator
        if CameraPicker.available {
            picker.sourceType = .camera
            if mode != .photo {
                picker.mediaTypes = [UTType.movie.identifier]
                picker.cameraCaptureMode = .video
                picker.videoMaximumDuration = mode == .note ? 60 : 180
                picker.videoQuality = .typeMedium
            }
            if mode == .note && UIImagePickerController.isCameraDeviceAvailable(.front) {
                picker.cameraDevice = .front
            }
        }
        return picker
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let done: (URL?, UIImage?) -> Void
        init(done: @escaping (URL?, UIImage?) -> Void) { self.done = done }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            done(info[.mediaURL] as? URL, info[.originalImage] as? UIImage)
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { done(nil, nil) }
    }
}

// MARK: - Belge secici
struct DocumentPicker: UIViewControllerRepresentable {
    var types: [UTType] = [UTType.item]
    var done: (Picked?) -> Void

    init(types: [UTType] = [UTType.item], done: @escaping (Picked?) -> Void) {
        self.types = types
        self.done = done
    }

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: types, asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let done: (Picked?) -> Void
        init(done: @escaping (Picked?) -> Void) { self.done = done }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            guard let url = urls.first, let data = try? Data(contentsOf: url) else {
                done(nil)
                return
            }
            let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
            done(Picked(name: url.lastPathComponent, mime: mime, data: data))
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { done(nil) }
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    var url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

// MARK: - Ses kaydi ve oynatma
final class Recorder: ObservableObject {
    @Published var recording = false
    @Published var seconds = 0
    @Published var denied = false
    private var recorder: AVAudioRecorder? = nil
    private var timer: Timer? = nil
    private let url = FileManager.default.temporaryDirectory.appendingPathComponent("ses.m4a")

    func start() {
        AVAudioSession.sharedInstance().requestRecordPermission { ok in
            DispatchQueue.main.async {
                if ok { self.begin() } else { self.denied = true }
            }
        }
    }

    private func begin() {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
            try session.setActive(true)
            let settings: [String: Any] = [
                AVFormatIDKey: Int(kAudioFormatMPEG4AAC), AVSampleRateKey: 44100,
                AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 64000,
            ]
            let r = try AVAudioRecorder(url: url, settings: settings)
            if !r.record() { denied = true; return }
            recorder = r
            seconds = 0
            recording = true
            timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
                self.seconds += 1
                if self.seconds >= 300 { self.recorder?.pause() }
            }
        } catch {
            denied = true
        }
    }

    func stop() -> (Data, Int)? {
        timer?.invalidate()
        timer = nil
        recorder?.stop()
        recorder = nil
        recording = false
        let length = max(1, min(seconds, 300))
        guard let data = try? Data(contentsOf: url), data.count > 0 else { return nil }
        try? FileManager.default.removeItem(at: url)
        return (data, length)
    }
}

final class Player: NSObject, ObservableObject, AVAudioPlayerDelegate {
    static let shared = Player()
    @Published var current: URL? = nil
    private var player: AVAudioPlayer? = nil

    func toggle(_ url: URL) {
        if current == url {
            stop()
            return
        }
        stop()
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)
        guard let p = try? AVAudioPlayer(contentsOf: url) else { return }
        p.delegate = self
        p.play()
        player = p
        current = url
    }

    func stop() {
        player?.stop()
        player = nil
        current = nil
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        DispatchQueue.main.async { self.current = nil }
    }
}

// MARK: - Konum
final class Locator: NSObject, CLLocationManagerDelegate {
    static let shared = Locator()
    private let manager = CLLocationManager()
    private var last: CLLocation? = nil

    override init() {
        super.init()
        manager.delegate = self
    }

    @MainActor
    func current() async -> (Double, Double)? {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        last = nil
        manager.startUpdatingLocation()
        defer { manager.stopUpdatingLocation() }
        for _ in 0..<100 {
            if let l = last { return (l.coordinate.latitude, l.coordinate.longitude) }
            try? await Task.sleep(nanoseconds: 200_000_000)
        }
        return nil
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        last = locations.last
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse { manager.startUpdatingLocation() }
    }
}

// MARK: - Hareketli GIF
func animatedImage(_ data: Data) -> UIImage? {
    guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
    let count = CGImageSourceGetCount(source)
    if count <= 1 { return UIImage(data: data) }
    var frames: [UIImage] = []
    var total = 0.0
    for i in 0..<min(count, 120) {
        guard let cg = CGImageSourceCreateImageAtIndex(source, i, nil) else { continue }
        frames.append(UIImage(cgImage: cg))
        var delay = 0.1
        if let props = CGImageSourceCopyPropertiesAtIndex(source, i, nil) as? [CFString: Any],
           let gif = props[kCGImagePropertyGIFDictionary] as? [CFString: Any],
           let d = gif[kCGImagePropertyGIFDelayTime] as? Double, d > 0.01 {
            delay = d
        }
        total += delay
    }
    return UIImage.animatedImage(with: frames, duration: total)
}

struct AnimatedImageView: UIViewRepresentable {
    var image: UIImage

    func makeUIView(context: Context) -> UIImageView {
        let view = UIImageView()
        view.contentMode = .scaleAspectFit
        view.clipsToBounds = true
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        view.setContentHuggingPriority(.defaultLow, for: .horizontal)
        view.setContentHuggingPriority(.defaultLow, for: .vertical)
        return view
    }

    func updateUIView(_ uiView: UIImageView, context: Context) {
        if uiView.image !== image { uiView.image = image }
    }
}

// MARK: - KLIPY GIF arama
struct GifItem: Identifiable {
    let preview: String
    let full: String
    var id: String { full }
}

enum Gifs {
    static var enabled: Bool { !klipyKey.isEmpty }

    private static func url(_ file: JSON, _ sizes: [String]) -> String? {
        for s in sizes {
            if let u = file.obj(s)?.obj("gif")?.optStr("url"), u.hasPrefix("https://") { return u }
        }
        return nil
    }

    static func search(_ q: String) async throws -> [GifItem] {
        let key = klipyKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let query = q.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        var last = "GIF yüklenemedi."
        for host in ["api.klipy.com", "api.klipy.co"] {
            let base = "https://" + host + "/api/v1/" + key + "/gifs/"
            let tail = q.isEmpty ? "trending?" : "search?q=" + query + "&"
            guard let u = URL(string: base + tail + "page=1&per_page=24&customer_id=vatsabun") else { continue }
            do {
                let (data, _) = try await URLSession.shared.data(from: u)
                let j = (try? JSONSerialization.jsonObject(with: data)) as? JSON ?? [:]
                let items: [JSON] = j.obj("data")?.list("data") ?? j.list("data")
                var out: [GifItem] = []
                for o in items {
                    guard let file = o.obj("file") ?? o.obj("files"),
                          let p = url(file, ["sm", "xs", "md", "hd"]),
                          let f = url(file, ["md", "sm", "hd", "xs"]) else { continue }
                    out.append(GifItem(preview: p, full: f))
                }
                if !out.isEmpty { return out }
                last = "GIF bulunamadı."
            } catch {
                last = "GIF servisine bağlanılamadı."
            }
        }
        throw Failure(message: last)
    }
}

// MARK: - QR
func qrImage(_ text: String) -> UIImage {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(text.utf8)
    guard let out = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
          let cg = CIContext().createCGImage(out, from: out.extent) else { return UIImage() }
    return UIImage(cgImage: cg)
}

struct QRScanner: UIViewControllerRepresentable {
    var found: (String) -> Void
    func makeUIViewController(context: Context) -> ScannerController {
        let c = ScannerController()
        c.found = found
        return c
    }
    func updateUIViewController(_ uiViewController: ScannerController, context: Context) {}
}

final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var found: ((String) -> Void)? = nil
    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer? = nil
    private var finished = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        if !session.canAddOutput(output) { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
        output.metadataObjectTypes = [.qr]
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        view.layer.addSublayer(layer)
        preview = layer
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { s.startRunning() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        session.stopRunning()
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        if finished { return }
        if let code = metadataObjects.first as? AVMetadataMachineReadableCodeObject, let s = code.stringValue {
            finished = true
            found?(s)
        }
    }
}

// MARK: - Resim onbellegi ve avatar
enum ImageCache {
    static let shared = NSCache<NSString, UIImage>()

    static func load(_ path: String) async -> UIImage? {
        if let hit = shared.object(forKey: path as NSString) { return hit }
        guard let data = try? await Net.data(path), let img = UIImage(data: data) else { return nil }
        shared.setObject(img, forKey: path as NSString)
        return img
    }
}


