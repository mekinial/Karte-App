import CryptoKit
import Foundation
import UIKit

/// The still maps of the meets' routes (RoutePreview), kept on this phone once drawn, as on Android
/// (RoutePictures.kt): the meet list then shows them the moment Karte opens.
///
/// They're in the app's private cache, which iOS clears when it runs out of space and never backs up.
/// Only the pictures of meets you can see now are kept (keepOnly).
actor RoutePictureFiles {
    static let shared = RoutePictureFiles()

    /// Map data changes slowly; a picture older than this is drawn again.
    private static let maxAge: TimeInterval = 30 * 24 * 60 * 60

    private let folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("route-pictures", isDirectory: true)

    /// A new build of Karte (its map may look different) draws the pictures again.
    private let build: String = {
        let made = Bundle.main.executableURL.flatMap { try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate }
        return "\(made?.timeIntervalSince1970 ?? 0)"
    }()

    /// The picture saved earlier, or nil when there's none.
    func saved(meetId: String, key: String, scale: CGFloat) -> UIImage? {
        let url = file(meetId, key)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        if Self.isOld(url) {
            try? FileManager.default.removeItem(at: url)
            return nil
        }
        guard let data = try? Data(contentsOf: url) else { return nil }
        return UIImage(data: data, scale: scale)
    }

    func keep(_ picture: UIImage, meetId: String, key: String) {
        guard let data = picture.jpegData(compressionQuality: 0.9) else { return }
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? data.write(to: file(meetId, key), options: .atomic)
    }

    /// Deletes the pictures of every other meet (ones that are over or cancelled, or from an account
    /// that's gone), and old ones, such as those an earlier version of Karte drew.
    func keepOnly(_ meetIds: [String]) {
        let kept = Set(meetIds.map { Self.short($0) })
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        for url in files {
            let meet = String(url.lastPathComponent.prefix(while: { $0 != "-" }))
            if !kept.contains(meet) || Self.isOld(url) { try? FileManager.default.removeItem(at: url) }
        }
    }

    private static func isOld(_ url: URL) -> Bool {
        let attributes = try? FileManager.default.attributesOfItem(atPath: url.path)
        guard let made = attributes?[.modificationDate] as? Date else { return false }
        return Date().timeIntervalSince(made) > maxAge
    }

    private func file(_ meetId: String, _ key: String) -> URL {
        let picture = Self.short(key + "|" + build)
        return folder.appendingPathComponent(Self.short(meetId) + "-" + picture + ".jpg")
    }

    private static func short(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).prefix(8).map { String(format: "%02x", $0) }.joined()
    }
}
