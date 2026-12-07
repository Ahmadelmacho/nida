import SwiftUI
import UserNotifications

struct OnboardingView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore

    @State private var step = 0
    @State private var searchQuery = ""
    @State private var searchResults: [CitySearchResult] = []
    @State private var isSearching = false
    @State private var searchTask: Task<Void, Never>?

    private var offlineRegularVoices: [VoiceCatalogItem] {
        store.voices.filter { $0.kind == "regular" && $0.isAvailable }
    }

    var body: some View {
        VStack(spacing: 0) {
            brandHeader
                .padding(.horizontal, 20)
                .padding(.top, 16)
                .padding(.bottom, 12)

            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 20) {
                    if step == 0 {
                        stepLocation
                    } else if step == 1 {
                        stepCalculation
                    } else {
                        stepNotifications
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .padding(.bottom, 24)
            }

            bottomControls
                .padding(.horizontal, 20)
                .padding(.vertical, 16)
                .background(palette.surface.ignoresSafeArea(edges: .bottom))
                .overlay(alignment: .top) {
                    Rectangle()
                        .fill(palette.border)
                        .frame(height: 0.75)
                }
        }
        .background(palette.bg.ignoresSafeArea())
    }

    private var brandHeader: some View {
        HStack(spacing: 10) {
            Image("NidaLogo")
                .resizable()
                .scaledToFill()
                .frame(width: 34, height: 34)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .stroke(palette.border, lineWidth: 0.75)
                )

            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text("Nida")
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("نداء")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(palette.accent)
            }

            Spacer()

            HStack(spacing: 6) {
                ForEach(0..<3, id: \.self) { index in
                    Capsule()
                        .fill(index == step ? palette.accent : palette.border)
                        .frame(width: index == step ? 20 : 7, height: 7)
                        .animation(.snappy(duration: 0.25), value: step)
                }
            }
        }
    }

    private var stepLocation: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                Text("STEP 1 OF 3")
                    .font(.caption.weight(.semibold))
                    .tracking(1.1)
                    .foregroundStyle(palette.accent)
                Text("Set your location")
                    .font(.title.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("Nida calculates accurate prayer times and Qibla direction locally on your device. You can continue with the default city or search your own.")
                    .font(.subheadline)
                    .foregroundStyle(palette.ink2)
            }

            NidaCard(padding: 16, cornerRadius: 16, highlighted: true) {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Selected City")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(palette.accent)
                        Text("\(store.settings.location.city), \(store.settings.location.country)")
                            .font(.headline.weight(.semibold))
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
                    Image(systemName: "checkmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(palette.accent)
                }
            }

            Button {
                store.detectLocation()
            } label: {
                HStack(spacing: 8) {
                    if store.isLocating {
                        ProgressView()
                            .scaleEffect(0.8)
                            .tint(palette.ink)
                    } else {
                        Image(systemName: "location.fill")
                            .foregroundStyle(palette.accent)
                    }
                    Text(store.isLocating ? "Detecting GPS location..." : "Detect current location via GPS")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                    Spacer()
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(palette.surface))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.border, lineWidth: 0.75))
            }
            .buttonStyle(.plain)
            .disabled(store.isLocating)

            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(palette.ink3)
                    TextField("Search another city...", text: $searchQuery)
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
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.surface))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.fieldBorder.opacity(0.6), lineWidth: 0.75))

                if !searchResults.isEmpty {
                    NidaCard(padding: 6, cornerRadius: 14) {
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
                                    .padding(10)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                if city.id != searchResults.last?.id {
                                    Divider().overlay(palette.border)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private var stepCalculation: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                Text("STEP 2 OF 3")
                    .font(.caption.weight(.semibold))
                    .tracking(1.1)
                    .foregroundStyle(palette.accent)
                Text("Calculation & Adhan")
                    .font(.title.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("Pick your regional calculation method, Asr school, and preferred adhan voice.")
                    .font(.subheadline)
                    .foregroundStyle(palette.ink2)
            }

            NidaCard(padding: 16, cornerRadius: 16) {
                VStack(alignment: .leading, spacing: 14) {
                    NidaSectionHeader(title: "Calculation Method")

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
                        HStack {
                            Text(store.settings.method.label)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(palette.ink)
                            Spacer()
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption)
                                .foregroundStyle(palette.accent)
                        }
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(palette.surfaceRaised))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.border, lineWidth: 0.75))
                    }

                    NidaSectionHeader(title: "Asr Madhab")

                    HStack(spacing: 8) {
                        ForEach(MadhabId.allCases) { madhab in
                            let selected = store.settings.madhab == madhab
                            Button {
                                store.updateSettings { $0.madhab = madhab }
                            } label: {
                                Text(madhab.label)
                                    .font(.subheadline.weight(selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? palette.accent : palette.ink2)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .fill(selected ? palette.accentSoft : palette.surfaceRaised)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .stroke(selected ? palette.accent.opacity(0.65) : palette.border, lineWidth: 0.75)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            NidaCard(padding: 16, cornerRadius: 16) {
                VStack(alignment: .leading, spacing: 12) {
                    NidaSectionHeader(title: "Adhan Voice Preview")

                    ForEach(offlineRegularVoices) { voice in
                        let selected = store.settings.regularVoiceId == voice.id
                        let playing = store.playback.isPlaying && store.playback.voiceId == voice.id
                        HStack(spacing: 10) {
                            Button {
                                store.updateSettings { $0.regularVoiceId = voice.id }
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                                        .foregroundStyle(selected ? palette.accent : palette.fieldBorder)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(voice.name)
                                            .font(.subheadline.weight(selected ? .semibold : .medium))
                                            .foregroundStyle(palette.ink)
                                        Text(voice.origin)
                                            .font(.caption)
                                            .foregroundStyle(palette.ink2)
                                    }
                                    Spacer()
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            Button {
                                store.previewVoice(voice)
                            } label: {
                                Image(systemName: playing ? "stop.fill" : "play.fill")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(playing ? palette.onAccent : palette.accent)
                                    .frame(width: 32, height: 32)
                                    .background(Circle().fill(playing ? palette.accent : palette.accentSoft))
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(10)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(selected ? palette.accentSoft : palette.surfaceRaised.opacity(0.5))
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(selected ? palette.accent.opacity(0.65) : palette.border, lineWidth: 0.75)
                        )
                    }
                }
            }
        }
    }

    private var stepNotifications: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                Text("STEP 3 OF 3")
                    .font(.caption.weight(.semibold))
                    .tracking(1.1)
                    .foregroundStyle(palette.accent)
                Text("Prayer Notifications")
                    .font(.title.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("Choose how Nida notifies you when prayer time enters. You can adjust every prayer individually later.")
                    .font(.subheadline)
                    .foregroundStyle(palette.ink2)
            }

            VStack(spacing: 10) {
                modeChoiceCard(
                    title: "Adhan alerts",
                    subtitle: "Play your chosen adhan clip for prayer alerts and full adhan when opened",
                    icon: "speaker.wave.2.fill",
                    selected: !store.settings.notificationsOnly
                ) {
                    store.updateSettings { $0.notificationsOnly = false }
                }

                modeChoiceCard(
                    title: "System notifications only",
                    subtitle: "Send quiet system alerts instead of playing adhan audio",
                    icon: "bell.fill",
                    selected: store.settings.notificationsOnly
                ) {
                    store.updateSettings { $0.notificationsOnly = true }
                }
            }

            NidaCard(padding: 16, cornerRadius: 16) {
                HStack(spacing: 12) {
                    Image(systemName: store.notificationStatus == .authorized ? "checkmark.seal.fill" : "bell.badge")
                        .font(.title3)
                        .foregroundStyle(store.notificationStatus == .authorized ? palette.onTime : palette.accent)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(store.notificationStatus == .authorized ? "Notifications enabled" : "Allow prayer alerts")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.ink)
                        Text(store.notificationStatus == .authorized ? "Your upcoming prayers are scheduled." : "Grant permission so prayer reminders arrive on time.")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }

                    Spacer()

                    if store.notificationStatus != .authorized {
                        NidaPillButton(title: "Enable", prominent: true) {
                            store.requestNotifications()
                        }
                    }
                }
            }
        }
    }

    private func modeChoiceCard(
        title: String,
        subtitle: String,
        icon: String,
        selected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: icon)
                    .font(.headline)
                    .foregroundStyle(selected ? palette.accent : palette.ink2)
                    .frame(width: 28, height: 28)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(palette.ink2)
                        .multilineTextAlignment(.leading)
                }
                Spacer()
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selected ? palette.accent : palette.fieldBorder)
            }
            .padding(14)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(selected ? palette.accentSoft : palette.surface)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(selected ? palette.accent : palette.border, lineWidth: selected ? 1.0 : 0.75)
            )
        }
        .buttonStyle(.plain)
    }

    private var bottomControls: some View {
        HStack(spacing: 12) {
            if step > 0 {
                Button {
                    withAnimation(.snappy(duration: 0.2)) {
                        step -= 1
                    }
                } label: {
                    Text("Back")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 13)
                        .background(Capsule().fill(palette.surfaceRaised))
                        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                }
                .buttonStyle(.plain)
            }

            Button {
                store.stopAudio()
                if step < 2 {
                    withAnimation(.snappy(duration: 0.2)) {
                        step += 1
                    }
                } else {
                    store.completeOnboarding()
                }
            } label: {
                Text(step < 2 ? "Continue" : "Start using Nida")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.onAccent)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .background(Capsule().fill(palette.accent))
            }
            .buttonStyle(.plain)
        }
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
