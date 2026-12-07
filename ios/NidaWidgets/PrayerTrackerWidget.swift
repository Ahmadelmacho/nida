import AppIntents
import SwiftUI
import WidgetKit

struct PrayerTrackerWidget: Widget {
    let kind = "NidaPrayerTrackerWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: NidaTimelineProvider()) { entry in
            PrayerTrackerWidgetView(entry: entry)
        }
        .configurationDisplayName("Prayer Tracker")
        .description("Log today's five daily prayers directly from your Home Screen.")
        .supportedFamilies([.systemMedium])
        .contentMarginsDisabled()
    }
}

private struct PrayerTrackerWidgetView: View {
    let entry: NidaTimelineEntry

    private var snapshot: WidgetSnapshot { entry.snapshot }

    var body: some View {
        VStack(spacing: 12) {
            HStack(spacing: 8) {
                Image("NidaLogo")
                    .resizable()
                    .scaledToFill()
                    .frame(width: 20, height: 20)
                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))

                Text("Prayer Tracker")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(WidgetPalette.ink)

                Spacer()

                Text("\(snapshot.prayedCount)/5 prayed")
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(WidgetPalette.accent)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(WidgetPalette.accentSoft))
                    .overlay(Capsule().stroke(WidgetPalette.accent.opacity(0.65), lineWidth: 0.75))
            }

            HStack(spacing: 6) {
                ForEach(PrayerId.obligatory) { prayer in
                    let mark = snapshot.marks[prayer]
                    Button(intent: TogglePrayerMarkIntent(prayer: prayer)) {
                        VStack(spacing: 7) {
                            ZStack {
                                if let mark {
                                    Circle()
                                        .fill(WidgetPalette.markColor(for: mark))
                                    Image(systemName: iconName(for: mark))
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundStyle(WidgetPalette.bg)
                                } else {
                                    Circle()
                                        .stroke(WidgetPalette.fieldBorder, lineWidth: 1.5)
                                        .background(Circle().fill(WidgetPalette.surfaceRaised))
                                }
                            }
                            .frame(width: 32, height: 32)

                            Text(prayer.displayName)
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(WidgetPalette.ink)
                                .lineLimit(1)

                            Text(mark?.label ?? "Tap")
                                .font(.system(size: 9.5, weight: .medium))
                                .foregroundStyle(mark == nil ? WidgetPalette.ink3 : WidgetPalette.markColor(for: mark))
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .padding(.vertical, 8)
                        .padding(.horizontal, 2)
                        .background(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(WidgetPalette.surface)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(mark == nil ? WidgetPalette.border : WidgetPalette.markColor(for: mark).opacity(0.55), lineWidth: 0.75)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(14)
        .containerBackground(WidgetPalette.bg, for: .widget)
    }

    private func iconName(for mark: PrayerMark) -> String {
        switch mark {
        case .onTime: return "checkmark"
        case .late: return "clock.fill"
        case .missed: return "xmark"
        }
    }
}
