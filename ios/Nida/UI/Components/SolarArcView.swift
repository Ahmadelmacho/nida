import SwiftUI

struct SolarArcView: View {
    @Environment(\.nidaPalette) private var palette
    let points: [SolarPoint]
    let nowMinutes: Double
    var height: CGFloat = 78

    var body: some View {
        VStack(spacing: 6) {
            Canvas { context, size in
                guard points.count >= 2 else { return }
                let minAlt = min(points.map(\.altitudeDeg).min() ?? -30, -15)
                let maxAlt = max(points.map(\.altitudeDeg).max() ?? 60, 15)
                let range = max(maxAlt - minAlt, 1)
                let padX: CGFloat = 8
                let padTop: CGFloat = 10
                let padBottom: CGFloat = 8
                let usableW = max(size.width - padX * 2, 1)
                let usableH = max(size.height - padTop - padBottom, 1)

                func xFor(_ minutes: Double) -> CGFloat {
                    padX + CGFloat(min(max(minutes, 0), 1440) / 1440.0) * usableW
                }

                func yFor(_ altitude: Double) -> CGFloat {
                    let normalized = (altitude - minAlt) / range
                    return padTop + CGFloat(1.0 - normalized) * usableH
                }

                let horizonY = yFor(0)

                var horizonPath = Path()
                horizonPath.move(to: CGPoint(x: padX, y: horizonY))
                horizonPath.addLine(to: CGPoint(x: size.width - padX, y: horizonY))
                context.stroke(
                    horizonPath,
                    with: .color(palette.border),
                    style: StrokeStyle(lineWidth: 0.75, dash: [3, 4])
                )

                var curvePath = Path()
                for (index, point) in points.enumerated() {
                    let pt = CGPoint(x: xFor(Double(point.minutes)), y: yFor(point.altitudeDeg))
                    if index == 0 {
                        curvePath.move(to: pt)
                    } else {
                        curvePath.addLine(to: pt)
                    }
                }

                var aboveFill = Path()
                var inDay = false
                for index in 0..<points.count {
                    let curr = points[index]
                    let currX = xFor(Double(curr.minutes))
                    let currY = yFor(curr.altitudeDeg)
                    if curr.altitudeDeg >= 0 {
                        if !inDay {
                            if index > 0 {
                                let prev = points[index - 1]
                                let denom = max(curr.altitudeDeg - prev.altitudeDeg, 0.0001)
                                let t = (0 - prev.altitudeDeg) / denom
                                let crossMin = Double(prev.minutes) + t * Double(curr.minutes - prev.minutes)
                                aboveFill.move(to: CGPoint(x: xFor(crossMin), y: horizonY))
                            } else {
                                aboveFill.move(to: CGPoint(x: currX, y: horizonY))
                            }
                            inDay = true
                        }
                        aboveFill.addLine(to: CGPoint(x: currX, y: currY))
                    } else if inDay {
                        let prev = points[index - 1]
                        let denom = max(prev.altitudeDeg - curr.altitudeDeg, 0.0001)
                        let t = prev.altitudeDeg / denom
                        let crossMin = Double(prev.minutes) + t * Double(curr.minutes - prev.minutes)
                        aboveFill.addLine(to: CGPoint(x: xFor(crossMin), y: horizonY))
                        aboveFill.closeSubpath()
                        inDay = false
                    }
                }
                if inDay, let last = points.last {
                    aboveFill.addLine(to: CGPoint(x: xFor(Double(last.minutes)), y: horizonY))
                    aboveFill.closeSubpath()
                }

                context.fill(
                    aboveFill,
                    with: .linearGradient(
                        Gradient(colors: [
                            palette.accent.opacity(palette.isDark ? 0.28 : 0.22),
                            palette.accent.opacity(0.02)
                        ]),
                        startPoint: CGPoint(x: size.width / 2, y: padTop),
                        endPoint: CGPoint(x: size.width / 2, y: horizonY)
                    )
                )

                context.stroke(
                    curvePath,
                    with: .color(palette.accent.opacity(0.9)),
                    style: StrokeStyle(lineWidth: 1.75, lineCap: .round, lineJoin: .round)
                )

                let sunAltitude = interpolatedAltitude(at: nowMinutes)
                let sunPoint = CGPoint(x: xFor(nowMinutes), y: yFor(sunAltitude))

                let haloRect = CGRect(x: sunPoint.x - 9, y: sunPoint.y - 9, width: 18, height: 18)
                context.fill(
                    Path(ellipseIn: haloRect),
                    with: .color(palette.accent.opacity(sunAltitude >= 0 ? 0.28 : 0.16))
                )

                let orbRect = CGRect(x: sunPoint.x - 4, y: sunPoint.y - 4, width: 8, height: 8)
                context.fill(
                    Path(ellipseIn: orbRect),
                    with: .color(sunAltitude >= 0 ? palette.accent : palette.ink2)
                )
                context.stroke(
                    Path(ellipseIn: orbRect),
                    with: .color(palette.surface),
                    lineWidth: 1.25
                )
            }
            .frame(height: height)

            HStack {
                Text("Dawn")
                Spacer()
                Text("Noon")
                Spacer()
                Text("Dusk")
            }
            .font(.system(size: 10, weight: .medium))
            .tracking(0.6)
            .foregroundStyle(palette.ink3)
            .padding(.horizontal, 6)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Solar altitude curve for today")
    }

    private func interpolatedAltitude(at minutes: Double) -> Double {
        let clamped = min(max(minutes, 0), 1440)
        guard let first = points.first, let last = points.last else { return 0 }
        if clamped <= Double(first.minutes) { return first.altitudeDeg }
        if clamped >= Double(last.minutes) { return last.altitudeDeg }
        for index in 1..<points.count {
            let prev = points[index - 1]
            let curr = points[index]
            if clamped <= Double(curr.minutes) {
                let span = max(Double(curr.minutes - prev.minutes), 1)
                let ratio = (clamped - Double(prev.minutes)) / span
                return prev.altitudeDeg + (curr.altitudeDeg - prev.altitudeDeg) * ratio
            }
        }
        return last.altitudeDeg
    }
}
