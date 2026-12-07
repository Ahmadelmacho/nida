import SwiftUI

struct TodayView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore
    @State private var showQibla = false

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                topBar
                heroCard
                prayerListCard
                if let message = store.statusMessage, !message.isEmpty {
                    statusToast(message)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .background(palette.bg.ignoresSafeArea())
        .sheet(isPresented: $showQibla) {
            QiblaCompassSheet(store: store)
                .environment(\.nidaPalette, palette)
                .preferredColorScheme(store.settings.theme.preferredColorScheme)
        }
    }

    private var topBar: some View {
        HStack(spacing: 12) {
            Image("NidaLogo")
                .resizable()
                .scaledToFill()
                .frame(width: 36, height: 36)
                .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .stroke(palette.border, lineWidth: 0.75)
                )

            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("Nida")
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                    Text("نداء")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.accent)
                }
                Text("\(store.settings.location.city) · \(store.schedule.hijriLabel)")
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            Button {
                store.toggleTheme()
            } label: {
                Image(systemName: palette.isDark ? "sun.max" : "moon")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(palette.ink)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(palette.surface))
                    .overlay(Circle().stroke(palette.border, lineWidth: 0.75))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Toggle theme")

            Button {
                showQibla = true
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: "location.north.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.accent)
                    Text("\(Int(store.schedule.qiblaDegrees.rounded()))° \(store.schedule.qiblaCompass)")
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(palette.ink)
                }
                .padding(.horizontal, 10)
                .frame(height: 34)
                .background(Capsule().fill(palette.surface))
                .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Open Qibla compass")
        }
    }

    private var heroCard: some View {
        NidaCard(padding: 18, cornerRadius: 20) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center) {
                    Text("NEXT PRAYER")
                        .font(.caption.weight(.semibold))
                        .tracking(1.1)
                        .foregroundStyle(palette.accent)
                    Spacer()
                    if let next = store.schedule.nextPrayer {
                        HStack(spacing: 6) {
                            if next.isMuted {
                                Image(systemName: "bell.slash.fill")
                                    .font(.caption2)
                                    .foregroundStyle(palette.ink3)
                            }
                            Text(next.formattedTime)
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(palette.ink)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(palette.surfaceRaised))
                        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                    }
                }

                if let next = store.schedule.nextPrayer {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text(next.name)
                            .font(.system(size: 30, weight: .semibold))
                            .foregroundStyle(palette.ink)
                        if store.settings.showArabicNames {
                            Text(next.arabicName)
                                .font(.title3.weight(.medium))
                                .foregroundStyle(palette.ink2)
                        }
                    }

                    OdometerClock(seconds: store.schedule.secondsToNext, fontSize: 44)
                } else {
                    Text("No schedule available")
                        .font(.title3.weight(.medium))
                        .foregroundStyle(palette.ink2)
                }

                SolarArcView(
                    points: store.schedule.solarCurve,
                    nowMinutes: store.schedule.nowMinutes,
                    height: 74
                )

                HStack(spacing: 8) {
                    let isNextMuted = store.schedule.nextPrayer?.isMuted ?? false
                    heroActionButton(
                        title: isNextMuted ? "Unmute" : "Mute next",
                        systemImage: isNextMuted ? "bell" : "bell.slash",
                        active: isNextMuted
                    ) {
                        store.toggleMuteNextPrayer()
                    }

                    heroActionButton(
                        title: "Snooze 10m",
                        systemImage: "clock.arrow.circlepath",
                        active: false
                    ) {
                        if let next = store.schedule.nextPrayer {
                            store.snooze(prayer: next.id, minutes: 10)
                            store.statusMessage = "\(next.name) reminder set for 10 min."
                        }
                    }

                    heroActionButton(
                        title: "Test adhan",
                        systemImage: "speaker.wave.2",
                        active: false
                    ) {
                        store.testAdhan()
                    }
                }
            }
        }
    }

    private var prayerListCard: some View {
        NidaCard(padding: 14, cornerRadius: 18) {
            VStack(spacing: 10) {
                NidaSectionHeader(
                    title: "Today's Schedule",
                    trailing: store.schedule.gregorianLabel
                )
                .padding(.horizontal, 4)

                VStack(spacing: 6) {
                    ForEach(store.schedule.prayers) { entry in
                        prayerRow(entry)
                    }
                }
            }
        }
    }

    private func prayerRow(_ entry: PrayerEntry) -> some View {
        HStack(spacing: 12) {
            if entry.id.isObligatory {
                PrayerCheckCircle(
                    mark: store.mark(dateIso: store.todayIso, prayer: entry.id),
                    prayerName: entry.name,
                    size: 26
                ) {
                    store.cyclePrayerMark(dateIso: store.todayIso, prayer: entry.id)
                }
            } else {
                Image(systemName: "sunrise")
                    .font(.subheadline)
                    .foregroundStyle(palette.ink3)
                    .frame(width: 26, height: 26)
            }

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(entry.name)
                        .font(.body.weight(entry.isNext ? .semibold : .medium))
                        .foregroundStyle(rowTitleColor(entry))
                    if entry.isNext {
                        Text("NEXT")
                            .font(.system(size: 10, weight: .bold))
                            .tracking(0.8)
                            .foregroundStyle(palette.accent)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(palette.accent.opacity(0.16)))
                    }
                }
                if store.settings.showArabicNames {
                    Text(entry.arabicName)
                        .font(.caption)
                        .foregroundStyle(palette.ink3)
                }
            }

            Spacer()

            Text(entry.formattedTime)
                .font(.body.weight(entry.isNext ? .semibold : .medium))
                .monospacedDigit()
                .foregroundStyle(entry.isNext ? palette.accent : (entry.isPast ? palette.ink2 : palette.ink))

            if entry.id.isObligatory {
                Button {
                    store.toggleMute(prayer: entry.id)
                } label: {
                    Image(systemName: entry.isMuted ? "bell.slash.fill" : "bell")
                        .font(.subheadline)
                        .foregroundStyle(entry.isMuted ? palette.missed : palette.ink3)
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(entry.isMuted ? "Unmute \(entry.name)" : "Mute \(entry.name)")
            } else {
                Color.clear
                    .frame(width: 30, height: 30)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(entry.isNext ? palette.accentSoft : Color.clear)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(entry.isNext ? palette.accent.opacity(0.75) : Color.clear, lineWidth: 0.75)
        )
    }

    private func heroActionButton(
        title: String,
        systemImage: String,
        active: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: systemImage)
                    .font(.caption2.weight(.semibold))
                Text(title)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            .foregroundStyle(active ? palette.accent : palette.ink)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 8)
            .padding(.vertical, 9)
            .background(
                Capsule(style: .continuous)
                    .fill(active ? palette.accentSoft : palette.surfaceRaised)
            )
            .overlay(
                Capsule(style: .continuous)
                    .stroke(active ? palette.accent.opacity(0.65) : palette.border, lineWidth: 0.75)
            )
        }
        .buttonStyle(.plain)
    }

    private func rowTitleColor(_ entry: PrayerEntry) -> Color {
        if entry.isNext { return palette.ink }
        if entry.isPast { return palette.ink2 }
        return palette.ink
    }

    private func statusToast(_ message: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "info.circle.fill")
                .foregroundStyle(palette.accent)
            Text(message)
                .font(.footnote)
                .foregroundStyle(palette.ink)
                .lineLimit(2)
            Spacer()
            Button {
                store.statusMessage = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.ink3)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Capsule().fill(palette.surfaceRaised))
        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
    }
}
