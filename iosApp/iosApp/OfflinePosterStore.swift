import CryptoKit
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Downloaded artwork is device-only. It never replaces a movie's poster URL or enters sync.
actor OfflinePosterStore {
    struct Copy: Sendable {
        let data: Data
        let isCurrent: Bool
    }

    static let shared = OfflinePosterStore()
    private static let maximumResponseBytes = 8 * 1024 * 1024
    private static let maximumPosterBytes = 512 * 1024
    private let capacity: Int
    private let root: URL?
    private let download: @Sendable (URL) async throws -> Data
    private var inFlight: [String: Task<Data?, Never>] = [:]
    private var activeSources: [String: URL]?
    private var storedBytes: Int?

    init(
        root: URL? = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first?.appendingPathComponent("DownloadedPosters", isDirectory: true),
        capacity: Int = 250 * 1024 * 1024,
        download: (@Sendable (URL) async throws -> Data)? = nil
    ) {
        self.root = root
        self.capacity = capacity
        self.download = download ?? { try await OfflinePosterStore.downloadImage($0) }
    }

    static func isCustomSource(_ source: String) -> Bool {
        let value = source.prefix(24).lowercased()
        return value.hasPrefix("data:image/") || value.hasPrefix("file://") || value.hasPrefix("content://")
    }

    static func afterMetadataFetch(current: String, fetched: String) -> (source: String, alternative: String?) {
        guard remoteURL(for: fetched) != nil else { return (current, nil) }
        return isCustomSource(current) ? (current, fetched) : (fetched, nil)
    }

    static func remoteURL(for source: String) -> URL? {
        guard source.prefix(8).lowercased() == "https://", source.utf8.count <= 4096,
              let url = URL(string: source), let host = url.host, !host.isEmpty,
              url.user == nil, url.password == nil else { return nil }
        return url
    }

    func cached(movieID: String, url: URL) -> Copy? {
        guard let folder = folder(for: movieID) else { return nil }
        let current = folder.appendingPathComponent(Self.hash(url.absoluteString)).appendingPathExtension("jpg")
        if let data = validData(at: current) { return Copy(data: data, isCurrent: true) }
        // Keep the last working image when the same title's remote URL has changed.
        let previous = files(in: folder).sorted { modificationDate($0) > modificationDate($1) }
        return previous.lazy.compactMap { self.validData(at: $0) }.first.map { Copy(data: $0, isCurrent: false) }
    }

    func prepare(movieID: String, url: URL) async -> Data? {
        if let cached = cached(movieID: movieID, url: url), cached.isCurrent { return cached.data }
        guard let folder = folder(for: movieID), let root,
              Self.remoteURL(for: url.absoluteString) != nil else { return nil }
        let key = movieID + "\n" + url.absoluteString
        if let existing = inFlight[key] { return await existing.value }
        let get = download
        let operation = Task<Data?, Never> {
            defer { self.inFlight[key] = nil }
            do {
                let source = try await get(url)
                guard let image = Self.compactJPEG(source) else { return nil }
                // A download that lost a race to an edit or delete must not recreate its copy.
                if let activeSources = self.activeSources, activeSources[movieID] != url { return nil }
                let previous = self.files(in: folder)
                let oldBytes = previous.reduce(0) { $0 + self.size($1) }
                let used = self.bytesInStore()
                if used - oldBytes + image.count <= self.capacity,
                   Self.makeFolder(folder, under: root) {
                    let destination = folder.appendingPathComponent(Self.hash(url.absoluteString)).appendingPathExtension("jpg")
                    let overwritten = self.size(destination)
                    try image.write(to: destination, options: .atomic)
                    var removed = 0
                    for old in previous where old != destination {
                        let oldSize = self.size(old)
                        if (try? FileManager.default.removeItem(at: old)) != nil { removed += oldSize }
                    }
                    self.storedBytes = max(0, used + image.count - removed - overwritten)
                }
                return image
            } catch {
                return nil
            }
        }
        inFlight[key] = operation
        return await operation.value
    }

    /// The registered set is replaced only after a successful library load.
    func reconcile(active: [String: URL]) {
        activeSources = active
        guard let root else { return }
        let keep = Set(active.keys.map(Self.hash))
        let folders = (try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: [.isDirectoryKey])) ?? []
        for folder in folders where !keep.contains(folder.lastPathComponent) {
            guard (try? folder.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true else { continue }
            if (try? FileManager.default.removeItem(at: folder)) != nil { storedBytes = nil }
        }
    }

    private func folder(for id: String) -> URL? {
        root?.appendingPathComponent(Self.hash(id), isDirectory: true)
    }

    private func files(in folder: URL) -> [URL] {
        ((try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? [])
            .filter { $0.pathExtension == "jpg" }
    }

    private func validData(at file: URL) -> Data? {
        let length = size(file)
        guard length > 0, length <= Self.maximumPosterBytes,
              let data = try? Data(contentsOf: file), CGImageSourceCreateWithData(data as CFData, nil) != nil else { return nil }
        return data
    }

    private func modificationDate(_ url: URL) -> Date {
        (try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
    }

    private func size(_ url: URL) -> Int {
        (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
    }

    private func bytesInStore() -> Int {
        if let storedBytes { return storedBytes }
        guard let root else { return 0 }
        let folders = (try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        let sum = folders.flatMap { files(in: $0) }.reduce(0) { $0 + size($1) }
        storedBytes = sum
        return sum
    }

    private static func makeFolder(_ folder: URL, under root: URL) -> Bool {
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var directory = root
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try directory.setResourceValues(values)
            return true
        } catch { return false }
    }

    private static func hash(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private static func downloadImage(_ url: URL) async throws -> Data {
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
        request.setValue("image/*", forHTTPHeaderField: "Accept")
        let (bytes, result) = try await URLSession.shared.bytes(for: request)
        guard let response = result as? HTTPURLResponse, (200...299).contains(response.statusCode),
              response.url?.scheme?.lowercased() == "https",
              response.expectedContentLength <= Int64(maximumResponseBytes) else {
            bytes.task.cancel()
            throw URLError(.badServerResponse)
        }
        var data = Data()
        var buffer: [UInt8] = []
        buffer.reserveCapacity(8192)
        for try await byte in bytes {
            guard data.count + buffer.count < maximumResponseBytes else {
                bytes.task.cancel()
                throw URLError(.dataLengthExceedsMaximum)
            }
            buffer.append(byte)
            if buffer.count == 8192 {
                data.append(contentsOf: buffer)
                buffer.removeAll(keepingCapacity: true)
            }
        }
        data.append(contentsOf: buffer)
        return data
    }

    private static func compactJPEG(_ bytes: Data) -> Data? {
        guard bytes.count <= maximumResponseBytes,
              let source = CGImageSourceCreateWithData(bytes as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 960
              ] as CFDictionary) else { return nil }
        for quality in [0.83, 0.67, 0.49] {
            let buffer = NSMutableData()
            guard let output = CGImageDestinationCreateWithData(buffer as CFMutableData, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
            CGImageDestinationAddImage(output, image, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
            if CGImageDestinationFinalize(output), buffer.length <= maximumPosterBytes {
                return buffer as Data
            }
        }
        return nil
    }
}
