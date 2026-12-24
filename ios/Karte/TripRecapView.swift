import Shared
import SwiftUI

/// The shareable trip picture (see TripRecap.kt), drawn in SwiftUI to the same 1080 × 1350 layout as
/// Android's TripRecapImage.kt: the route on a dark green card, the name and date, the figures and
/// "Driven together with Karte".
struct TripRecapPicture: View {
    let recap: TripRecap

    private static let green = Color(red: 0x2B / 255, green: 0xD4 / 255, blue: 0x6E / 255)
    private static let ivory = Color(red: 0xED / 255, green: 0xE8 / 255, blue: 0xD8 / 255)
    private static let dark = Color(red: 0x0B / 255, green: 0x3D / 255, blue: 0x1E / 255)

    var body: some View {
        let c = TripRecap.companion
        let w = CGFloat(c.WIDTH), h = CGFloat(c.HEIGHT)
        let left = CGFloat(c.MAP_LEFT), top = CGFloat(c.MAP_TOP)
        let mapW = CGFloat(c.MAP_WIDTH), mapH = CGFloat(c.MAP_HEIGHT)
        ZStack(alignment: .topLeading) {
            LinearGradient(
                colors: [Color(red: 0x1B / 255, green: 0x46 / 255, blue: 0x32 / 255), Color(red: 0x0A / 255, green: 0x1A / 255, blue: 0x12 / 255)],
                startPoint: .top,
                endPoint: .bottom
            )
            VStack(alignment: .leading, spacing: 14) {
                Text(recap.title)
                    .font(Brand.recap(66))
                    .lineLimit(1)
                    .minimumScaleFactor(0.65)
                    .foregroundStyle(Self.ivory)
                Text(recap.dateText)
                    .font(.system(size: 36))
                    .foregroundStyle(.white.opacity(0.7))
            }
            .frame(width: w - 180, alignment: .leading)
            .offset(x: 90, y: 70)

            RoundedRectangle(cornerRadius: 40)
                .fill(.white.opacity(0.12))
                .frame(width: mapW + 140, height: mapH + 120)
                .offset(x: left - 70, y: top - 60)
            Canvas { ctx, _ in
                ctx.stroke(Self.path(recap.route), with: .color(.white.opacity(0.33)), style: Self.line(12))
                if recap.driven.count >= 2 {
                    ctx.stroke(Self.path(recap.driven), with: .color(Self.dark), style: Self.line(26))
                    ctx.stroke(Self.path(recap.driven), with: .color(Self.green), style: Self.line(16))
                }
                if let s = recap.start { Self.dot(ctx, s, Self.green) }
                if let f = recap.finish {
                    Self.dot(ctx, f, .white)
                    ctx.draw(Text(Image(systemName: KarteIcon.flag.symbol)).font(.system(size: 40)).foregroundColor(Self.ivory), at: CGPoint(x: CGFloat(f.x) + 46, y: CGFloat(f.y) - 2))
                }
            }
            .frame(width: w, height: h)

            VStack(alignment: .leading, spacing: 34) {
                Text(recap.trip.headline)
                    .font(Brand.recap(44))
                    .lineLimit(2)
                    .foregroundStyle(Self.ivory)
                HStack(spacing: 20) {
                    ForEach(Array(zip(recap.statValues, recap.statLabels)), id: \.1) { value, label in
                        VStack(spacing: 10) {
                            Text(value)
                                .font(Brand.recap(50))
                                .lineLimit(1)
                                .minimumScaleFactor(0.5)
                                .foregroundStyle(Self.ivory)
                            Text(label)
                                .font(.system(size: 28))
                                .foregroundStyle(.white.opacity(0.7))
                        }
                        .frame(maxWidth: .infinity, minHeight: 170)
                        .background(.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 28))
                    }
                }
            }
            .frame(width: w - 180, alignment: .leading)
            .offset(x: 90, y: top + mapH + 60 + 50)

            HStack(spacing: 10) {
                ForEach(0..<3, id: \.self) { _ in Circle().fill(Self.green).frame(width: 20, height: 20) }
                Text(TripRecap.companion.FOOTER)
                    .font(.system(size: 34, weight: .bold))
                    .foregroundStyle(Self.ivory)
                    .padding(.leading, 6)
            }
            .offset(x: 92, y: h - 104)
        }
        .frame(width: w, height: h)
        .environment(\.colorScheme, .dark)
    }

    private static func path(_ points: [DrawPoint]) -> Path {
        Path { p in
            for (i, pt) in points.enumerated() {
                let c = CGPoint(x: CGFloat(pt.x), y: CGFloat(pt.y))
                if i == 0 { p.move(to: c) } else { p.addLine(to: c) }
            }
        }
    }

    private static func line(_ width: CGFloat) -> StrokeStyle {
        StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round)
    }

    private static func dot(_ ctx: GraphicsContext, _ p: DrawPoint, _ fill: Color) {
        let c = CGPoint(x: CGFloat(p.x), y: CGFloat(p.y))
        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 17, y: c.y - 17, width: 34, height: 34)), with: .color(dark))
        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 11, y: c.y - 11, width: 22, height: 22)), with: .color(fill))
    }
}

/// A small preview of the trip picture and the button that shares it (Instagram, WhatsApp, Photos…).
struct RecapShare: View {
    let state: ConvoyState
    @State private var picture: UIImage?

    var body: some View {
        if let recap = TripRecap.companion.of(state: state, dateText: Self.today()) {
            HStack(spacing: 12) {
                if let picture {
                    Image(uiImage: picture)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 96, height: 120)
                        .clipShape(Brand.control)
                        .accessibilityLabel("Trip recap picture")
                }
                VStack(alignment: .leading, spacing: 6) {
                    Text("Trip recap").font(Brand.title(17))
                    Text("A picture of the drive to post or send to the group.")
                        .font(.subheadline)
                        .foregroundStyle(Brand.quietText)
                        .fixedSize(horizontal: false, vertical: true)
                    if let picture {
                        ShareLink(
                            item: Image(uiImage: picture),
                            message: Text(recap.shareText),
                            preview: SharePreview("Trip recap", image: Image(uiImage: picture))
                        ) {
                            Text("Share recap").frame(minHeight: 28)
                        }
                        // Tonal, as on Android: "Back to meets" stays the one filled button on this screen.
                        .buttonStyle(MainButtonStyle(fill: Brand.soft, ink: Brand.onSoft))
                    }
                }
            }
            .task(id: recap.trip) {
                let renderer = ImageRenderer(content: TripRecapPicture(recap: recap))
                renderer.scale = 1
                picture = renderer.uiImage
            }
        }
    }

    private static func today() -> String {
        let f = DateFormatter()
        f.dateFormat = "EEE d MMM yyyy"
        return f.string(from: Date())
    }
}
