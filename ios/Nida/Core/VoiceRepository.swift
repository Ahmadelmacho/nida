import Foundation

enum VoiceError: LocalizedError {
    case unknownVoice
    case notDownloadable
    case downloadFailed

    var errorDescription: String? {
        switch self {
        case .unknownVoice: return "This voice is not in the catalog."
        case .notDownloadable: return "This voice has no download link."
        case .downloadFailed: return "The download did not finish. Check the connection and try again."
        }
    }
}

final class VoiceRepository {
    static let defaultRegularVoice = "abdul_basit"
    static let defaultFajrVoice = "kuwait_fajr"
    static let defaultDuaVoice = "dua_after_adhan"

    private struct RawEntry: Decodable {
        let id: String
        let name: String
        let origin: String
        let kind: String
        let bundled: Bool
        let filename: String
        let url: String?
        let sizeKb: Int?

        enum CodingKeys: String, CodingKey {
            case id, name, origin, kind, bundled, filename, url
            case sizeKb = "size_kb"
        }
    }

    private static let minimumDownloadBytes = 10_000

    private let bundle: Bundle
    private let voicesDirectory: URL
    private let entries: [RawEntry]

    init(bundle: Bundle = .main, voicesDirectory: URL? = nil) {
        self.bundle = bundle
        let manager = FileManager.default
        let support = manager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? manager.temporaryDirectory
        self.voicesDirectory = voicesDirectory ?? support.appendingPathComponent("Voices", isDirectory: true)
        if let url = bundle.url(forResource: "voices", withExtension: "json"),
           let data = try? Data(contentsOf: url),
           let decoded = try? JSONDecoder().decode([RawEntry].self, from: data) {
            entries = decoded
        } else {
            entries = []
        }
    }

    func catalog() -> [VoiceCatalogItem] {
        entries.map { entry in
            let bundledURL = bundledAudioURL(filename: entry.filename)
            let downloadedURL = downloadedAudioURL(filename: entry.filename)
            return VoiceCatalogItem(
                id: entry.id,
                name: entry.name,
                origin: entry.origin,
                kind: entry.kind,
                bundled: bundledURL != nil,
                downloaded: downloadedURL != nil,
                custom: false,
                sizeKb: entry.sizeKb ?? 0,
                assetName: bundledURL == nil ? nil : entry.filename,
                localPath: (bundledURL ?? downloadedURL)?.path
            )
        }
    }

    func downloadedVoiceIds() -> Set<String> {
        Set(entries.filter { downloadedAudioURL(filename: $0.filename) != nil }.map(\.id))
    }

    func voiceName(for voiceId: String) -> String? {
        entries.first { $0.id == voiceId }?.name
    }

    func localURL(for voiceId: String) -> URL? {
        guard let entry = entries.first(where: { $0.id == voiceId }) else { return nil }
        return bundledAudioURL(filename: entry.filename) ?? downloadedAudioURL(filename: entry.filename)
    }

    func resolvedVoice(_ voiceId: String, fallback: String) -> (id: String, url: URL)? {
        if let url = localURL(for: voiceId) {
            return (voiceId, url)
        }
        if let url = localURL(for: fallback) {
            return (fallback, url)
        }
        return nil
    }

    func notificationSoundName(for voiceId: String) -> String? {
        let name = "\(voiceId)_notif"
        return bundle.url(forResource: name, withExtension: "caf") == nil ? nil : "\(name).caf"
    }

    @discardableResult
    func download(_ voiceId: String) async throws -> URL {
        guard let entry = entries.first(where: { $0.id == voiceId }) else { throw VoiceError.unknownVoice }
        if let existing = bundledAudioURL(filename: entry.filename) ?? downloadedAudioURL(filename: entry.filename) {
            return existing
        }
        guard let link = entry.url, let remote = URL(string: link), remote.scheme == "https" else {
            throw VoiceError.notDownloadable
        }
        let (temporary, response) = try await URLSession.shared.download(from: remote)
        let manager = FileManager.default
        let size = (try? manager.attributesOfItem(atPath: temporary.path)[.size] as? Int) ?? 0
        guard (response as? HTTPURLResponse)?.statusCode == 200,
              size >= Self.minimumDownloadBytes,
              Self.looksLikeMp3(at: temporary),
              let target = downloadTarget(filename: entry.filename) else {
            try? manager.removeItem(at: temporary)
            throw VoiceError.downloadFailed
        }
        try manager.createDirectory(at: voicesDirectory, withIntermediateDirectories: true)
        try? manager.removeItem(at: target)
        try manager.moveItem(at: temporary, to: target)
        return target
    }

    func delete(_ voiceId: String) throws {
        guard let entry = entries.first(where: { $0.id == voiceId }) else { throw VoiceError.unknownVoice }
        guard let target = downloadedAudioURL(filename: entry.filename) else { return }
        let values = try target.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true else { return }
        try FileManager.default.removeItem(at: target)
    }

    private func bundledAudioURL(filename: String) -> URL? {
        guard let safe = Self.safeMp3Filename(filename) else { return nil }
        let file = safe as NSString
        let name = file.deletingPathExtension
        let type = file.pathExtension
        return bundle.url(forResource: name, withExtension: type, subdirectory: "Audio")
            ?? bundle.url(forResource: name, withExtension: type)
    }

    private func downloadTarget(filename: String) -> URL? {
        guard let safe = Self.safeMp3Filename(filename) else { return nil }
        let root = voicesDirectory.standardizedFileURL
        let candidate = root.appendingPathComponent(safe, isDirectory: false).standardizedFileURL
        guard candidate.deletingLastPathComponent() == root else { return nil }
        return candidate
    }

    private func downloadedAudioURL(filename: String) -> URL? {
        guard let target = downloadTarget(filename: filename) else { return nil }
        return FileManager.default.fileExists(atPath: target.path) ? target : nil
    }

    private static func safeMp3Filename(_ filename: String) -> String? {
        guard !filename.isEmpty,
              !filename.contains("/"),
              !filename.contains("\\"),
              !filename.contains(".."),
              filename.lowercased().hasSuffix(".mp3") else {
            return nil
        }
        return filename
    }

    private static func looksLikeMp3(at url: URL) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return false }
        defer { try? handle.close() }
        guard let header = try? handle.read(upToCount: 4), header.count >= 3 else { return false }
        let bytes = Array(header)
        if bytes[0] == 0x49 && bytes[1] == 0x44 && bytes[2] == 0x33 {
            return true
        }
        return bytes[0] == 0xFF && (bytes[1] & 0xE0) == 0xE0
    }
}
