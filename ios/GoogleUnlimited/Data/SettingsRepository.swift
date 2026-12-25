import Foundation

final class SettingsRepository {
    static let shared = SettingsRepository()
    private let key = "gu_app_settings_v1"

    func load() -> AppSettings {
        guard let data = UserDefaults.standard.data(forKey: key),
              let decoded = try? JSONDecoder().decode(AppSettings.self, from: data) else {
            return AppSettings()
        }
        return decoded
    }

    func save(_ settings: AppSettings) {
        if let data = try? JSONEncoder().encode(settings) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    func addAlbum(_ settings: AppSettings, album: SelectedAlbum) -> AppSettings? {
        if settings.selectedAlbums.contains(where: { $0.localIdentifier == album.localIdentifier }) {
            return nil
        }
        var copy = settings
        copy.selectedAlbums.append(album)
        save(copy)
        return copy
    }

    func removeAlbum(_ settings: AppSettings, localIdentifier: String) -> AppSettings {
        var copy = settings
        copy.selectedAlbums.removeAll { $0.localIdentifier == localIdentifier }
        save(copy)
        return copy
    }
}
