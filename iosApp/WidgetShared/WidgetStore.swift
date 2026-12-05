import AppIntents
import Foundation

/// What the app leaves for its widgets, in a folder both can reach: the cameras' names and the
/// latest picture of each camera on a widget. A widget can't reach a camera itself.
enum WidgetStore {
    static let directory = FileManager.default
        .containerURL(forSecurityApplicationGroupIdentifier: "group.io.github.tiper.vigil")?
        .appendingPathComponent("Widgets", isDirectory: true)

    struct Camera: Codable {
        let id: String
        let name: String
    }

    struct Contents: Codable {
        /// Missing while the app lock is on: the widgets then show nothing of the cameras.
        var cameras: [Camera]?
    }

    /// Before Vigil has left anything, there are no cameras to show.
    static func contents() -> Contents {
        guard let file = directory?.appendingPathComponent("cameras.json"), let data = try? Data(contentsOf: file) else { return Contents(cameras: []) }
        return (try? JSONDecoder().decode(Contents.self, from: data)) ?? Contents(cameras: [])
    }

    static func picture(of camera: String) -> URL? {
        directory?.appendingPathComponent("\(camera).jpg")
    }
}

/// The camera a widget shows, chosen by editing the widget.
@available(iOS 17.0, *)
struct CameraWidgetIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Camera"

    @Parameter(title: "Camera")
    var camera: CameraEntity?
}

@available(iOS 17.0, *)
struct CameraEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Camera"
    static let defaultQuery = CameraQuery()

    let id: String
    let name: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }
}

@available(iOS 17.0, *)
struct CameraQuery: EntityQuery {
    func entities(for identifiers: [String]) async throws -> [CameraEntity] {
        try await suggestedEntities().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [CameraEntity] {
        (WidgetStore.contents().cameras ?? []).map { CameraEntity(id: $0.id, name: $0.name) }
    }

    /// A new widget starts on the first camera.
    func defaultResult() async -> CameraEntity? {
        try? await suggestedEntities().first
    }
}
