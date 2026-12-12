import SwiftUI
import FirebaseCore
import FirebaseCrashlytics

@main
struct iOSApp: App {
    init() {
        // Reports FireLens's own usage and crashes to the firelens-cb786 Firebase project via the
        // official Analytics and Crashlytics SDKs, so FireLens can chart real data about itself.
        // Skipped when GoogleService-Info.plist is absent, e.g. in a fresh checkout.
        if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
            FirebaseApp.configure()
        }
        #if DEBUG
        // Debug builds only: `-FireLensTestCrash <kind>` generates real Crashlytics test data to verify
        // the pipeline (Crashes and Releases screens). Every kind records a non-fatal error; the crash
        // kinds then crash a few seconds later, and Crashlytics uploads the report on the next launch.
        // Never compiled into release builds.
        let args = ProcessInfo.processInfo.arguments
        if let i = args.firstIndex(of: "-FireLensTestCrash") {
            let kind = i + 1 < args.count ? args[i + 1] : "fatal"
            Crashlytics.crashlytics().setCustomValue(kind, forKey: "test_crash_kind")
            Crashlytics.crashlytics().record(error: NSError(
                domain: "app.firelens.test",
                code: 1001,
                userInfo: [NSLocalizedDescriptionKey: "FireLens test non-fatal error (\(kind))"]
            ))
            if kind != "nonfatal" {
                DispatchQueue.main.asyncAfter(deadline: .now() + 5) { Self.testCrash(kind) }
            }
        }
        #endif
    }

    #if DEBUG
    private static func testCrash(_ kind: String) {
        switch kind {
        case "index":
            let versions = ["0.1.0"]
            _ = versions[Int(Date().timeIntervalSince1970) % 7 + 1]
        case "unwrap":
            let missing: String? = ProcessInfo.processInfo.environment["FIRELENS_MISSING_VALUE"]
            _ = missing!.count
        default:
            fatalError("FireLens test crash (debug build, -FireLensTestCrash)")
        }
    }
    #endif

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
