import SwiftUI

struct VoicesView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore
    @State private var selectedTab: VoiceTab = .regular

    private enum VoiceTab: String, CaseIterable, Identifiable {
        case regular
        case fajr
        case dua

        var id: String { rawValue }

        var title: String {
            switch self {
            case .regular: return "Regular Adhan"
            case .fajr: return "Fajr Adhan"
            case .dua: return "After-Adhan Dua"
            }
        }
    }

    private var filteredVoices: [VoiceCatalogItem] {
        store.voices.filter { $0.kind == selectedTab.rawValue }
    }

    private var selectedVoiceId: String {
        switch selectedTab {
        case .regular: return store.settings.regularVoiceId
        case .fajr: return store.settings.fajrVoiceId
        case .dua: return store.settings.duaVoiceId
        }
    }

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                header
                segmentedBar
                playbackCard
                voicesList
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
                Text("Adhan Voices")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("Choose reciters for regular, Fajr, and after-adhan dua")
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
            }
            Spacer()
        }
    }

    private var segmentedBar: some View {
        HStack(spacing: 4) {
            ForEach(VoiceTab.allCases) { tab in
                let isSelected = selectedTab == tab
                Button {
                    withAnimation(.snappy(duration: 0.2)) {
                        selectedTab = tab
                    }
                } label: {
                    Text(tab.title)
                        .font(.caption.weight(isSelected ? .semibold : .medium))
                        .foregroundStyle(isSelected ? palette.accent : palette.ink2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(isSelected ? palette.accentSoft : Color.clear)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(isSelected ? palette.accent.opacity(0.6) : Color.clear, lineWidth: 0.75)
                        )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(palette.surface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .stroke(palette.border, lineWidth: 0.75)
        )
    }

    private var playbackCard: some View {
        NidaCard(padding: 16, cornerRadius: 16) {
            VStack(spacing: 14) {
                NidaSectionHeader(title: "Playback")

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("Adhan Volume")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Spacer()
                        Text("\(store.settings.volume)%")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(palette.accent)
                    }
                    Slider(
                        value: Binding(
                            get: { Double(store.settings.volume) },
                            set: { value in
                                store.updateSettings { $0.volume = Int(value.rounded()) }
                            }
                        ),
                        in: 0...100,
                        step: 1
                    )
                    .tint(palette.accent)
                }

                Divider().overlay(palette.border)

                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Fade-in duration")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Text("Gradually raise volume over \(store.settings.fadeInSeconds)s")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }
                    Spacer()
                    Stepper(
                        value: Binding(
                            get: { store.settings.fadeInSeconds },
                            set: { value in
                                store.updateSettings { $0.fadeInSeconds = min(max(value, 0), 10) }
                            }
                        ),
                        in: 0...10
                    ) {
                        Text("\(store.settings.fadeInSeconds)s")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(palette.ink)
                    }
                    .fixedSize()
                }

                Divider().overlay(palette.border)

                Toggle(isOn: Binding(
                    get: { store.settings.playDuaAfterDefault },
                    set: { enabled in
                        store.updateSettings {
                            $0.playDuaAfterDefault = enabled
                            for prayer in PrayerId.obligatory {
                                $0.rules[prayer, default: PrayerNotificationRule()].playDuaAfter = enabled
                            }
                        }
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Play Dua after Adhan")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.ink)
                        Text("Follow the adhan with the after-adhan supplication")
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                    }
                }
                .tint(palette.accent)
            }
        }
    }

    private var voicesList: some View {
        VStack(spacing: 10) {
            NidaSectionHeader(title: selectedTab.title, trailing: "\(filteredVoices.count) voices")
                .padding(.horizontal, 4)

            ForEach(filteredVoices) { voice in
                voiceRow(voice)
            }
        }
    }

    private func voiceRow(_ voice: VoiceCatalogItem) -> some View {
        let isSelected = voice.id == selectedVoiceId
        let isPlaying = store.playback.isPlaying && store.playback.voiceId == voice.id
        let isDownloading = store.downloadingVoiceId == voice.id

        return HStack(spacing: 12) {
            Button {
                if voice.isAvailable {
                    selectVoice(voice)
                } else {
                    store.downloadVoice(voice)
                }
            } label: {
                HStack(spacing: 12) {
                    ZStack {
                        Circle()
                            .stroke(isSelected ? palette.accent : palette.fieldBorder, lineWidth: isSelected ? 2 : 1.5)
                            .frame(width: 22, height: 22)
                        if isSelected {
                            Circle()
                                .fill(palette.accent)
                                .frame(width: 11, height: 11)
                        }
                    }

                    VStack(alignment: .leading, spacing: 4) {
                        Text(voice.name)
                            .font(.subheadline.weight(isSelected ? .semibold : .medium))
                            .foregroundStyle(palette.ink)
                            .multilineTextAlignment(.leading)

                        HStack(spacing: 6) {
                            Text(voice.origin)
                                .font(.caption)
                                .foregroundStyle(palette.ink2)

                            let sizeLabel = NidaFormat.sizeKb(voice.sizeKb)
                            if !sizeLabel.isEmpty {
                                Text("·")
                                    .foregroundStyle(palette.ink3)
                                Text(sizeLabel)
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(palette.ink3)
                            }

                            if voice.isAvailable {
                                Text("Offline")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(palette.onTime)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Capsule().fill(palette.onTime.opacity(0.14)))
                            }
                        }
                    }

                    Spacer(minLength: 4)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            HStack(spacing: 8) {
                if voice.isAvailable {
                    Button {
                        store.previewVoice(voice)
                    } label: {
                        Image(systemName: isPlaying ? "stop.fill" : "play.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(isPlaying ? palette.onAccent : palette.accent)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(isPlaying ? palette.accent : palette.accentSoft))
                            .overlay(Circle().stroke(palette.accent.opacity(0.6), lineWidth: 0.75))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(isPlaying ? "Stop preview" : "Preview \(voice.name)")

                    if voice.downloaded && !voice.bundled {
                        Button {
                            store.deleteVoice(voice)
                        } label: {
                            Image(systemName: "trash")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(palette.missed)
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(palette.surfaceRaised))
                                .overlay(Circle().stroke(palette.border, lineWidth: 0.75))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Delete \(voice.name)")
                    }
                } else if isDownloading {
                    ProgressView()
                        .tint(palette.accent)
                        .frame(width: 34, height: 34)
                } else {
                    Button {
                        store.downloadVoice(voice)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "arrow.down.circle")
                                .font(.caption.weight(.semibold))
                            Text("Download")
                                .font(.caption.weight(.medium))
                        }
                        .foregroundStyle(palette.ink)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(palette.surfaceRaised))
                        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(isSelected ? palette.accentSoft : palette.surface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(isSelected ? palette.accent.opacity(0.7) : palette.border, lineWidth: 0.75)
        )
    }

    private func selectVoice(_ voice: VoiceCatalogItem) {
        store.updateSettings {
            switch selectedTab {
            case .regular:
                $0.regularVoiceId = voice.id
            case .fajr:
                $0.fajrVoiceId = voice.id
            case .dua:
                $0.duaVoiceId = voice.id
            }
        }
    }
}
