import SwiftUI

struct TodayView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore
    @State private var showQibla = false

    private var prayedCount: Int {
        PrayerId.obligatory.reduce(0) { count, prayerId in
            let mark = store.mark(dateIso: store.todayIso, prayer: prayerId)
            return count + (mark == .onTime || mark == .late ? 1 : 0)
        }
    }

    private var windowProgress: (startLabel: String, endLabel: String, ratio: Double)? {
        guard let next = store.schedule.nextPrayer else { return nil }
        let endDate = next.date
        let nowDate = endDate.addingTimeInterval(-TimeInterval(max(store.schedule.secondsToNext, 0)))
        let prayers = store.schedule.prayers
        let isNextToday = next.dateIso == store.schedule.dateIso

        let startDate: Date
        let startLabel: String

        if !isNextToday {
            if let isha = prayers.first(where: { $0.id == .isha }), isha.date <= nowDate, isha.date < endDate {
                startDate = isha.date
                startLabel = "\(isha.name) \(isha.formattedTime)"
            } else if let prevDate = store.schedule.previousPrayerDate, prevDate < endDate {
                startDate = prevDate
                startLabel = "Previous"
            } else {
                let offsetSec = next.minutesFromMidnight.isFinite ? next.minutesFromMidnight * 60 : 0
                startDate = endDate.addingTimeInterval(-offsetSec)
                startLabel = "Midnight"
            }
        } else if let previous = prayers.last(where: { $0.date <= nowDate && $0.date < endDate }) {
            startDate = previous.date
            startLabel = "\(previous.name) \(previous.formattedTime)"
        } else {
            let offsetSec = next.minutesFromMidnight.isFinite ? next.minutesFromMidnight * 60 : 0
            startDate = endDate.addingTimeInterval(-offsetSec)
            startLabel = "Midnight"
        }

        let span = endDate.timeIntervalSince(startDate)
        guard span.isFinite, span > 0 else { return nil }
        let ratio = min(1, max(0, nowDate.timeIntervalSince(startDate) / span))
        return (startLabel, "\(next.name) \(next.formattedTime)", ratio)
    }

    private var daylightLabel: String? {
        let curve = store.schedule.solarCurve
        guard curve.count >= 2 else { return nil }
        let sorted = curve.sorted { $0.minutes < $1.minutes }
        var total = 0.0
        for index in 1..<sorted.count {
            let prev = sorted[index - 1]
            let curr = sorted[index]
            guard prev.altitudeDeg.isFinite, curr.altitudeDeg.isFinite else { return nil }
            let dt = Double(curr.minutes - prev.minutes)
            if dt <= 0 { continue }
            if prev.altitudeDeg >= 0 && curr.altitudeDeg >= 0 {
                total += dt
            } else if prev.altitudeDeg < 0 && curr.altitudeDeg > 0 {
                total += dt * (curr.altitudeDeg / (curr.altitudeDeg - prev.altitudeDeg))
            } else if prev.altitudeDeg > 0 && curr.altitudeDeg < 0 {
                total += dt * (prev.altitudeDeg / (prev.altitudeDeg - curr.altitudeDeg))
            }
        }
        guard total.isFinite else { return nil }
        let rounded = Int(total.rounded())
        guard rounded > 0, rounded <= 1440 else { return nil }
        return String(format: "%dh %02dm daylight", rounded / 60, rounded % 60)
    }

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                topBar
                heroCard
                prayerListCard
                solarCard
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
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(palette.border, lineWidth: 0.75)
                )
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("Nida")
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                    if store.settings.showArabicNames {
                        Text("نداء")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(palette.accent)
                    }
                }
                Text("\(store.settings.location.city) · \(store.schedule.hijriLabel)")
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            Button {
                let nextMode: ThemeMode = palette.isDark ? .light : .dark
                store.updateSettings { $0.theme = nextMode }
            } label: {
                Image(systemName: palette.isDark ? "sun.max" : "moon")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(palette.ink)
                    .frame(width: 38, height: 38)
                    .background(Circle().fill(palette.surface))
                    .overlay(Circle().stroke(palette.border, lineWidth: 0.75))
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(palette.isDark ? "Switch to light theme" : "Switch to dark theme")

            Button {
                showQibla = true
            } label: {
                let degrees = store.schedule.qiblaDegrees.isFinite ? Int(store.schedule.qiblaDegrees.rounded()) : 0
                HStack(spacing: 5) {
                    Image(systemName: "location.north.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.accent)
                    Text("\(degrees)° \(store.schedule.qiblaCompass)")
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(palette.ink)
                }
                .padding(.horizontal, 11)
                .frame(height: 38)
                .background(Capsule().fill(palette.surface))
                .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Open Qibla compass")
        }
    }

    private var heroCard: some View {
        let hasSchedule = !store.schedule.prayers.isEmpty
        return NidaCard(padding: 20, cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center) {
                    HStack(spacing: 7) {
                        if store.schedule.nextPrayer != nil {
                            Circle()
                                .fill(palette.accent)
                                .frame(width: 7, height: 7)
                        }
                        Text(
                            store.schedule.nextPrayer != nil
                                ? "Next prayer"
                                : (hasSchedule ? "Today is complete" : "Schedule unavailable")
                        )
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.ink2)
                    }
                    Spacer()
                    if let next = store.schedule.nextPrayer {
                        HStack(spacing: 6) {
                            if next.isMuted {
                                Image(systemName: "bell.slash.fill")
                                    .font(.caption2)
                                    .foregroundStyle(palette.missed)
                            }
                            Text(next.formattedTime)
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(palette.ink)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(palette.bg))
                        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                    }
                }

                if let next = store.schedule.nextPrayer {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text(next.name)
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(palette.ink)
                        if store.settings.showArabicNames {
                            Text(next.arabicName)
                                .font(.title3.weight(.medium))
                                .foregroundStyle(palette.ink2)
                        }
                    }

                    OdometerClock(seconds: store.schedule.secondsToNext, fontSize: 44)
                } else {
                    Text(hasSchedule ? "No more prayers today" : "No schedule available")
                        .font(.title3.weight(.medium))
                        .foregroundStyle(palette.ink2)
                }

                if let progress = windowProgress {
                    let progressPct = Int((progress.ratio * 100).rounded())
                    VStack(spacing: 6) {
                        GeometryReader { geo in
                            let ratio = CGFloat(progress.ratio)
                            let minFill = min(CGFloat(8), geo.size.width)
                            let fillWidth = min(geo.size.width, max(minFill, geo.size.width * ratio))
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(palette.border.opacity(0.7))
                                Capsule()
                                    .fill(
                                        LinearGradient(
                                            colors: [palette.accent.opacity(0.55), palette.accent],
                                            startPoint: .leading,
                                            endPoint: .trailing
                                        )
                                    )
                                    .frame(width: fillWidth)
                            }
                        }
                        .frame(height: 5)

                        HStack(spacing: 8) {
                            Text(progress.startLabel)
                                .foregroundStyle(palette.ink3)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                            Spacer()
                            Text("\(progressPct)%")
                                .foregroundStyle(palette.ink2)
                                .lineLimit(1)
                            Spacer()
                            Text(progress.endLabel)
                                .foregroundStyle(palette.ink3)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                        .font(.system(size: 11, weight: .medium))
                        .monospacedDigit()
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(
                        "Time elapsed toward next prayer, \(progressPct) percent, from \(progress.startLabel) to \(progress.endLabel)"
                    )
                }

                Divider()
                    .overlay(palette.border)

                HStack(spacing: 8) {
                    if let next = store.schedule.nextPrayer {
                        heroActionButton(
                            title: next.isMuted ? "Unmute" : "Mute next",
                            systemImage: next.isMuted ? "bell" : "bell.slash",
                            active: next.isMuted
                        ) {
                            store.toggleMuteNextPrayer()
                        }

                        heroActionButton(
                            title: "Snooze 10m",
                            systemImage: "clock.arrow.circlepath",
                            active: false
                        ) {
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
        VStack(spacing: 8) {
            HStack(alignment: .center) {
                Text("Today's prayers")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.ink2)
                Spacer()
                Text("\(prayedCount) / 5 prayed")
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(prayedCount == 5 ? palette.onTime : palette.ink2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(
                        Capsule().fill(prayedCount == 5 ? palette.onTime.opacity(0.14) : palette.surface)
                    )
                    .overlay(
                        Capsule().stroke(
                            prayedCount == 5 ? palette.onTime.opacity(0.4) : palette.border,
                            lineWidth: 0.75
                        )
                    )
            }
            .padding(.horizontal, 4)

            NidaCard(padding: 8, cornerRadius: 20) {
                VStack(spacing: 4) {
                    ForEach(store.schedule.prayers) { entry in
                        prayerRow(entry)
                    }
                }
            }
        }
    }

    private var solarCard: some View {
        NidaCard(padding: 16, cornerRadius: 20) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .center) {
                    Text("Sun path")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                    Spacer()
                    if let daylightLabel {
                        Text(daylightLabel)
                            .font(.caption.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(palette.ink2)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 3)
                            .background(Capsule().fill(palette.bg))
                            .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                    }
                }

                SolarArcView(
                    points: store.schedule.solarCurve,
                    nowMinutes: store.schedule.nowMinutes,
                    height: 82
                )
            }
        }
    }

    private func prayerRow(_ entry: PrayerEntry) -> some View {
        HStack(spacing: 10) {
            if entry.id.isObligatory {
                PrayerCheckCircle(
                    mark: store.mark(dateIso: store.todayIso, prayer: entry.id),
                    prayerName: entry.name,
                    size: 26
                ) {
                    store.cyclePrayerMark(dateIso: store.todayIso, prayer: entry.id)
                }
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
            } else {
                Image(systemName: "sunrise")
                    .font(.subheadline)
                    .foregroundStyle(palette.ink3)
                    .frame(width: 44, height: 44)
                    .accessibilityHidden(true)
            }

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(entry.name)
                        .font(.body.weight(entry.isNext ? .semibold : .medium))
                        .foregroundStyle(rowTitleColor(entry))
                    if entry.isNext {
                        Text("Next")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(palette.accent)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(palette.accent.opacity(0.16)))
                    }
                }
                if store.settings.showArabicNames {
                    Text(entry.arabicName)
                        .font(.caption)
                        .foregroundStyle(entry.isNext ? palette.ink2 : palette.ink3)
                }
            }

            Spacer()

            Text(entry.formattedTime)
                .font(.body.weight(entry.isNext ? .semibold : .medium))
                .monospacedDigit()
                .strikethrough(!entry.isPast && entry.isMuted)
                .foregroundStyle(
                    entry.isPast
                        ? palette.ink2
                        : (entry.isMuted ? palette.ink3 : (entry.isNext ? palette.accent : palette.ink))
                )

            if entry.id.isObligatory && !entry.isPast {
                Button {
                    store.toggleMute(prayer: entry.id)
                } label: {
                    Image(systemName: entry.isMuted ? "bell.slash.fill" : "bell")
                        .font(.subheadline)
                        .foregroundStyle(entry.isMuted ? palette.missed : palette.ink3)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(entry.isMuted ? "Unmute \(entry.name)" : "Mute \(entry.name)")
            } else {
                Color.clear
                    .frame(width: 44, height: 44)
            }
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 2)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(entry.isNext ? palette.accentSoft : Color.clear)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .stroke(entry.isNext ? palette.accent.opacity(0.45) : Color.clear, lineWidth: 0.75)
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
            .frame(minHeight: 40)
            .padding(.horizontal, 8)
            .background(
                Capsule(style: .continuous)
                    .fill(active ? palette.accentSoft : palette.bg)
            )
            .overlay(
                Capsule(style: .continuous)
                    .stroke(active ? palette.accent.opacity(0.65) : palette.border, lineWidth: 0.75)
            )
            .contentShape(Capsule())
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
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Dismiss")
        }
        .padding(.leading, 14)
        .padding(.trailing, 6)
        .padding(.vertical, 6)
        .background(Capsule().fill(palette.surfaceRaised))
        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
    }
}
