import SwiftUI
import WidgetKit

struct NextPrayerWidget: Widget {
    let kind = "NidaNextPrayerWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: NidaTimelineProvider()) { entry in
            NextPrayerWidgetView(entry: entry)
        }
        .configurationDisplayName("Next Prayer")
        .description("Live countdown and progress to the next prayer time.")
        .supportedFamilies([
            .systemSmall,
            .systemMedium,
            .accessoryRectangular,
            .accessoryCircular,
            .accessoryInline
        ])
        .contentMarginsDisabled()
    }
}

private struct NextPrayerWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: NidaTimelineEntry

    private var snapshot: WidgetSnapshot { entry.snapshot }
    private var nextPrayer: PrayerEntry? { snapshot.nextPrayer }
    private var previousPrayerLabel: String? { WidgetHelpers.previousObligatoryLabel(in: snapshot) }
    private var timerRange: ClosedRange<Date>? {
        WidgetHelpers.timerRange(
            previous: snapshot.previousPrayerDate,
            next: snapshot.nextPrayerDate,
            now: entry.date
        )
    }

    private var isAccessory: Bool {
        family == .accessoryRectangular || family == .accessoryCircular || family == .accessoryInline
    }

    var body: some View {
        Group {
            switch family {
            case .systemSmall:
                smallView
            case .systemMedium:
                mediumView
            case .accessoryRectangular:
                accessoryRectangularView
            case .accessoryCircular:
                accessoryCircularView
            case .accessoryInline:
                accessoryInlineView
            default:
                smallView
            }
        }
        .containerBackground(for: .widget) {
            if isAccessory {
                Color.clear
            } else {
                WidgetPalette.bg
            }
        }
    }

    private var smallView: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image("NidaLogo")
                    .resizable()
                    .scaledToFill()
                    .frame(width: 18, height: 18)
                    .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                Text(snapshot.city)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(WidgetPalette.ink2)
                    .lineLimit(1)
                Spacer()
            }

            Spacer(minLength: 0)

            if let next = nextPrayer {
                VStack(alignment: .leading, spacing: 2) {
                    Text(next.name)
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(WidgetPalette.ink)
                        .lineLimit(1)
                    Text(next.formattedTime)
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(WidgetPalette.accent)
                }

                countdownLabel(font: .system(size: 20, weight: .semibold))
                    .foregroundStyle(WidgetPalette.ink)
            } else {
                Text("Nida")
                    .font(.headline)
                    .foregroundStyle(WidgetPalette.ink)
            }

            progressBar

            Text(snapshot.schedule.hijriLabel)
                .font(.system(size: 9.5, weight: .medium))
                .foregroundStyle(WidgetPalette.ink3)
                .lineLimit(1)
        }
        .padding(14)
    }

    private var mediumView: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image("NidaLogo")
                    .resizable()
                    .scaledToFill()
                    .frame(width: 20, height: 20)
                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))

                Text(snapshot.city)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(WidgetPalette.ink)
                    .lineLimit(1)

                Text("·")
                    .foregroundStyle(WidgetPalette.ink3)

                Text(snapshot.schedule.hijriLabel)
                    .font(.caption)
                    .foregroundStyle(WidgetPalette.ink2)
                    .lineLimit(1)

                Spacer()

                Text("\(Int(snapshot.schedule.qiblaDegrees.rounded()))° \(snapshot.schedule.qiblaCompass)")
                    .font(.caption2.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(WidgetPalette.accent)
            }

            Spacer(minLength: 0)

            if let next = nextPrayer {
                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("NEXT PRAYER")
                            .font(.system(size: 9.5, weight: .semibold))
                            .tracking(1.0)
                            .foregroundStyle(WidgetPalette.accent)
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text(next.name)
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(WidgetPalette.ink)
                            if snapshot.showArabicNames {
                                Text(next.arabicName)
                                    .font(.subheadline)
                                    .foregroundStyle(WidgetPalette.ink2)
                            }
                        }
                        Text(next.formattedTime)
                            .font(.subheadline.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(WidgetPalette.ink2)
                    }

                    Spacer()

                    VStack(alignment: .trailing, spacing: 2) {
                        Text("IN")
                            .font(.system(size: 9.5, weight: .semibold))
                            .tracking(0.8)
                            .foregroundStyle(WidgetPalette.ink3)
                        countdownLabel(font: .system(size: 28, weight: .semibold))
                            .foregroundStyle(WidgetPalette.ink)
                    }
                }
            }

            VStack(spacing: 5) {
                progressBar

                HStack {
                    if let prevLabel = previousPrayerLabel {
                        Text(prevLabel)
                            .font(.system(size: 10, weight: .medium))
                            .monospacedDigit()
                            .foregroundStyle(WidgetPalette.ink3)
                    }
                    Spacer()
                    if let next = nextPrayer {
                        Text("\(next.name) \(next.formattedTime)")
                            .font(.system(size: 10, weight: .semibold))
                            .monospacedDigit()
                            .foregroundStyle(WidgetPalette.accent)
                    }
                }
            }
        }
        .padding(14)
    }

    private var accessoryRectangularView: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                if let prevLabel = previousPrayerLabel {
                    Text(prevLabel)
                        .font(.system(size: 10, weight: .medium))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 2)
                if let next = nextPrayer {
                    Text("\(next.name) \(next.formattedTime)")
                        .font(.system(size: 10.5, weight: .semibold))
                        .monospacedDigit()
                        .lineLimit(1)
                }
            }

            HStack(spacing: 6) {
                countdownLabel(font: .system(size: 13, weight: .bold))
                Spacer()
                Text(snapshot.schedule.hijriLabel)
                    .font(.system(size: 9.5, weight: .medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            if let range = timerRange {
                ProgressView(timerInterval: range, countsDown: false) {
                    EmptyView()
                } currentValueLabel: {
                    EmptyView()
                }
                .progressViewStyle(.linear)
            } else {
                ProgressView(value: WidgetHelpers.progress(
                    now: entry.date,
                    previous: snapshot.previousPrayerDate,
                    next: snapshot.nextPrayerDate
                ))
                .progressViewStyle(.linear)
            }
        }
    }

    private var accessoryCircularView: some View {
        let code = nextPrayer.map { WidgetHelpers.shortCode(for: $0.id) } ?? "NDA"
        let timeText = nextPrayer?.formattedTime ?? "--:--"
        return Group {
            if let range = timerRange {
                ProgressView(timerInterval: range, countsDown: false) {
                    Text(code)
                        .font(.system(size: 9, weight: .bold))
                } currentValueLabel: {
                    VStack(spacing: 0) {
                        Text(code)
                            .font(.system(size: 9.5, weight: .bold))
                        Text(timeText)
                            .font(.system(size: 8.5, weight: .medium))
                            .monospacedDigit()
                            .minimumScaleFactor(0.65)
                            .lineLimit(1)
                    }
                }
                .progressViewStyle(.circular)
            } else {
                let progress = WidgetHelpers.progress(
                    now: entry.date,
                    previous: snapshot.previousPrayerDate,
                    next: snapshot.nextPrayerDate
                )
                Gauge(value: progress) {
                    Text(code)
                        .font(.system(size: 9, weight: .bold))
                } currentValueLabel: {
                    VStack(spacing: 0) {
                        Text(code)
                            .font(.system(size: 9.5, weight: .bold))
                        Text(timeText)
                            .font(.system(size: 8.5, weight: .medium))
                            .monospacedDigit()
                            .minimumScaleFactor(0.65)
                            .lineLimit(1)
                    }
                }
                .gaugeStyle(.accessoryCircularCapacity)
            }
        }
    }

    private var accessoryInlineView: some View {
        if let next = nextPrayer {
            Label("\(next.name) \(next.formattedTime)", systemImage: "moon.stars.fill")
        } else {
            Label("Nida", systemImage: "moon.stars.fill")
        }
    }

    @ViewBuilder
    private func countdownLabel(font: Font) -> some View {
        if let range = timerRange {
            Text(timerInterval: range, countsDown: true)
                .font(font)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        } else {
            Text(WidgetHelpers.shortCountdown(snapshot.schedule.secondsToNext))
                .font(font)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
    }

    @ViewBuilder
    private var progressBar: some View {
        if let range = timerRange {
            ProgressView(timerInterval: range, countsDown: false) {
                EmptyView()
            } currentValueLabel: {
                EmptyView()
            }
            .tint(WidgetPalette.accent)
            .scaleEffect(x: 1, y: 0.75, anchor: .center)
        } else {
            ProgressView(value: WidgetHelpers.progress(
                now: entry.date,
                previous: snapshot.previousPrayerDate,
                next: snapshot.nextPrayerDate
            ))
            .tint(WidgetPalette.accent)
            .scaleEffect(x: 1, y: 0.75, anchor: .center)
        }
    }
}
