import SwiftUI

struct AudioNowPlayingBar: View {
    @Environment(\.nidaPalette) private var palette
    @ObservedObject var store: NidaStore

    private var progress: Double {
        guard store.playback.durationSeconds > 0 else { return 0 }
        return min(max(Double(store.playback.elapsedSeconds) / Double(store.playback.durationSeconds), 0), 1)
    }

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(palette.accentSoft)
                        .frame(width: 34, height: 34)
                    Image(systemName: "waveform")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.accent)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(store.playback.voiceName ?? "Playing Adhan")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.ink)
                        .lineLimit(1)
                    HStack(spacing: 6) {
                        if let prayerName = store.playback.prayerName {
                            Text(prayerName)
                                .foregroundStyle(palette.accent)
                            Text("·")
                                .foregroundStyle(palette.ink3)
                        }
                        Text("\(NidaFormat.duration(store.playback.elapsedSeconds)) / \(NidaFormat.duration(store.playback.durationSeconds))")
                            .monospacedDigit()
                            .foregroundStyle(palette.ink2)
                    }
                    .font(.caption)
                }

                Spacer()

                Button {
                    store.stopAudio()
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "stop.fill")
                            .font(.caption2)
                        Text("Stop")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(palette.onAccent)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(Capsule().fill(palette.accent))
                }
                .buttonStyle(.plain)
            }

            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(palette.border)
                        .frame(height: 3)
                    Capsule()
                        .fill(palette.accent)
                        .frame(width: geo.size.width * progress, height: 3)
                        .animation(.linear(duration: 0.3), value: progress)
                }
            }
            .frame(height: 3)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.surfaceRaised)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(palette.accent.opacity(0.45), lineWidth: 0.75)
        )
        .padding(.horizontal, 16)
        .padding(.bottom, 6)
    }
}
