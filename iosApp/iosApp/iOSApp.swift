import Combine
import Shared
import SwiftUI

@main
struct iOSApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @State private var statusBarHidden = false
    private let everyFewMinutes = Timer.publish(every: 300, on: .main, in: .common).autoconnect()

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                .statusBarHidden(statusBarHidden)
                .onAppear { MainViewControllerKt.observeStatusBar { statusBarHidden = $0.boolValue } }
                .onOpenURL(perform: WidgetUpdates.open)
                .onReceive(everyFewMinutes) { _ in WidgetUpdates.update() }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .background { WidgetUpdates.update() }
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
