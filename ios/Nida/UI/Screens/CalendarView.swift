import SwiftUI

struct CalendarView: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore
    @State private var selectedSection: CalendarSection = .timetable

    private enum CalendarSection: String, CaseIterable, Identifiable {
        case timetable
        case occasions

        var id: String { rawValue }

        var title: String {
            switch self {
            case .timetable: return "Monthly Timetable"
            case .occasions: return "Islamic Occasions"
            }
        }
    }

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                header
                sectionPicker
                if selectedSection == .timetable {
                    timetableView
                } else {
                    occasionsView
                }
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
                Text("Calendar")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(palette.ink)
                Text("\(store.schedule.hijriLabel) · \(store.settings.location.city)")
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
            }
            Spacer()
        }
    }

    private var sectionPicker: some View {
        HStack(spacing: 4) {
            ForEach(CalendarSection.allCases) { section in
                let active = selectedSection == section
                Button {
                    withAnimation(.snappy(duration: 0.2)) {
                        selectedSection = section
                    }
                } label: {
                    Text(section.title)
                        .font(.caption.weight(active ? .semibold : .medium))
                        .foregroundStyle(active ? palette.accent : palette.ink2)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(active ? palette.accentSoft : Color.clear)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(active ? palette.accent.opacity(0.6) : Color.clear, lineWidth: 0.75)
                        )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(palette.surface))
        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(palette.border, lineWidth: 0.75))
    }

    private var timetableView: some View {
        VStack(spacing: 12) {
            HStack {
                Button {
                    store.stepMonth(by: -1)
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                        .frame(width: 36, height: 36)
                        .background(Circle().fill(palette.surface))
                        .overlay(Circle().stroke(palette.border, lineWidth: 0.75))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Previous month")

                Spacer()

                Text(NidaFormat.monthTitle(
                    year: store.displayedYear,
                    month: store.displayedMonth,
                    timeZone: store.timeZone
                ))
                .font(.headline.weight(.semibold))
                .foregroundStyle(palette.ink)

                Spacer()

                Button {
                    store.stepMonth(by: 1)
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                        .frame(width: 36, height: 36)
                        .background(Circle().fill(palette.surface))
                        .overlay(Circle().stroke(palette.border, lineWidth: 0.75))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Next month")
            }

            NidaCard(padding: 10, cornerRadius: 16) {
                VStack(spacing: 6) {
                    HStack(spacing: 2) {
                        Text("Date")
                            .frame(width: 44, alignment: .leading)
                        Text("Fajr")
                            .frame(maxWidth: .infinity)
                        Text("Sun")
                            .frame(maxWidth: .infinity)
                        Text("Dhuhr")
                            .frame(maxWidth: .infinity)
                        Text("Asr")
                            .frame(maxWidth: .infinity)
                        Text("Magh")
                            .frame(maxWidth: .infinity)
                        Text("Isha")
                            .frame(maxWidth: .infinity)
                    }
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(palette.ink3)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 4)

                    Divider().overlay(palette.border)

                    LazyVStack(spacing: 4) {
                        ForEach(store.monthRows) { row in
                            monthRowView(row)
                        }
                    }
                }
            }
        }
    }

    private func monthRowView(_ row: MonthDayRow) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 2) {
                VStack(alignment: .leading, spacing: 1) {
                    Text("\(row.dayNumber) \(row.weekdayShort)")
                        .font(.system(size: 10, weight: row.isToday ? .bold : .semibold))
                        .monospacedDigit()
                        .foregroundStyle(row.isToday ? palette.accent : palette.ink)
                        .lineLimit(1)
                    Text(row.hijriShort)
                        .font(.system(size: 9))
                        .foregroundStyle(palette.ink3)
                        .lineLimit(1)
                }
                .frame(width: 44, alignment: .leading)

                timeCell(row.fajr, isToday: row.isToday)
                timeCell(row.sunrise, isToday: row.isToday, muted: true)
                timeCell(row.dhuhr, isToday: row.isToday)
                timeCell(row.asr, isToday: row.isToday)
                timeCell(row.maghrib, isToday: row.isToday)
                timeCell(row.isha, isToday: row.isToday)
            }

            if let occasion = row.occasion {
                HStack(spacing: 4) {
                    Circle()
                        .fill(palette.accent)
                        .frame(width: 5, height: 5)
                    Text(occasion)
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(palette.accent)
                }
                .padding(.leading, 46)
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 6)
        .background(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(row.isToday ? palette.accentSoft : Color.clear)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .stroke(row.isToday ? palette.accent.opacity(0.7) : Color.clear, lineWidth: 0.75)
        )
    }

    private func timeCell(_ value: String, isToday: Bool, muted: Bool = false) -> some View {
        Text(compactTime(value))
            .font(.system(size: 10.5, weight: isToday ? .semibold : .regular))
            .monospacedDigit()
            .foregroundStyle(isToday ? palette.ink : (muted ? palette.ink3 : palette.ink2))
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .frame(maxWidth: .infinity)
    }

    private func compactTime(_ value: String) -> String {
        value.replacingOccurrences(of: " AM", with: "a")
            .replacingOccurrences(of: " PM", with: "p")
    }

    private var occasionsView: some View {
        VStack(spacing: 12) {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: "moon.stars")
                    .font(.subheadline)
                    .foregroundStyle(palette.accent)
                Text(OccasionsEngine.moonSightingNote)
                    .font(.caption)
                    .foregroundStyle(palette.ink2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.surface))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.border, lineWidth: 0.75))

            ForEach(store.occasions) { occasion in
                NidaCard(padding: 14, cornerRadius: 16, highlighted: occasion.isToday) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(alignment: .top, spacing: 10) {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Text(occasion.name)
                                        .font(.headline.weight(.semibold))
                                        .foregroundStyle(palette.ink)
                                    if store.settings.showArabicNames {
                                        Text(occasion.arabicName)
                                            .font(.subheadline)
                                            .foregroundStyle(palette.accent)
                                    }
                                }
                                Text("\(occasion.hijriLabel) · \(occasion.gregorianLabel)")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(palette.ink2)
                            }

                            Spacer(minLength: 4)

                            Text(countdownBadge(occasion))
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .foregroundStyle(occasion.isToday ? palette.onAccent : palette.accent)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(
                                    Capsule()
                                        .fill(occasion.isToday ? palette.accent : palette.accentSoft)
                                )
                                .overlay(
                                    Capsule()
                                        .stroke(palette.accent.opacity(0.5), lineWidth: 0.75)
                                )
                        }

                        Text(occasion.note)
                            .font(.caption)
                            .foregroundStyle(palette.ink2)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
        }
    }

    private func countdownBadge(_ occasion: IslamicOccasion) -> String {
        if occasion.isToday { return "Today" }
        if occasion.daysUntil == 1 { return "Tomorrow" }
        return "In \(occasion.daysUntil) days"
    }
}
