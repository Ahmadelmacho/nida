import BackgroundTasks
import Combine
import SwiftUI
import UserNotifications

final class NidaNotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    private var onTap: (@MainActor @Sendable (String?, String?) -> Void)?
    private var pendingPayload: (String?, String?)?

    @MainActor
    func attach(handler: @escaping @MainActor @Sendable (String?, String?) -> Void) {
        onTap = handler
        if let pending = pendingPayload {
            pendingPayload = nil
            handler(pending.0, pending.1)
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .sound, .list]
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let info = response.notification.request.content.userInfo
        let prayerRaw = info[NotificationScheduler.prayerUserInfoKey] as? String
        let kindRaw = info[NotificationScheduler.kindUserInfoKey] as? String
        await MainActor.run {
            if let onTap {
                onTap(prayerRaw, kindRaw)
            } else {
                pendingPayload = (prayerRaw, kindRaw)
            }
        }
    }
}

private enum NidaTab: String, CaseIterable, Identifiable {
    case today
    case tracker
    case voices
    case calendar
    case settings

    var id: String { rawValue }

    var title: String {
        switch self {
        case .today: return "Today"
        case .tracker: return "Tracker"
        case .voices: return "Voices"
        case .calendar: return "Calendar"
        case .settings: return "Settings"
        }
    }

    var systemImage: String {
        switch self {
        case .today: return "sun.horizon"
        case .tracker: return "checkmark.circle"
        case .voices: return "waveform"
        case .calendar: return "calendar"
        case .settings: return "slider.horizontal.3"
        }
    }
}

@main
struct NidaApp: App {
    private static let refreshTaskId = "com.ahmadelmacho.nida.refresh"

    @StateObject private var store = NidaStore()
    @Environment(\.scenePhase) private var scenePhase
    private let notificationDelegate = NidaNotificationDelegate()

    init() {
        UNUserNotificationCenter.current().delegate = notificationDelegate
        Self.scheduleBackgroundRefresh()
    }

    var body: some Scene {
        WindowGroup {
            NidaRootView(store: store, notificationDelegate: notificationDelegate)
                .preferredColorScheme(store.settings.theme.preferredColorScheme)
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active {
                        store.handleAppBecameActive()
                    } else if phase == .background {
                        Self.scheduleBackgroundRefresh()
                    }
                }
        }
        .backgroundTask(.appRefresh(Self.refreshTaskId)) {
            await Self.refreshNotificationsInBackground()
        }
    }

    private static func scheduleBackgroundRefresh() {
        let request = BGAppRefreshTaskRequest(identifier: refreshTaskId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 12 * 3600)
        try? BGTaskScheduler.shared.submit(request)
    }

    private static func refreshNotificationsInBackground() async {
        scheduleBackgroundRefresh()
        let settings = SharedStore.shared.loadSettings()
        guard settings.onboarded else { return }
        let voices = VoiceRepository()
        let scheduler = NotificationScheduler()
        await scheduler.rescheduleAll(settings: settings, voiceRepository: voices, now: Date())
    }
}

private struct NidaRootView: View {
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject var store: NidaStore
    let notificationDelegate: NidaNotificationDelegate

    @State private var selectedTab: NidaTab = .today
    private let ticker = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    private var palette: NidaPalette {
        switch store.settings.theme {
        case .dark: return .dark
        case .light: return .light
        case .system: return colorScheme == .dark ? .dark : .light
        }
    }

    var body: some View {
        Group {
            if !store.settings.onboarded {
                OnboardingView(store: store)
            } else {
                mainShell
            }
        }
        .environment(\.nidaPalette, palette)
        .onAppear {
            notificationDelegate.attach { prayerRaw, kindRaw in
                store.handleNotificationTap(prayerRaw: prayerRaw, kindRaw: kindRaw)
            }
            store.handleAppBecameActive()
        }
        .onReceive(ticker) { _ in
            store.refreshNow()
        }
    }

    private var mainShell: some View {
        VStack(spacing: 0) {
            ZStack {
                switch selectedTab {
                case .today:
                    TodayView(store: store)
                case .tracker:
                    TrackerView(store: store)
                case .voices:
                    VoicesView(store: store)
                case .calendar:
                    CalendarView(store: store)
                case .settings:
                    SettingsView(store: store)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if store.playback.isPlaying {
                AudioNowPlayingBar(store: store)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            tabBar
        }
        .background(palette.bg.ignoresSafeArea())
        .animation(.snappy(duration: 0.25), value: store.playback.isPlaying)
    }

    private var tabBar: some View {
        HStack(spacing: 0) {
            ForEach(NidaTab.allCases) { tab in
                let active = selectedTab == tab
                Button {
                    selectedTab = tab
                } label: {
                    VStack(spacing: 4) {
                        Image(systemName: tab.systemImage)
                            .font(.system(size: 18, weight: active ? .semibold : .regular))
                            .symbolVariant(active ? .fill : .none)
                        Text(tab.title)
                            .font(.system(size: 10.5, weight: active ? .semibold : .medium))
                    }
                    .foregroundStyle(active ? palette.accent : palette.ink3)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 9)
                    .padding(.bottom, 6)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tab.title)
            }
        }
        .background(palette.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) {
            Rectangle()
                .fill(palette.border)
                .frame(height: 0.75)
        }
    }
}
