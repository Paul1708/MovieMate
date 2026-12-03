import Foundation

private enum TestError: Error { case expectedFailure }

@main
struct OfflinePosterChecks {
    static func main() async throws {
        let first = URL(string: "https://example.com/first.jpg")!
        let second = URL(string: "https://example.com/second.jpg")!
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let png = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEklEQVR4nGP4z8DAAMIM/4EAAB/uBfsL2WiLAAAAAElFTkSuQmCC")!
        let initial = OfflinePosterStore(root: root, download: { _ in png })
        await initial.reconcile(active: ["film": first])
        let firstImage = await initial.prepare(movieID: "film", url: first)
        precondition(firstImage != nil, "A downloaded image should decode and be available.")
        let offline = OfflinePosterStore(root: root, download: { _ in throw TestError.expectedFailure })
        await offline.reconcile(active: ["film": first])
        let restored = await offline.cached(movieID: "film", url: first)
        precondition(restored?.isCurrent == true, "A fresh store should load the disk copy offline.")
        let readBack = await offline.prepare(movieID: "film", url: first)
        precondition(readBack == firstImage, "An existing copy does not require network.")

        await offline.reconcile(active: ["film": second])
        let update = await offline.prepare(movieID: "film", url: second)
        let fallback = await offline.cached(movieID: "film", url: second)
        precondition(update == nil && fallback?.isCurrent == false && fallback?.data == firstImage,
                     "A failed refresh should keep the last working cover for the same title.")
        let newer = OfflinePosterStore(root: root, download: { _ in png })
        await newer.reconcile(active: ["film": second])
        _ = await newer.prepare(movieID: "film", url: second)
        let found = await newer.cached(movieID: "film", url: second)
        precondition(found?.isCurrent == true, "A working replacement should become current.")
        await newer.reconcile(active: [:])
        let removed = await newer.cached(movieID: "film", url: second)
        precondition(removed == nil, "Deleted or customized titles should not retain an automatic copy.")

        let custom = "data:image/jpeg;base64,custom"
        let protected = OfflinePosterStore.afterMetadataFetch(current: custom, fetched: first.absoluteString)
        precondition(protected.source == custom && protected.alternative == first.absoluteString,
                     "Metadata lookup may offer the online poster but must keep a custom cover.")
        let remote = OfflinePosterStore.afterMetadataFetch(current: "", fetched: first.absoluteString)
        precondition(remote.source == first.absoluteString && remote.alternative == nil,
                     "Without a custom cover, keep the fetched remote URL.")
        let missing = OfflinePosterStore.afterMetadataFetch(current: custom, fetched: "")
        precondition(missing.source == custom && missing.alternative == nil,
                     "A result without cover art is not a replacement.")
        print("Offline poster persistence, failed refresh, cleanup and custom cover checks passed.")
    }
}
