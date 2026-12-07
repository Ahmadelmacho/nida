import SwiftUI

struct OdometerClock: View {
    @Environment(\.nidaPalette) private var palette
    let seconds: Int
    var fontSize: CGFloat = 42
    var accentTinted: Bool = false

    private var formatted: String {
        NidaFormat.countdown(seconds)
    }

    var body: some View {
        Text(formatted)
            .font(.system(size: fontSize, weight: .medium, design: .default))
            .monospacedDigit()
            .tracking(-0.8)
            .foregroundStyle(accentTinted ? palette.accent : palette.ink)
            .contentTransition(.numericText(countsDown: true))
            .animation(.snappy(duration: 0.25), value: seconds)
            .accessibilityLabel("Time remaining \(formatted)")
    }
}
