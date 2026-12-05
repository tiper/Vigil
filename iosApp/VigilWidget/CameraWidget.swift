import SwiftUI
import WidgetKit

@main
struct CameraWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "CameraWidget", intent: CameraWidgetIntent.self, provider: CameraTimeline()) {
            CameraWidgetView(entry: $0)
        }
        .configurationDisplayName("Camera")
        .description("The latest picture from a camera. Tap to open it.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
        .contentMarginsDisabled()
    }
}

struct CameraEntry: TimelineEntry {
    enum Content {
        /// The app lock is on.
        case locked
        case noCameras
        case noneChosen
        case camera(id: String, name: String, picture: UIImage?, takenAt: Date?)
    }

    let date: Date
    let content: Content
}

struct CameraTimeline: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> CameraEntry {
        CameraEntry(date: .now, content: .noneChosen)
    }

    func snapshot(for configuration: CameraWidgetIntent, in context: Context) async -> CameraEntry {
        entry(for: configuration)
    }

    /// Vigil reloads the widgets whenever it leaves new pictures. Reading again now and then covers
    /// the times it couldn't say so.
    func timeline(for configuration: CameraWidgetIntent, in context: Context) async -> Timeline<CameraEntry> {
        Timeline(entries: [entry(for: configuration)], policy: .after(.now.addingTimeInterval(15 * 60)))
    }

    private func entry(for configuration: CameraWidgetIntent) -> CameraEntry {
        guard let cameras = WidgetStore.contents().cameras else { return CameraEntry(date: .now, content: .locked) }
        let content: CameraEntry.Content
        // The name comes from what Vigil left, so a renamed camera shows its new name.
        if let camera = cameras.first(where: { $0.id == configuration.camera?.id }) {
            let file = WidgetStore.picture(of: camera.id)
            let takenAt = file.flatMap { try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate }
            content = .camera(id: camera.id, name: camera.name, picture: file.flatMap { UIImage(contentsOfFile: $0.path) }, takenAt: takenAt)
        } else {
            content = cameras.isEmpty ? .noCameras : .noneChosen
        }
        return CameraEntry(date: .now, content: content)
    }
}

struct CameraWidgetView: View {
    let entry: CameraEntry

    var body: some View {
        switch entry.content {
        case .locked: message("lock.fill", "Open Vigil")
        case .noCameras: message("video.fill", "Add a camera in Vigil")
        case .noneChosen: message("video.fill", "Choose a camera")
        case let .camera(id, name, picture, takenAt):
            VStack(alignment: .leading, spacing: 2) {
                Spacer(minLength: 0)
                Text(name).font(.caption.weight(.semibold)).lineLimit(1)
                if let takenAt { Text(takenAt, style: .time).font(.caption2) }
            }
            .foregroundStyle(.white)
            .shadow(color: .black, radius: 3)
            .padding(12)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            .containerBackground(for: .widget) {
                if let picture {
                    // Left out wherever iOS hides private things, like a locked phone.
                    Image(uiImage: picture).resizable().scaledToFill().privacySensitive()
                } else {
                    ZStack {
                        Color.black
                        Image(systemName: "video.fill").font(.title).foregroundStyle(.white.opacity(0.4))
                    }
                }
            }
            .widgetURL(cameraURL(id))
        }
    }

    private func message(_ symbol: String, _ text: LocalizedStringKey) -> some View {
        VStack(spacing: 8) {
            Image(systemName: symbol).font(.title2)
            Text(text).font(.footnote).multilineTextAlignment(.center)
        }
        .foregroundStyle(.white)
        .padding(12)
        .containerBackground(.black, for: .widget)
    }

    /// `vigil://camera/<id>`, which the app opens full screen.
    private func cameraURL(_ id: String) -> URL? {
        var url = URLComponents()
        url.scheme = "vigil"
        url.host = "camera"
        url.path = "/\(id)"
        return url.url
    }
}
