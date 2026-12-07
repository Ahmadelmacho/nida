import SwiftUI

struct NidaPalette: Equatable {
    let isDark: Bool
    let bg: Color
    let surface: Color
    let surfaceRaised: Color
    let ink: Color
    let ink2: Color
    let ink3: Color
    let accent: Color
    let accentSoft: Color
    let onTime: Color
    let missed: Color
    let border: Color
    let fieldBorder: Color

    static let dark = NidaPalette(
        isDark: true,
        bg: Color(hex: 0x111110),
        surface: Color(hex: 0x181715),
        surfaceRaised: Color(hex: 0x22201D),
        ink: Color(hex: 0xF3F0E8),
        ink2: Color(hex: 0xA8A296),
        ink3: Color(hex: 0x969085),
        accent: Color(hex: 0xDE9F48),
        accentSoft: Color(hex: 0x261F15),
        onTime: Color(hex: 0x6FB387),
        missed: Color(hex: 0xCF6E64),
        border: Color(hex: 0x3A3630),
        fieldBorder: Color(hex: 0x6D665A)
    )

    static let light = NidaPalette(
        isDark: false,
        bg: Color(hex: 0xF8F7F4),
        surface: Color(hex: 0xEFEDE8),
        surfaceRaised: Color(hex: 0xFFFFFF),
        ink: Color(hex: 0x171614),
        ink2: Color(hex: 0x57534D),
        ink3: Color(hex: 0x666058),
        accent: Color(hex: 0x9A5B13),
        accentSoft: Color(hex: 0xF4ECDE),
        onTime: Color(hex: 0x2E7D52),
        missed: Color(hex: 0xB84A40),
        border: Color(hex: 0xDED8CD),
        fieldBorder: Color(hex: 0x787064)
    )

    var onAccent: Color {
        isDark ? bg : Color.white
    }

    func markColor(for mark: PrayerMark?) -> Color {
        switch mark {
        case .onTime: return onTime
        case .late: return accent
        case .missed: return missed
        case nil: return border
        }
    }
}

extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let red = Double((hex >> 16) & 0xFF) / 255.0
        let green = Double((hex >> 8) & 0xFF) / 255.0
        let blue = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: red, green: green, blue: blue, opacity: opacity)
    }
}

extension ThemeMode {
    var preferredColorScheme: ColorScheme? {
        switch self {
        case .dark: return .dark
        case .light: return .light
        case .system: return nil
        }
    }
}

private struct NidaPaletteKey: EnvironmentKey {
    static let defaultValue: NidaPalette = .dark
}

extension EnvironmentValues {
    var nidaPalette: NidaPalette {
        get { self[NidaPaletteKey.self] }
        set { self[NidaPaletteKey.self] = newValue }
    }
}

struct NidaCardModifier: ViewModifier {
    @Environment(\.nidaPalette) private var palette
    var padding: CGFloat = 16
    var cornerRadius: CGFloat = 16
    var highlighted: Bool = false

    func body(content: Content) -> some View {
        content
            .padding(padding)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(highlighted ? palette.accentSoft : palette.surface)
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(highlighted ? palette.accent.opacity(0.65) : palette.border, lineWidth: 0.75)
            )
    }
}

extension View {
    func nidaCard(padding: CGFloat = 16, cornerRadius: CGFloat = 16, highlighted: Bool = false) -> some View {
        modifier(NidaCardModifier(padding: padding, cornerRadius: cornerRadius, highlighted: highlighted))
    }
}

struct NidaCard<Content: View>: View {
    var padding: CGFloat = 16
    var cornerRadius: CGFloat = 16
    var highlighted: Bool = false
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .nidaCard(padding: padding, cornerRadius: cornerRadius, highlighted: highlighted)
    }
}

struct NidaSectionHeader: View {
    @Environment(\.nidaPalette) private var palette
    let title: String
    var trailing: String? = nil

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title.uppercased())
                .font(.caption.weight(.semibold))
                .tracking(1.1)
                .foregroundStyle(palette.ink3)
            Spacer()
            if let trailing, !trailing.isEmpty {
                Text(trailing)
                    .font(.caption.weight(.medium))
                    .monospacedDigit()
                    .foregroundStyle(palette.ink2)
            }
        }
    }
}

struct NidaPillButton: View {
    @Environment(\.nidaPalette) private var palette
    let title: String
    var systemImage: String? = nil
    var prominent: Bool = false
    var active: Bool = false
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.caption.weight(.semibold))
                }
                Text(title)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(1)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .foregroundStyle(foregroundColor)
            .background(
                Capsule(style: .continuous)
                    .fill(backgroundColor)
            )
            .overlay(
                Capsule(style: .continuous)
                    .stroke(borderColor, lineWidth: 0.75)
            )
        }
        .buttonStyle(.plain)
    }

    private var foregroundColor: Color {
        if prominent { return palette.onAccent }
        if active { return palette.accent }
        return palette.ink
    }

    private var backgroundColor: Color {
        if prominent { return palette.accent }
        if active { return palette.accentSoft }
        return palette.surfaceRaised
    }

    private var borderColor: Color {
        if prominent { return palette.accent }
        if active { return palette.accent.opacity(0.6) }
        return palette.border
    }
}

enum NidaFormat {
    static func countdown(_ totalSeconds: Int) -> String {
        let clamped = max(totalSeconds, 0)
        let hours = clamped / 3600
        let minutes = (clamped % 3600) / 60
        let seconds = clamped % 60
        if hours > 0 {
            return String(format: "%02d:%02d:%02d", hours, minutes, seconds)
        }
        return String(format: "%02d:%02d", minutes, seconds)
    }

    static func duration(_ totalSeconds: Int) -> String {
        let clamped = max(totalSeconds, 0)
        let minutes = clamped / 60
        let seconds = clamped % 60
        return String(format: "%d:%02d", minutes, seconds)
    }

    static func coordinates(latitude: Double, longitude: Double) -> String {
        let ns = latitude >= 0 ? "N" : "S"
        let ew = longitude >= 0 ? "E" : "W"
        return String(format: "%.4f° %@, %.4f° %@", abs(latitude), ns, abs(longitude), ew)
    }

    static func sizeKb(_ sizeKb: Int) -> String {
        guard sizeKb > 0 else { return "" }
        if sizeKb >= 1024 {
            let mb = floor((Double(sizeKb) / 1024.0) * 10.0) / 10.0
            return String(format: "%.1f MB", mb)
        }
        return "\(sizeKb) KB"
    }

    static func monthTitle(year: Int, month: Int, timeZone: TimeZone) -> String {
        let calendar = PrayerEngine.gregorian(in: timeZone)
        guard let date = calendar.date(from: DateComponents(year: year, month: month, day: 1)) else {
            return "\(month)/\(year)"
        }
        return PrayerEngine.makeFormatter("MMMM yyyy", timeZone: timeZone).string(from: date)
    }
}
