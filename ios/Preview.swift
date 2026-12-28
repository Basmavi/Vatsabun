import SwiftUI
import UIKit
import QuickLook

// Android Viewer.kt karsiligi: dosyalar uygulamanin icinde acilir.
// iOS'ta Firefox motoru (GeckoView) yoktur; sayfalar dahil her sey Apple'in Quick Look'u ile gosterilir.

/// Quick Look'un tanimadigi kod dosyalari duz yazi olarak gosterilsin diye kopyasina .txt eklenir.
private func previewURL(_ url: URL) -> URL {
    let code = ["kt", "kts", "java", "py", "c", "h", "cpp", "go", "rs", "sh", "sql", "lua", "dart", "gradle",
                "yml", "yaml", "ini", "conf", "toml", "properties", "log", "md", "srt"]
    guard code.contains(url.pathExtension.lowercased()) else { return url }
    let copy = url.appendingPathExtension("txt")
    if let data = try? Data(contentsOf: url) {
        try? data.write(to: copy)
        return copy
    }
    return url
}

struct FilePreview: UIViewControllerRepresentable {
    var url: URL

    func makeCoordinator() -> Coordinator { Coordinator(previewURL(url)) }

    func makeUIViewController(context: Context) -> UINavigationController {
        let preview = QLPreviewController()
        preview.dataSource = context.coordinator
        return UINavigationController(rootViewController: preview)
    }

    func updateUIViewController(_ uiViewController: UINavigationController, context: Context) {}

    final class Coordinator: NSObject, QLPreviewControllerDataSource {
        let file: URL
        init(_ file: URL) { self.file = file }
        func numberOfPreviewItems(in controller: QLPreviewController) -> Int { 1 }
        func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem { file as NSURL }
    }
}
