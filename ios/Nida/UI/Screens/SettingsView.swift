import SwiftUI
import UIKit
import UserNotifications

struct SettingsView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore

    @State private var searchQuery = ""
    @State private var searchResults: [CitySearchResult] = []
    @State private var isSearching = false
    @State private var searchTask: Task<Void, Never>?
    @State private var expandedPrayer: PrayerId?

    private let preReminderOptions = [0, 5, 10, 15, 20, 30]

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                header
                locationCard
                calculationCard
                notificationsCard
                perPrayerRulesCard
                appearanceCard
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .background(palette.bg.ignoresSafeArea())
    }

    private var header: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Settings")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("Location, calculation rules, notifications, and appearance")
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
            }
            Spacer()
        }
    }

    private var locationCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 14) {
                NidaSectionHeader(title: "Location", trailing: store.settings.location.timezone)

                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("\(store.settings.location.city), \(store.settings.location.country)")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(palette.ink)
                        Text(NidaFormat.coordinates(
                            latitude: store.settings.location.latitude,
                            longitude: store.settings.location.longitude
                        ))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(palette.ink2)
                    }
                    Spacer()

                    Button {
                        store.detectLocation()
                    } label: {
                        HStack(spacing: 6) {
                            if store.isLocating {
                                ProgressView()
                                    .scaleEffect(0.75)
                                    .tint(palette.onAccent)
                            } else {
                                Image(systemName: "location.fill")
                                    .font(.caption.weight(.semibold))
                            }
                            Text(store.isLocating ? "Locating" : "Detect GPS")
                                .font(.caption.weight(.semibold))
                        }
                        .foregroundStyle(palette.onAccent)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(palette.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(store.isLocating)
                }

                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.subheadline)
                        .foregroundStyle(palette.ink3)

                    TextField("Search city...", text: $searchQuery)
                        .font(.subheadline)
                        .foregroundStyle(palette.ink)
                        .textInputAutocapitalization(.words)
                        .autocorrectionDisabled()
                        .onChange(of: searchQuery) { _, newValue in
                            scheduleCitySearch(newValue)
                        }
                        .onSubmit {
                            scheduleCitySearch(searchQuery, immediate: true)
                        }

                    if isSearching {
                        ProgressView()
                            .scaleEffect(0.75)
                            .tint(palette.accent)
                    } else if !searchQuery.isEmpty {
                        Button {
                            searchQuery = ""
                            searchResults = []
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(palette.ink3)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(palette.surfaceRaised)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(palette.fieldBorder.opacity(0.6), lineWidth: 0.75)
                )

                if !searchResults.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(searchResults) { city in
                            Button {
                                store.selectCity(city)
                                searchQuery = ""
                                searchResults = []
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(city.name)
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(palette.ink)
                                        Text(city.subtitle)
                                            .font(.caption)
                                            .foregroundStyle(palette.ink2)
                                    }
                                    Spacer()
                                    Text(city.timezone)
                                        .font(.caption2)
                                        .foregroundStyle(palette.ink3)
                                }
                                .padding(.vertical, 9)
                                .padding(.horizontal, 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            if city.id != searchResults.last?.id {
                                Divider().overlay(palette.border)
                            }
                        }
                    }
                    .background(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .fill(palette.surfaceRaised)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .stroke(palette.border, lineWidth: 0.75)
                    )
                }
            }
        }
    }

    private var calculationCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 14) {
                NidaSectionHeader(title: "Calculation")

                HStack {
                    Text("Method")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    Spacer()
                    Menu {
                        ForEach(CalculationMethodId.allCases) { method in
                            Button {
                                store.updateSettings { $0.method = method }
                            } label: {
                                if store.settings.method == method {
                                    Label(method.label, systemImage: "checkmark")
                                } else {
                                    Text(method.label)
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(store.settings.method.label)
                                .font(.subheadline)
                                .foregroundStyle(palette.accent)
                                .lineLimit(1)
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption2)
                                .foregroundStyle(palette.ink3)
                        }
                    }
                }

                Divider().overlay(palette.border)

                HStack {
                    Text("Asr Madhab")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    Spacer()
                    HStack(spacing: 4) {
                        ForEach(MadhabId.allCases) { madhab in
                            let selected = store.settings.madhab == madhab
                            Button {
                                store.updateSettings { $0.madhab = madhab }
                            } label: {
                                Text(madhab.label)
                                    .font(.caption.weight(selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? palette.accent : palette.ink2)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(
                                        Capsule().fill(selected ? palette.accentSoft : palette.surfaceRaised)
                                    )
                                    .overlay(
                                        Capsule().stroke(selected ? palette.accent.opacity(0.6) : palette.border, lineWidth: 0.75)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Divider().overlay(palette.border)

                HStack {
                    Text("High Latitude Rule")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    Spacer()
                    Menu {
                        ForEach(HighLatitudeRuleId.allCases) { rule in
                            Button {
                                store.updateSettings { $0.highLatitudeRule = rule }
                            } label: {
                                if store.settings.highLatitudeRule == rule {
                                    Label(rule.label, systemImage: "checkmark")
                                } else {
                                    Text(rule.label)
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(store.settings.highLatitudeRule.label)
                                .font(.subheadline)
                                .foregroundStyle(palette.accent)
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption2)
                                .foregroundStyle(palette.ink3)
                        }
                    }
                }

                Divider().overlay(palette.border)

                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Hijri Date Offset")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Text("Adjust for local moon sighting")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }
                    Spacer()
                    Stepper(
                        value: Binding(
                            get: { store.settings.hijriOffsetDays },
                            set: { value in
                                store.updateSettings { $0.hijriOffsetDays = min(max(value, -2), 2) }
                            }
                        ),
                        in: -2...2
                    ) {
                        Text(signedDays(store.settings.hijriOffsetDays))
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(palette.ink)
                    }
                    .fixedSize()
                }
            }
        }
    }

    private var notificationsCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 14) {
                NidaSectionHeader(title: "Notifications & Adhan", trailing: permissionLabel)

                if store.notificationStatus == .notDetermined {
                    NidaPillButton(
                        title: "Enable Notifications",
                        systemImage: "bell.badge",
                        prominent: true
                    ) {
                        store.requestNotifications()
                    }
                } else if store.notificationStatus == .denied {
                    HStack {
                        Text("Notifications are turned off in iOS Settings.")
                            .font(.caption)
                            .foregroundStyle(palette.missed)
                        Spacer()
                        NidaPillButton(title: "Open Settings", systemImage: "gear") {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        }
                    }
                }

                Toggle(isOn: Binding(
                    get: { store.settings.notificationsOnly },
                    set: { value in
                        store.updateSettings { $0.notificationsOnly = value }
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("System notifications instead of adhan")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Text("Send quiet system alerts instead of playing adhan audio")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }
                }
                .tint(palette.accent)

                Divider().overlay(palette.border)

                HStack(spacing: 10) {
                    NidaPillButton(title: "Test Adhan", systemImage: "speaker.wave.2") {
                        store.testAdhan()
                    }
                    NidaPillButton(title: "Test Notification", systemImage: "bell.badge") {
                        store.testNotification()
                    }
                }
            }
        }
    }

    private var perPrayerRulesCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 12) {
                NidaSectionHeader(title: "Per-Prayer Rules", trailing: "Tap to configure")

                VStack(spacing: 8) {
                    ForEach(PrayerId.allCases) { prayer in
                        prayerRuleRow(prayer)
                    }
                }
            }
        }
    }

    private func prayerRuleRow(_ prayer: PrayerId) -> some View {
        let rule = store.settings.rules[prayer] ?? PrayerNotificationRule()
        let isExpanded = expandedPrayer == prayer

        return VStack(spacing: 10) {
            Button {
                withAnimation(.snappy(duration: 0.2)) {
                    expandedPrayer = isExpanded ? nil : prayer
                }
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(prayer.displayName)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.ink)
                        Text(ruleSummary(rule))
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(palette.ink2)
                    }
                    Spacer()
                    Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.ink3)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isExpanded {
                Divider().overlay(palette.border)

                HStack {
                    Text("Alert action")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(palette.ink2)
                    Spacer()
                    Menu {
                        ForEach(PrayerAlertAction.allCases) { action in
                            Button {
                                store.updateSettings {
                                    $0.rules[prayer, default: PrayerNotificationRule()].action = action
                                }
                            } label: {
                                if rule.action == action {
                                    Label(action.label, systemImage: "checkmark")
                                } else {
                                    Text(action.label)
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(rule.action.label)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(palette.accent)
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption2)
                                .foregroundStyle(palette.ink3)
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text("Early reminder")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(palette.ink2)
                    HStack(spacing: 6) {
                        ForEach(preReminderOptions, id: \.self) { minutes in
                            let active = rule.preReminderMinutes == minutes
                            Button {
                                store.updateSettings {
                                    $0.rules[prayer, default: PrayerNotificationRule()].preReminderMinutes = minutes
                                }
                            } label: {
                                Text(minutes == 0 ? "Off" : "\(minutes)m")
                                    .font(.caption2.weight(active ? .semibold : .medium))
                                    .monospacedDigit()
                                    .foregroundStyle(active ? palette.accent : palette.ink2)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                    .background(
                                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                                            .fill(active ? palette.accentSoft : palette.surface)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                                            .stroke(active ? palette.accent.opacity(0.6) : palette.border, lineWidth: 0.75)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                HStack {
                    Text("Minute offset")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(palette.ink2)
                    Spacer()
                    Stepper(
                        value: Binding(
                            get: { rule.offsetMinutes },
                            set: { value in
                                store.updateSettings {
                                    $0.rules[prayer, default: PrayerNotificationRule()].offsetMinutes = min(max(value, -15), 15)
                                }
                            }
                        ),
                        in: -15...15
                    ) {
                        Text(signedMinutes(rule.offsetMinutes))
                            .font(.caption.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(palette.ink)
                    }
                    .fixedSize()
                }
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.surfaceRaised.opacity(isExpanded ? 0.85 : 0.45))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(isExpanded ? palette.accent.opacity(0.5) : palette.border.opacity(0.75), lineWidth: 0.75)
        )
    }

    private var appearanceCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 14) {
                NidaSectionHeader(title: "Appearance & Time")

                VStack(alignment: .leading, spacing: 8) {
                    Text("Theme")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    HStack(spacing: 6) {
                        ForEach(ThemeMode.allCases) { mode in
                            let selected = store.settings.theme == mode
                            Button {
                                store.updateSettings { $0.theme = mode }
                            } label: {
                                Text(mode.label)
                                    .font(.caption.weight(selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? palette.accent : palette.ink2)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .fill(selected ? palette.accentSoft : palette.surfaceRaised)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .stroke(selected ? palette.accent.opacity(0.6) : palette.border, lineWidth: 0.75)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Divider().overlay(palette.border)

                VStack(alignment: .leading, spacing: 8) {
                    Text("Clock Format")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    HStack(spacing: 6) {
                        ForEach(TimeFormat.allCases) { format in
                            let selected = store.settings.timeFormat == format
                            Button {
                                store.updateSettings { $0.timeFormat = format }
                            } label: {
                                Text(format.label)
                                    .font(.caption.weight(selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? palette.accent : palette.ink2)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .fill(selected ? palette.accentSoft : palette.surfaceRaised)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .stroke(selected ? palette.accent.opacity(0.6) : palette.border, lineWidth: 0.75)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Divider().overlay(palette.border)

                Toggle(isOn: Binding(
                    get: { store.settings.showArabicNames },
                    set: { value in
                        store.updateSettings { $0.showArabicNames = value }
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Show Arabic prayer names")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Text("Display Arabic titles alongside English names")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }
                }
                .tint(palette.accent)
            }
        }
    }

    private var permissionLabel: String {
        switch store.notificationStatus {
        case .authorized: return "Enabled"
        case .provisional: return "Provisional"
        case .ephemeral: return "Temporary"
        case .denied: return "Denied"
        case .notDetermined: return "Not set"
        @unknown default: return "Unknown"
        }
    }

    private func ruleSummary(_ rule: PrayerNotificationRule) -> String {
        var parts = [rule.action.label]
        if rule.preReminderMinutes > 0 {
            parts.append("\(rule.preReminderMinutes)m before")
        }
        if rule.offsetMinutes != 0 {
            parts.append("\(signedMinutes(rule.offsetMinutes)) offset")
        }
        return parts.joined(separator: " · ")
    }

    private func signedDays(_ value: Int) -> String {
        if value > 0 { return "+\(value)d" }
        return "\(value)d"
    }

    private func signedMinutes(_ value: Int) -> String {
        if value > 0 { return "+\(value)m" }
        return "\(value)m"
    }

    private func scheduleCitySearch(_ raw: String, immediate: Bool = false) {
        searchTask?.cancel()
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 2 else {
            searchResults = []
            isSearching = false
            return
        }
        isSearching = true
        searchTask = Task {
            if !immediate {
                try? await Task.sleep(nanoseconds: 320_000_000)
            }
            guard !Task.isCancelled else { return }
            let found = await store.searchCities(query: trimmed)
            guard !Task.isCancelled else { return }
            searchResults = found
            isSearching = false
        }
    }
}
