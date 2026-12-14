import SwiftUI
import ComposeApp
// The Mulfet TV player (Kotlin, static framework) runs in a WKWebView; importing WebKit here links it.
import WebKit

private let mulfetWebKitLink: AnyClass = WKWebView.self

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(OrientationLockAppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
                .preferredColorScheme(.dark)
                .onOpenURL { url in
                    AppUrlBridgeKt.handleAppUrl(url: url.absoluteString)
                }
        }
    }
}
