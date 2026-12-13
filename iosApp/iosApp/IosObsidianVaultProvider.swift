import Foundation
import SharedUI

/// Security-scoped folder bookmark implementation of `ObsidianVaultProvider` for iOS.
final class IosObsidianVaultProvider: NSObject, ObsidianVaultProvider {
    static let shared = IosObsidianVaultProvider()

    private let bookmarkKey = "obsidian_vault_bookmark"
    private let folderNameKey = "obsidian_vault_folder_name"

    private override init() {
        super.init()
    }

    func savePickedFolder(url: URL) -> Bool {
        let accessing = url.startAccessingSecurityScopedResource()
        defer {
            if accessing {
                url.stopAccessingSecurityScopedResource()
            }
        }
        do {
            let bookmark = try url.bookmarkData(
                options: [],
                includingResourceValuesForKeys: nil,
                relativeTo: nil
            )
            let defaults = UserDefaults.standard
            defaults.set(bookmark, forKey: bookmarkKey)
            let folderName = url.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
            defaults.set(folderName.isEmpty ? "Obsidian" : folderName, forKey: folderNameKey)
            return true
        } catch {
            return false
        }
    }

    func isFolderConfigured() async throws -> KotlinBoolean {
        KotlinBoolean(bool: resolveBookmarkURL(refreshIfStale: false) != nil)
    }

    func configuredFolderName() async throws -> String? {
        guard resolveBookmarkURL(refreshIfStale: false) != nil else { return nil }
        return UserDefaults.standard.string(forKey: folderNameKey)
    }

    func clearFolder() async throws {
        let defaults = UserDefaults.standard
        defaults.removeObject(forKey: bookmarkKey)
        defaults.removeObject(forKey: folderNameKey)
    }

    func writeMarkdownFile(
        subfolderSegments: [String],
        fileName: String,
        content: String
    ) async throws -> ObsidianWriteResult {
        guard let rootURL = resolveBookmarkURL(refreshIfStale: true) else {
            return ObsidianWriteFailure(kind: .permissionDenied)
        }

        let accessing = rootURL.startAccessingSecurityScopedResource()
        guard accessing else {
            return ObsidianWriteFailure(kind: .permissionDenied)
        }
        defer { rootURL.stopAccessingSecurityScopedResource() }

        do {
            var targetDir = rootURL
            for segment in subfolderSegments {
                targetDir = targetDir.appendingPathComponent(segment, isDirectory: true)
            }
            try FileManager.default.createDirectory(
                at: targetDir,
                withIntermediateDirectories: true
            )
            let fileURL = targetDir.appendingPathComponent(fileName, isDirectory: false)
            try content.write(to: fileURL, atomically: true, encoding: .utf8)
            return ObsidianWriteSuccess(syncedAtMillis: Int64(Date().timeIntervalSince1970 * 1000.0))
        } catch let error as NSError {
            if error.domain == NSCocoaErrorDomain &&
                (error.code == NSFileWriteNoPermissionError || error.code == NSFileReadNoPermissionError) {
                return ObsidianWriteFailure(kind: .permissionDenied)
            }
            return ObsidianWriteFailure(kind: .ioError)
        } catch {
            return ObsidianWriteFailure(kind: .ioError)
        }
    }

    private func resolveBookmarkURL(refreshIfStale: Bool) -> URL? {
        guard let data = UserDefaults.standard.data(forKey: bookmarkKey) else {
            return nil
        }
        var isStale = false
        guard let url = try? URL(
            resolvingBookmarkData: data,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &isStale
        ) else {
            return nil
        }
        if isStale && refreshIfStale {
            let accessing = url.startAccessingSecurityScopedResource()
            defer {
                if accessing {
                    url.stopAccessingSecurityScopedResource()
                }
            }
            if let refreshed = try? url.bookmarkData(
                options: [],
                includingResourceValuesForKeys: nil,
                relativeTo: nil
            ) {
                UserDefaults.standard.set(refreshed, forKey: bookmarkKey)
            }
        }
        return url
    }
}
