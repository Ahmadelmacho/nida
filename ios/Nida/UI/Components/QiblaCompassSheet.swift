import SwiftUI

struct QiblaCompassSheet: View {
    @Environment(\.nidaPalette) private var palette
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var store: NidaStore

    private var qiblaDegrees: Double {
        store.schedule.qiblaDegrees
    }

    private var heading: Double {
        store.headingDegrees ?? 0
    }

    private var relativeAngle: Double {
        let diff = (qiblaDegrees - heading).truncatingRemainder(dividingBy: 360)
        return diff < 0 ? diff + 360 : diff
    }

    private var angularDelta: Double {
        let d = relativeAngle
        return d > 180 ? 360 - d : d
    }

    private var isAligned: Bool {
        store.headingDegrees != nil && angularDelta <= 5.0
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                VStack(spacing: 6) {
                    Text(store.settings.location.city)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(palette.ink2)
                    Text("\(Int(qiblaDegrees.rounded()))° \(store.schedule.qiblaCompass)")
                        .font(.system(size: 34, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(isAligned ? palette.accent : palette.ink)
                    Text("Bearing to the Kaaba from true north")
                        .font(.caption)
                        .foregroundStyle(palette.ink3)
                }
                .padding(.top, 8)

                ZStack {
                    compassDial
                    kaabaPointer
                    Circle()
                        .fill(isAligned ? palette.accent : palette.ink)
                        .frame(width: 10, height: 10)
                        .overlay(Circle().stroke(palette.bg, lineWidth: 2))
                }
                .frame(width: 264, height: 264)
                .animation(.easeOut(duration: 0.18), value: heading)

                if isAligned {
                    HStack(spacing: 8) {
                        Image(systemName: "checkmark.seal.fill")
                            .foregroundStyle(palette.accent)
                        Text("Facing Qibla")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.accent)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Capsule().fill(palette.accentSoft))
                    .overlay(Capsule().stroke(palette.accent, lineWidth: 0.75))
                } else if let liveHeading = store.headingDegrees {
                    Text("Heading \(Int(liveHeading.rounded()))°, turn \(turnGuidance)")
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(palette.ink2)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Capsule().fill(palette.surface))
                        .overlay(Capsule().stroke(palette.border, lineWidth: 0.75))
                } else {
                    Text("Hold your phone flat to calibrate the compass")
                        .font(.subheadline)
                        .foregroundStyle(palette.ink2)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 20)
                }

                Spacer()
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(palette.bg.ignoresSafeArea())
            .navigationTitle("Qibla Compass")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") {
                        dismiss()
                    }
                    .foregroundStyle(palette.accent)
                }
            }
        }
        .onAppear {
            store.startCompass()
        }
        .onDisappear {
            store.stopCompass()
        }
    }

    private var turnGuidance: String {
        let delta = relativeAngle
        let degrees = Int(angularDelta.rounded())
        return delta <= 180 ? "right \(degrees)°" : "left \(degrees)°"
    }

    private var compassDial: some View {
        ZStack {
            Canvas { context, size in
                let center = CGPoint(x: size.width / 2, y: size.height / 2)
                let radius = min(size.width, size.height) / 2 - 6

                let outerCircle = Path(ellipseIn: CGRect(
                    x: center.x - radius,
                    y: center.y - radius,
                    width: radius * 2,
                    height: radius * 2
                ))
                context.fill(outerCircle, with: .color(palette.surface))
                context.stroke(
                    outerCircle,
                    with: .color(isAligned ? palette.accent : palette.border),
                    lineWidth: isAligned ? 1.5 : 1.0
                )

                for degree in stride(from: 0, to: 360, by: 5) {
                    let isMajor = degree % 90 == 0
                    let isMid = degree % 30 == 0
                    let tickLen: CGFloat = isMajor ? 12 : (isMid ? 8 : 4)
                    let rad = Double(degree - 90) * Double.pi / 180.0
                    let outer = CGPoint(
                        x: center.x + CGFloat(cos(rad)) * (radius - 2),
                        y: center.y + CGFloat(sin(rad)) * (radius - 2)
                    )
                    let inner = CGPoint(
                        x: center.x + CGFloat(cos(rad)) * (radius - 2 - tickLen),
                        y: center.y + CGFloat(sin(rad)) * (radius - 2 - tickLen)
                    )
                    var tick = Path()
                    tick.move(to: outer)
                    tick.addLine(to: inner)
                    context.stroke(
                        tick,
                        with: .color(isMajor ? palette.ink2 : palette.border),
                        lineWidth: isMajor ? 1.5 : 0.75
                    )
                }
            }

            ForEach([("N", 0.0), ("E", 90.0), ("S", 180.0), ("W", 270.0)], id: \.0) { label, angle in
                Text(label)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(label == "N" ? palette.accent : palette.ink2)
                    .offset(y: -96)
                    .rotationEffect(.degrees(angle))
            }
        }
        .rotationEffect(.degrees(-heading))
    }

    private var kaabaPointer: some View {
        VStack(spacing: 4) {
            Image(systemName: "arrowtriangle.up.fill")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(palette.accent)
            Rectangle()
                .fill(palette.accent)
                .frame(width: 2.5, height: 78)
            Spacer()
        }
        .frame(height: 196)
        .rotationEffect(.degrees(relativeAngle))
    }
}
