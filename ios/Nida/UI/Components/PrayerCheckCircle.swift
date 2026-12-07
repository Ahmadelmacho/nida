import SwiftUI

struct PrayerCheckCircle: View {
    @Environment(\.nidaPalette) private var palette
    let mark: PrayerMark?
    let prayerName: String
    var size: CGFloat = 26
    var action: () -> Void

    @State private var tapped = false

    var body: some View {
        Button {
            tapped = true
            action()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                tapped = false
            }
        } label: {
            ZStack {
                if let mark {
                    Circle()
                        .fill(palette.markColor(for: mark))
                    Image(systemName: iconName(for: mark))
                        .font(.system(size: size * 0.46, weight: .bold))
                        .foregroundStyle(palette.isDark ? palette.bg : Color.white)
                } else {
                    Circle()
                        .stroke(palette.fieldBorder, lineWidth: 1.5)
                        .background(Circle().fill(palette.surfaceRaised.opacity(0.35)))
                }
            }
            .frame(width: size, height: size)
            .scaleEffect(tapped ? 0.86 : 1.0)
            .animation(.spring(response: 0.25, dampingFraction: 0.65), value: tapped)
            .animation(.snappy(duration: 0.2), value: mark)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(prayerName), \(mark?.label ?? "Unmarked")")
        .accessibilityHint("Tap to cycle prayer status")
    }

    private func iconName(for mark: PrayerMark) -> String {
        switch mark {
        case .onTime: return "checkmark"
        case .late: return "clock.fill"
        case .missed: return "xmark"
        }
    }
}
