import SwiftUI
import WidgetKit

struct DailyScheduleWidget: Widget {
    let kind = "NidaDailyScheduleWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: NidaTimelineProvider()) { entry in
            DailyScheduleWidgetView(entry: entry)
        }
        .configurationDisplayName("Daily Schedule")
        .description("Today's complete prayer timetable with the next prayer highlighted.")
        .supportedFamilies([.systemMedium, .systemLarge])
        .contentMarginsDisabled()
    }
}

private struct DailyScheduleWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: NidaTimelineEntry

    private var snapshot: WidgetSnapshot { entry.snapshot }
    private var timerRange: ClosedRange<Date>? {
        WidgetHelpers.timerRange(
            previous: snapshot.previousPrayerDate,
            next: snapshot.nextPrayerDate,
            now: entry.date
        )
    }

    private var obligatoryPrayers: [PrayerEntry] {
        snapshot.schedule.prayers.filter { $0.id.isObligatory }
    }

    var body: some View {
        Group {
            if family == .systemLarge {
                largeView
            } else {
                mediumView
            }
        }
        .padding(14)
        .containerBackground(WidgetPalette.bg, for: .widget)
    }

    private var topHeader: some View {
        HStack(spacing: 8) {
            Image("NidaLogo")
                .resizable()
                .scaledToFill()
                .frame(width: 20, height: 20)
                .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))

            VStack(alignment: .leading, spacing: 1) {
                Text(snapshot.city)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(WidgetPalette.ink)
                    .lineLimit(1)
                Text(snapshot.schedule.hijriLabel)
                    .font(.system(size: 10))
                    .foregroundStyle(WidgetPalette.ink2)
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            if let next = snapshot.nextPrayer {
                HStack(spacing: 4) {
                    Text(next.name)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(WidgetPalette.accent)
                    if let range = timerRange {
                        Text(timerInterval: range, countsDown: true)
                            .font(.caption2.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(WidgetPalette.ink)
                    } else {
                        Text(WidgetHelpers.shortCountdown(snapshot.schedule.secondsToNext))
                            .font(.caption2.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(WidgetPalette.ink)
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(Capsule().fill(WidgetPalette.accentSoft))
                .overlay(Capsule().stroke(WidgetPalette.accent.opacity(0.6), lineWidth: 0.75))
            }
        }
    }

    private var mediumView: some View {
        VStack(spacing: 12) {
            topHeader

            HStack(spacing: 6) {
                ForEach(obligatoryPrayers) { prayer in
                    VStack(spacing: 6) {
                        Circle()
                            .fill(prayer.isNext ? WidgetPalette.accent : (prayer.isPast ? WidgetPalette.ink3 : WidgetPalette.border))
                            .frame(width: 5, height: 5)

                        Text(prayer.name)
                            .font(.system(size: 11, weight: prayer.isNext ? .bold : .medium))
                            .foregroundStyle(prayer.isNext ? WidgetPalette.accent : (prayer.isPast ? WidgetPalette.ink2 : WidgetPalette.ink))
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)

                        if snapshot.showArabicNames {
                            Text(prayer.arabicName)
                                .font(.system(size: 10))
                                .foregroundStyle(WidgetPalette.ink3)
                                .lineLimit(1)
                        }

                        Text(compactTime(prayer.formattedTime))
                            .font(.system(size: 11.5, weight: prayer.isNext ? .bold : .semibold))
                            .monospacedDigit()
                            .foregroundStyle(prayer.isNext ? WidgetPalette.ink : (prayer.isPast ? WidgetPalette.ink2 : WidgetPalette.ink))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(.vertical, 8)
                    .padding(.horizontal, 3)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(prayer.isNext ? WidgetPalette.accentSoft : WidgetPalette.surface)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(prayer.isNext ? WidgetPalette.accent : WidgetPalette.border, lineWidth: prayer.isNext ? 1.0 : 0.75)
                    )
                }
            }
        }
    }

    private var largeView: some View {
        VStack(spacing: 10) {
            topHeader

            VStack(spacing: 6) {
                ForEach(snapshot.schedule.prayers) { prayer in
                    HStack(spacing: 10) {
                        if prayer.id == .sunrise {
                            Image(systemName: "sunrise")
                                .font(.caption)
                                .foregroundStyle(WidgetPalette.ink3)
                                .frame(width: 14)
                        } else {
                            Circle()
                                .fill(prayer.isNext ? WidgetPalette.accent : (prayer.isPast ? WidgetPalette.ink3 : WidgetPalette.fieldBorder))
                                .frame(width: 7, height: 7)
                                .frame(width: 14)
                        }

                        Text(prayer.name)
                            .font(.subheadline.weight(prayer.isNext ? .semibold : .medium))
                            .foregroundStyle(prayer.isNext ? WidgetPalette.ink : (prayer.isPast ? WidgetPalette.ink2 : WidgetPalette.ink))

                        if snapshot.showArabicNames {
                            Text(prayer.arabicName)
                                .font(.caption)
                                .foregroundStyle(prayer.isNext ? WidgetPalette.accent : WidgetPalette.ink3)
                        }

                        if prayer.isNext {
                            Text("NEXT")
                                .font(.system(size: 9, weight: .bold))
                                .tracking(0.8)
                                .foregroundStyle(WidgetPalette.accent)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Capsule().fill(WidgetPalette.accent.opacity(0.18)))
                        }

                        Spacer()

                        Text(prayer.formattedTime)
                            .font(.subheadline.weight(prayer.isNext ? .semibold : .medium))
                            .monospacedDigit()
                            .foregroundStyle(prayer.isNext ? WidgetPalette.accent : (prayer.isPast ? WidgetPalette.ink2 : WidgetPalette.ink))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .fill(prayer.isNext ? WidgetPalette.accentSoft : WidgetPalette.surface)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .stroke(prayer.isNext ? WidgetPalette.accent : WidgetPalette.border.opacity(0.75), lineWidth: 0.75)
                    )
                }
            }
        }
    }

    private func compactTime(_ value: String) -> String {
        value.replacingOccurrences(of: " AM", with: "a")
            .replacingOccurrences(of: " PM", with: "p")
    }
}
