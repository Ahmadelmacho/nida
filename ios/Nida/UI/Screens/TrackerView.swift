import SwiftUI

struct TrackerView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore

    private var weekCompletionPercent: Int {
        let week = store.trackerStats.week
        guard !week.isEmpty else { return 0 }
        let prayed = week.reduce(0) { $0 + $1.prayed }
        let total = week.count * PrayerId.obligatory.count
        return total == 0 ? 0 : Int((Double(prayed) / Double(total) * 100).rounded())
    }

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                header
                statsRow
                todayPrayersCard
                weekMatrixCard
                legendCard
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .background(palette.bg.ignoresSafeArea())
    }

    private var header: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Prayer Tracker")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text(store.schedule.gregorianLabel)
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
            }

            Spacer()

            HStack(spacing: 6) {
                Text("\(store.trackerStats.prayedToday) / 5 prayed")
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(palette.accent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(palette.accentSoft))
                    .overlay(Capsule().stroke(palette.accent.opacity(0.6), lineWidth: 0.75))

                HStack(spacing: 4) {
                    Image(systemName: "flame.fill")
                        .font(.caption2)
                        .foregroundStyle(palette.accent)
                    Text("\(store.trackerStats.currentStreak)d")
                        .font(.caption.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(palette.ink)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Capsule().fill(palette.surface))
                .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
            }
        }
    }

    private var statsRow: some View {
        HStack(spacing: 8) {
            statTile(title: "Today", value: "\(store.trackerStats.prayedToday)/5", accent: true)
            statTile(title: "7-Day", value: "\(weekCompletionPercent)%", accent: false)
            statTile(title: "Streak", value: "\(store.trackerStats.currentStreak)d", accent: false)
            statTile(title: "Best", value: "\(store.trackerStats.bestStreak)d", accent: false)
        }
    }

    private func statTile(title: String, value: String, accent: Bool) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title.uppercased())
                .font(.system(size: 10, weight: .semibold))
                .tracking(0.8)
                .foregroundStyle(palette.ink3)
            Text(value)
                .font(.title3.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(accent ? palette.accent : palette.ink)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.surface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(palette.border, lineWidth: 0.75)
        )
    }

    private var todayPrayersCard: some View {
        NidaCard(padding: 14, cornerRadius: 18) {
            VStack(spacing: 10) {
                NidaSectionHeader(title: "Today's Prayers", trailing: "Tap to mark")
                    .padding(.horizontal, 4)

                VStack(spacing: 8) {
                    ForEach(PrayerId.obligatory) { prayer in
                        todayPrayerRow(prayer)
                    }
                }
            }
        }
    }

    private func todayPrayerRow(_ prayer: PrayerId) -> some View {
        let currentMark = store.mark(dateIso: store.todayIso, prayer: prayer)
        let entry = store.schedule.prayers.first { $0.id == prayer }

        return VStack(spacing: 10) {
            HStack(spacing: 12) {
                PrayerCheckCircle(mark: currentMark, prayerName: prayer.displayName, size: 28) {
                    store.cyclePrayerMark(dateIso: store.todayIso, prayer: prayer)
                }

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(prayer.displayName)
                            .font(.body.weight(.medium))
                            .foregroundStyle(palette.ink)
                        if store.settings.showArabicNames {
                            Text(prayer.arabicName)
                                .font(.caption)
                                .foregroundStyle(palette.ink3)
                        }
                    }
                    if let entry {
                        Text(entry.formattedTime)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(palette.ink2)
                    }
                }

                Spacer()

                Text(currentMark?.label ?? "Unmarked")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(currentMark == nil ? palette.ink3 : palette.markColor(for: currentMark))
            }

            HStack(spacing: 6) {
                ForEach(PrayerMark.allCases) { option in
                    let selected = currentMark == option
                    Button {
                        store.setPrayerMark(
                            dateIso: store.todayIso,
                            prayer: prayer,
                            mark: selected ? nil : option
                        )
                    } label: {
                        Text(option.label)
                            .font(.caption.weight(selected ? .semibold : .medium))
                            .foregroundStyle(selected ? (palette.isDark ? palette.bg : Color.white) : palette.ink2)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                            .background(
                                Capsule()
                                    .fill(selected ? palette.markColor(for: option) : palette.surface)
                            )
                            .overlay(
                                Capsule()
                                    .stroke(selected ? palette.markColor(for: option) : palette.border, lineWidth: 0.75)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.surfaceRaised.opacity(0.45))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(palette.border.opacity(0.75), lineWidth: 0.75)
        )
    }

    private var weekMatrixCard: some View {
        NidaCard(padding: 14, cornerRadius: 18) {
            VStack(spacing: 12) {
                NidaSectionHeader(title: "Last 7 Days", trailing: "Tap any cell")
                    .padding(.horizontal, 4)

                HStack(spacing: 0) {
                    Text("Day")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(palette.ink3)
                        .frame(width: 68, alignment: .leading)

                    ForEach(PrayerId.obligatory) { prayer in
                        Text(shortLetter(for: prayer))
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(palette.ink3)
                            .frame(maxWidth: .infinity)
                    }

                    Text("Sum")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(palette.ink3)
                        .frame(width: 34, alignment: .trailing)
                }
                .padding(.horizontal, 8)

                VStack(spacing: 6) {
                    ForEach(Array(store.trackerStats.week.reversed())) { day in
                        HStack(spacing: 0) {
                            HStack(spacing: 4) {
                                Text(day.weekdayShort)
                                    .font(.caption.weight(day.isToday ? .semibold : .medium))
                                    .foregroundStyle(day.isToday ? palette.accent : palette.ink)
                                Text("\(day.dayNumber)")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(palette.ink2)
                            }
                            .frame(width: 68, alignment: .leading)

                            ForEach(PrayerId.obligatory) { prayer in
                                let mark = day.marks[prayer]
                                Button {
                                    store.cyclePrayerMark(dateIso: day.dateIso, prayer: prayer)
                                } label: {
                                    ZStack {
                                        if let mark {
                                            Circle()
                                                .fill(palette.markColor(for: mark))
                                                .frame(width: 20, height: 20)
                                        } else {
                                            Circle()
                                                .stroke(palette.fieldBorder, lineWidth: 1.25)
                                                .frame(width: 20, height: 20)
                                        }
                                    }
                                    .frame(maxWidth: .infinity, minHeight: 30)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("\(day.weekdayShort) \(day.dayNumber) \(prayer.displayName), \(mark?.label ?? "Unmarked")")
                            }

                            Text("\(day.prayed)/5")
                                .font(.caption.weight(.medium))
                                .monospacedDigit()
                                .foregroundStyle(day.isComplete ? palette.onTime : palette.ink2)
                                .frame(width: 34, alignment: .trailing)
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 5)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(day.isToday ? palette.accentSoft : Color.clear)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(day.isToday ? palette.accent.opacity(0.6) : Color.clear, lineWidth: 0.75)
                        )
                    }
                }
            }
        }
    }

    private var legendCard: some View {
        HStack(spacing: 14) {
            legendItem(color: palette.onTime, filled: true, label: "On time")
            legendItem(color: palette.accent, filled: true, label: "Late")
            legendItem(color: palette.missed, filled: true, label: "Missed")
            legendItem(color: palette.fieldBorder, filled: false, label: "Unmarked")
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .padding(.horizontal, 12)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.surface))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.border, lineWidth: 0.75))
    }

    private func legendItem(color: Color, filled: Bool, label: String) -> some View {
        HStack(spacing: 5) {
            if filled {
                Circle()
                    .fill(color)
                    .frame(width: 9, height: 9)
            } else {
                Circle()
                    .stroke(color, lineWidth: 1.25)
                    .frame(width: 9, height: 9)
            }
            Text(label)
                .font(.caption2.weight(.medium))
                .foregroundStyle(palette.ink2)
        }
    }

    private func shortLetter(for prayer: PrayerId) -> String {
        switch prayer {
        case .fajr: return "F"
        case .sunrise: return "S"
        case .dhuhr: return "D"
        case .asr: return "A"
        case .maghrib: return "M"
        case .isha: return "I"
        }
    }
}
