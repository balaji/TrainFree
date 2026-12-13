import Foundation
import SharedUI

/// Security-scoped folder bookmark implementation of `MarkdownFolderProvider` for iOS.
final class IosMarkdownFolderProvider: NSObject, MarkdownFolderProvider {
    static let shared = IosMarkdownFolderProvider()

    private let bookmarkKey = "markdown_folder_bookmark"
    private let folderNameKey = "markdown_folder_name"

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
            defaults.set(folderName.isEmpty ? "Markdown" : folderName, forKey: folderNameKey)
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
        fileName: String,
        content: String
    ) async throws -> MarkdownWriteResult {
        guard let rootURL = resolveBookmarkURL(refreshIfStale: true) else {
            return MarkdownWriteFailure(kind: .permissionDenied)
        }

        let accessing = rootURL.startAccessingSecurityScopedResource()
        guard accessing else {
            return MarkdownWriteFailure(kind: .permissionDenied)
        }
        defer { rootURL.stopAccessingSecurityScopedResource() }

        do {
            let fileURL = rootURL.appendingPathComponent(fileName, isDirectory: false)
            try content.write(to: fileURL, atomically: true, encoding: .utf8)
            return MarkdownWriteSuccess(syncedAtMillis: Int64(Date().timeIntervalSince1970 * 1000.0))
        } catch let error as NSError {
            if error.domain == NSCocoaErrorDomain &&
                (error.code == NSFileWriteNoPermissionError || error.code == NSFileReadNoPermissionError) {
                return MarkdownWriteFailure(kind: .permissionDenied)
            }
            return MarkdownWriteFailure(kind: .ioError)
        } catch {
            return MarkdownWriteFailure(kind: .ioError)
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
