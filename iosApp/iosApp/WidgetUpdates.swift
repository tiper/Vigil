import Shared
import UIKit
import WidgetKit

/// Gives the home-screen widgets what they show: see `WidgetStore`.
enum WidgetUpdates {
    /// Takes a new picture of every camera on a widget. Worth calling when Vigil leaves the
    /// screen, which is when the widgets are looked at, and now and then for as long as it runs.
    static func update() {
        guard #available(iOS 17.0, *), let directory = WidgetStore.directory else { return }
        // Cameras take a few seconds to answer, more than iOS gives an app that just left the screen.
        var task = UIBackgroundTaskIdentifier.invalid
        let finish = {
            UIApplication.shared.endBackgroundTask(task)
            task = .invalid
        }
        task = UIApplication.shared.beginBackgroundTask(expirationHandler: finish)
        WidgetCenter.shared.getCurrentConfigurations { widgets in
            let shown = ((try? widgets.get()) ?? []).compactMap { $0.widgetConfigurationIntent(of: CameraWidgetIntent.self)?.camera?.id }
            DispatchQueue.main.async {
                WidgetsKt.updateWidgets(directory: directory.path, shown: shown) { _ in
                    WidgetCenter.shared.reloadAllTimelines()
                    finish()
                }
            }
        }
    }

    /// Opens the camera of a tapped widget: `vigil://camera/<id>`.
    static func open(_ url: URL) {
        if url.scheme == "vigil", url.host == "camera" { WidgetsKt.openCamera(id: url.lastPathComponent) }
    }
}
