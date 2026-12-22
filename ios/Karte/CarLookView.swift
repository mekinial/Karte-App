import SwiftUI
import Shared

/// A car seen from above, front at the top, in its paint colour: the same shapes the Android map
/// draws (CarIcons.kt), so a driver's car looks the same on both phones.
struct CarTopView: View {
    let look: CarLook
    var size: CGFloat = 44

    // Length, width, bonnet, windscreen, roof, rear window (in units of a 46-unit box), corner radius.
    private var shape: (l: CGFloat, w: CGFloat, bonnet: CGFloat, screen: CGFloat, roof: CGFloat, rear: CGFloat, corner: CGFloat) {
        switch look.body {
        case .hatchback: return (35, 18, 9.5, 5.5, 12, 4, 6)
        case .suv: return (41, 20, 10, 5, 17, 3.5, 4.5)
        case .coupe: return (39, 19, 14, 6.5, 7.5, 6, 7)
        case .convertible: return (37, 18.5, 13, 4.5, 11, 0, 7)
        case .wagon: return (42, 18, 11, 5.5, 17.5, 3, 5)
        case .pickup: return (44, 20, 11, 5, 9, 2, 4)
        case .van: return (42, 20, 5, 6, 28, 2, 4.5)
        case .motorbike: return (30, 8, 0, 0, 0, 0, 4)
        default: return (40, 18, 11, 5.5, 10, 4.5, 6)
        }
    }

    var body: some View {
        Canvas { ctx, canvasSize in
            let u = canvasSize.width / 46
            let s = shape
            let paint = Color(hex: look.paint?.hex ?? "#8E959D")
            let glass = Color(red: 0.15, green: 0.19, blue: 0.24)
            let l = s.l * u, w = s.w * u
            let top = (canvasSize.height - l) / 2, left = (canvasSize.width - w) / 2
            let bodyRect = CGRect(x: left, y: top, width: w, height: l)
            ctx.fill(Path(roundedRect: bodyRect.offsetBy(dx: 0, dy: 1.6 * u), cornerRadius: s.corner * u), with: .color(.black.opacity(0.28)))
            if look.body == .motorbike {
                let dark = Color(red: 0.12, green: 0.13, blue: 0.15)
                ctx.fill(Path(roundedRect: CGRect(x: left + 1.8 * u, y: top, width: 4.4 * u, height: 8 * u), cornerRadius: 2 * u), with: .color(dark))
                ctx.fill(Path(roundedRect: CGRect(x: left + 1.4 * u, y: top + l - 9 * u, width: 5.2 * u, height: 9 * u), cornerRadius: 2.4 * u), with: .color(dark))
                let tank = Path(roundedRect: CGRect(x: left, y: top + 6 * u, width: w, height: l - 12 * u), cornerRadius: 3.5 * u)
                ctx.fill(tank, with: .color(paint))
                ctx.stroke(tank, with: .color(.black.opacity(0.35)), lineWidth: 0.9 * u)
                ctx.fill(Path(roundedRect: CGRect(x: left + w / 2 - 7.5 * u, y: top + 8 * u, width: 15 * u, height: 1.6 * u), cornerRadius: 0.8 * u), with: .color(dark))
                ctx.fill(Path(ellipseIn: CGRect(x: left + w / 2 - 3.6 * u, y: top + 11.4 * u, width: 7.2 * u, height: 7.2 * u)), with: .color(dark))
                return
            }
            let bodyPath = Path(roundedRect: bodyRect, cornerRadius: s.corner * u)
            ctx.fill(bodyPath, with: .color(paint))
            ctx.stroke(bodyPath, with: .color(.black.opacity(0.35)), lineWidth: 0.9 * u)

            let inset = 2.2 * u
            let screenTop = top + s.bonnet * u
            let roofTop = screenTop + s.screen * u
            let roofBottom = roofTop + s.roof * u
            let rearBottom = roofBottom + s.rear * u
            var screen = Path()
            screen.move(to: CGPoint(x: left + inset + 1.2 * u, y: screenTop))
            screen.addLine(to: CGPoint(x: left + w - inset - 1.2 * u, y: screenTop))
            screen.addLine(to: CGPoint(x: left + w - inset, y: roofTop + 0.4 * u))
            screen.addLine(to: CGPoint(x: left + inset, y: roofTop + 0.4 * u))
            screen.closeSubpath()
            ctx.fill(screen, with: .color(glass))
            if look.body == .convertible {
                ctx.fill(Path(roundedRect: CGRect(x: left + inset, y: roofTop, width: w - 2 * inset, height: roofBottom - roofTop), cornerRadius: 2 * u),
                         with: .color(Color(red: 0.23, green: 0.25, blue: 0.27)))
            } else {
                ctx.fill(Path(roundedRect: CGRect(x: left + inset - 0.6 * u, y: roofTop, width: w - 2 * inset + 1.2 * u, height: roofBottom - roofTop), cornerRadius: 1.6 * u),
                         with: .color(glass))
                ctx.fill(Path(roundedRect: CGRect(x: left + inset + 1.1 * u, y: roofTop + 0.3 * u, width: w - 2 * inset - 2.2 * u, height: roofBottom - roofTop - 0.6 * u), cornerRadius: 1.6 * u),
                         with: .color(paint))
                if s.rear > 0 {
                    ctx.fill(Path(CGRect(x: left + inset + 0.5 * u, y: roofBottom - 0.3 * u, width: w - 2 * inset - 1 * u, height: rearBottom - roofBottom)), with: .color(glass))
                }
            }
            if look.body == .pickup {
                ctx.fill(Path(roundedRect: CGRect(x: left + 1.8 * u, y: rearBottom + 1.2 * u, width: w - 3.6 * u, height: top + l - 1.8 * u - rearBottom - 1.2 * u), cornerRadius: 1.2 * u),
                         with: .color(.black.opacity(0.28)))
            }
            let headlight = Color(red: 1, green: 0.96, blue: 0.76)
            ctx.fill(Path(ellipseIn: CGRect(x: left + 1.4 * u, y: top + 0.6 * u, width: 4 * u, height: 1.8 * u)), with: .color(headlight))
            ctx.fill(Path(ellipseIn: CGRect(x: left + w - 5.4 * u, y: top + 0.6 * u, width: 4 * u, height: 1.8 * u)), with: .color(headlight))
            ctx.fill(Path(CGRect(x: left + 1.4 * u, y: top + l - 2 * u, width: 3.4 * u, height: 1.3 * u)), with: .color(.red))
            ctx.fill(Path(CGRect(x: left + w - 4.8 * u, y: top + l - 2 * u, width: 3.4 * u, height: 1.3 * u)), with: .color(.red))
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// "On the map": the shape and colour other drivers see your car in. Both start as what your car's
/// name suggests; `body` and `paint` hold what you picked (nil: not picked).
struct CarLookSection: View {
    let car: String
    @Binding var pickedBody: CarBody?
    @Binding var pickedPaint: CarPaint?
    /// Grows with large text, so "Hatchback" isn't cut in two.
    @ScaledMetric(relativeTo: .caption2) private var boxWidth: CGFloat = 76

    private var look: CarLook { MyCarLook.shared.resolve(car: car, body: pickedBody, paint: pickedPaint) }

    var body: some View {
        Section(header: Text("On the map"), footer: Text("Other drivers see your car in this shape and colour.")) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(MyCarLook.shared.bodies, id: \.self) { b in
                        let selected = b == look.body
                        Button {
                            pickedBody = b
                        } label: {
                            VStack(spacing: 2) {
                                CarTopView(look: CarLook(body: b, paint: look.paint))
                                Text(b.label).font(.caption2).multilineTextAlignment(.center).lineLimit(2)
                            }
                            .frame(width: boxWidth)
                            .frame(minHeight: 84)
                            .background(RoundedRectangle(cornerRadius: 12).fill(selected ? Color.accentColor.opacity(0.18) : Color(.secondarySystemBackground)))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? Color.accentColor : .clear, lineWidth: 2))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(b.label)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
                .padding(.vertical, 4)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(MyCarLook.shared.paints, id: \.self) { p in
                        let selected = p == look.paint
                        Button {
                            pickedPaint = p
                        } label: {
                            Circle()
                                .fill(Color(hex: p.hex))
                                .overlay(Circle().stroke(selected ? Color.accentColor : Color.black.opacity(0.2), lineWidth: selected ? 3 : 1))
                                .frame(width: 34, height: 34)
                                .frame(width: 48, height: 48)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(p.label)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
            }
            if pickedBody != nil || pickedPaint != nil {
                Button("Go by my car's name") {
                    pickedBody = nil
                    pickedPaint = nil
                }
            }
        }
    }
}

extension Color {
    /// A colour from "#RRGGBB", as the shared code gives car paints.
    init(hex: String) {
        let v = UInt32(hex.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) ?? 0x8E959D
        self.init(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255)
    }
}
