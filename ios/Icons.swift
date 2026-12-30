import SwiftUI

/// Android uygulamasindaki tek renkli kontur ikonlarinin aynisi (24x24 cizim alani).
enum G { case close, check, check2, clock, pin, lock, edit, reply, trash, clip, mic, image, video, music, doc, copy, block, play, pause, warn, chat, group, info, up, rec, phone, phoneOff, camera, cameraOff, speaker, ear, bluetooth, headset, screen, micOff, flip, status, community, plus, poll, star, starOn, qr, loc, download }

struct Ic: View {
    let ic: G
    var size: CGFloat = 22
    var color: Color = .primary

    init(_ ic: G, _ size: CGFloat = 22, _ color: Color = .primary) {
        self.ic = ic
        self.size = size
        self.color = color
    }

    var body: some View {
        let paths = iconPaths(ic, size / 24)
        ZStack {
            paths.stroke.stroke(color, style: StrokeStyle(lineWidth: 1.8 * size / 24, lineCap: .round, lineJoin: .round))
            paths.fill.fill(color)
        }
        .frame(width: size, height: size)
    }
}

private func iconPaths(_ ic: G, _ u: CGFloat) -> (stroke: Path, fill: Path) {
    var s = Path()
    var f = Path()
    func P(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * u, y: y * u) }
    func R(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat) -> CGRect { CGRect(x: x * u, y: y * u, width: w * u, height: h * u) }
    switch ic {
    case .close:
        s.move(to: P(6, 6)); s.addLine(to: P(18, 18))
        s.move(to: P(18, 6)); s.addLine(to: P(6, 18))
    case .check:
        s.move(to: P(5, 12.5)); for p in [P(10, 17.5), P(19, 7)] { s.addLine(to: p) }
    case .check2:
        s.move(to: P(2.5, 12.5)); for p in [P(7, 17), P(15.5, 7.5)] { s.addLine(to: p) }
        s.move(to: P(11, 14)); for p in [P(13, 16.5), P(21.5, 7.5)] { s.addLine(to: p) }
    case .clock:
        s.addEllipse(in: R(3.5, 3.5, 17, 17))
        s.move(to: P(12, 7)); for p in [P(12, 12), P(15.5, 14)] { s.addLine(to: p) }
    case .pin:
        s.move(to: P(8, 3)); for p in [P(16, 3), P(14.5, 10), P(18, 13), P(6, 13), P(9.5, 10)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(12, 13)); s.addLine(to: P(12, 21))
    case .lock:
        s.addRoundedRect(in: R(5, 11, 14, 10), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(8, 11))
        s.addLine(to: P(8, 8))
        s.addArc(center: P(12, 8), radius: 4 * u, startAngle: .degrees(180), endAngle: .degrees(360), clockwise: false)
        s.addLine(to: P(16, 11))
    case .edit:
        s.move(to: P(4, 20)); for p in [P(4, 16), P(15, 5), P(19, 9), P(8, 20)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(13, 7)); s.addLine(to: P(17, 11))
    case .reply:
        s.move(to: P(10, 6)); for p in [P(4, 12), P(10, 18)] { s.addLine(to: p) }
        s.move(to: P(4, 12))
        s.addLine(to: P(14, 12))
        s.addCurve(to: P(20, 19), control1: P(19, 12), control2: P(20, 15))
    case .trash:
        s.move(to: P(4, 7)); s.addLine(to: P(20, 7))
        s.move(to: P(6, 7)); for p in [P(7, 20), P(17, 20), P(18, 7)] { s.addLine(to: p) }
        s.move(to: P(9, 7)); for p in [P(9, 4), P(15, 4), P(15, 7)] { s.addLine(to: p) }
        s.move(to: P(10, 11)); s.addLine(to: P(10, 16))
        s.move(to: P(14, 11)); s.addLine(to: P(14, 16))
    case .clip:
        s.move(to: P(17, 10))
        s.addLine(to: P(10.5, 16.5))
        s.addCurve(to: P(7.5, 13.5), control1: P(8.5, 18.5), control2: P(5.5, 15.5))
        s.addLine(to: P(14.5, 6.5))
        s.addCurve(to: P(18, 10), control1: P(17, 4), control2: P(20.5, 7.5))
        s.addLine(to: P(11.5, 16.5))
    case .mic:
        s.addRoundedRect(in: R(9, 3, 6, 11), cornerSize: CGSize(width: 3 * u, height: 3 * u))
        s.move(to: P(5, 11))
        s.addCurve(to: P(19, 11), control1: P(5, 18), control2: P(19, 18))
        s.move(to: P(12, 17.5)); s.addLine(to: P(12, 21))
        s.move(to: P(9, 21)); s.addLine(to: P(15, 21))
    case .micOff:
        s.addRoundedRect(in: R(9, 3, 6, 11), cornerSize: CGSize(width: 3 * u, height: 3 * u))
        s.move(to: P(5, 11))
        s.addCurve(to: P(19, 11), control1: P(5, 18), control2: P(19, 18))
        s.move(to: P(12, 17.5)); s.addLine(to: P(12, 21))
        s.move(to: P(4, 4)); s.addLine(to: P(20, 20))
    case .image:
        s.addRoundedRect(in: R(3, 4, 18, 16), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.addEllipse(in: R(7, 8, 3, 3))
        s.move(to: P(3.5, 18)); for p in [P(9, 13), P(13, 17), P(16, 14), P(20.5, 18)] { s.addLine(to: p) }
    case .video:
        s.addRoundedRect(in: R(3, 6, 13, 12), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(16, 10)); for p in [P(21, 7), P(21, 17), P(16, 14)] { s.addLine(to: p) }; s.closeSubpath()
    case .music:
        s.move(to: P(9, 18)); for p in [P(9, 5), P(19, 3), P(19, 16)] { s.addLine(to: p) }
        s.addEllipse(in: R(4, 15.5, 5, 5))
        s.addEllipse(in: R(14, 13.5, 5, 5))
    case .doc:
        s.move(to: P(6, 3)); for p in [P(14, 3), P(19, 8), P(19, 21), P(6, 21)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(14, 3)); for p in [P(14, 8), P(19, 8)] { s.addLine(to: p) }
        s.move(to: P(9, 13)); s.addLine(to: P(16, 13))
        s.move(to: P(9, 17)); s.addLine(to: P(16, 17))
    case .copy:
        s.addRoundedRect(in: R(9, 9, 11, 12), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(15, 9)); for p in [P(15, 4), P(4, 4), P(4, 15), P(9, 15)] { s.addLine(to: p) }
    case .block:
        s.addEllipse(in: R(3.5, 3.5, 17, 17))
        s.move(to: P(6, 6)); s.addLine(to: P(18, 18))
    case .play:
        f.move(to: P(8, 5)); for p in [P(19, 12), P(8, 19)] { f.addLine(to: p) }; f.closeSubpath()
    case .pause:
        f.addRoundedRect(in: R(6.5, 5, 3.5, 14), cornerSize: CGSize(width: 1 * u, height: 1 * u))
        f.addRoundedRect(in: R(14, 5, 3.5, 14), cornerSize: CGSize(width: 1 * u, height: 1 * u))
    case .warn:
        s.move(to: P(12, 3)); for p in [P(22, 20), P(2, 20)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(12, 9)); s.addLine(to: P(12, 14))
        f.addEllipse(in: R(11.4, 16.4, 1.2, 1.2))
    case .chat:
        s.addRoundedRect(in: R(3, 4, 18, 13), cornerSize: CGSize(width: 3.5 * u, height: 3.5 * u))
        s.move(to: P(8, 17)); for p in [P(8, 21), P(12.5, 17)] { s.addLine(to: p) }
    case .group:
        s.addEllipse(in: R(6, 5, 6, 6))
        s.move(to: P(3, 20))
        s.addCurve(to: P(15, 20), control1: P(3, 12.5), control2: P(15, 12.5))
        s.addEllipse(in: R(14.5, 6.5, 5, 5))
        s.move(to: P(17, 14))
        s.addCurve(to: P(22, 19), control1: P(21, 14), control2: P(22, 17))
    case .info:
        s.addEllipse(in: R(3, 3, 18, 18))
        f.addEllipse(in: R(11.4, 7.2, 1.2, 1.2))
        s.move(to: P(12, 11)); s.addLine(to: P(12, 17))
    case .download:
        s.move(to: P(12, 4)); s.addLine(to: P(12, 15))
        s.move(to: P(6.5, 10)); for p in [P(12, 15.5), P(17.5, 10)] { s.addLine(to: p) }
        s.move(to: P(5, 20)); s.addLine(to: P(19, 20))
    case .up:
        s.move(to: P(12, 19)); s.addLine(to: P(12, 5))
        s.move(to: P(6, 11)); for p in [P(12, 5), P(18, 11)] { s.addLine(to: p) }
    case .rec:
        f.addEllipse(in: R(6, 6, 12, 12))
    case .status:
        s.addEllipse(in: R(3, 3, 18, 18))
        f.addEllipse(in: R(7.5, 7.5, 9, 9))
    case .poll:
        s.move(to: P(5, 6)); s.addLine(to: P(17, 6))
        s.move(to: P(5, 12)); s.addLine(to: P(20, 12))
        s.move(to: P(5, 18)); s.addLine(to: P(11, 18))
    case .star:
        s.move(to: P(12, 3)); for p in [P(14.8, 9), P(21, 9.6), P(16.3, 13.8), P(17.8, 20), P(12, 16.8), P(6.2, 20), P(7.7, 13.8), P(3, 9.6), P(9.2, 9)] { s.addLine(to: p) }; s.closeSubpath()
    case .starOn:
        f.move(to: P(12, 3)); for p in [P(14.8, 9), P(21, 9.6), P(16.3, 13.8), P(17.8, 20), P(12, 16.8), P(6.2, 20), P(7.7, 13.8), P(3, 9.6), P(9.2, 9)] { f.addLine(to: p) }; f.closeSubpath()
    case .qr:
        s.addRoundedRect(in: R(4, 4, 6, 6), cornerSize: CGSize(width: 1 * u, height: 1 * u))
        s.addRoundedRect(in: R(14, 4, 6, 6), cornerSize: CGSize(width: 1 * u, height: 1 * u))
        s.addRoundedRect(in: R(4, 14, 6, 6), cornerSize: CGSize(width: 1 * u, height: 1 * u))
        f.addRoundedRect(in: R(14, 14, 2.5, 2.5), cornerSize: CGSize(width: 0.5 * u, height: 0.5 * u))
        f.addRoundedRect(in: R(17.5, 17.5, 2.5, 2.5), cornerSize: CGSize(width: 0.5 * u, height: 0.5 * u))
    case .loc:
        s.move(to: P(12, 21)); for p in [P(5.5, 12), P(7, 6), P(12, 3), P(17, 6), P(18.5, 12)] { s.addLine(to: p) }; s.closeSubpath()
        s.addEllipse(in: R(9.5, 7.5, 5, 5))
    case .plus:
        s.move(to: P(12, 5)); s.addLine(to: P(12, 19))
        s.move(to: P(5, 12)); s.addLine(to: P(19, 12))
    case .community:
        s.addEllipse(in: R(9.4, 4.4, 5.2, 5.2))
        s.addEllipse(in: R(3.3, 7.8, 4.4, 4.4))
        s.addEllipse(in: R(16.3, 7.8, 4.4, 4.4))
        s.move(to: P(7, 20))
        s.addCurve(to: P(17, 20), control1: P(7, 13), control2: P(17, 13))
        s.move(to: P(2, 18))
        s.addCurve(to: P(6.5, 14), control1: P(2, 14), control2: P(5, 13.5))
        s.move(to: P(22, 18))
        s.addCurve(to: P(17.5, 14), control1: P(22, 14), control2: P(19, 13.5))
    case .phone:
        s.move(to: P(6.5, 3.5))
        s.addLine(to: P(9.5, 3.5))
        s.addLine(to: P(11, 8))
        s.addLine(to: P(9, 9.5))
        s.addCurve(to: P(14.5, 15), control1: P(10, 12), control2: P(12, 14))
        s.addLine(to: P(16, 13))
        s.addLine(to: P(20.5, 14.5))
        s.addLine(to: P(20.5, 17.5))
        s.addCurve(to: P(17.5, 20.5), control1: P(20.5, 19), control2: P(19, 20.5))
        s.addCurve(to: P(3.5, 6.5), control1: P(10, 20), control2: P(4, 14))
        s.addCurve(to: P(6.5, 3.5), control1: P(3.5, 5), control2: P(5, 3.5))
    case .phoneOff:
        s.move(to: P(2, 14))
        s.addCurve(to: P(22, 14), control1: P(8, 9), control2: P(16, 9))
        s.addLine(to: P(21, 17.5))
        s.addLine(to: P(17, 16.5))
        s.addLine(to: P(16.5, 13.5))
        s.addCurve(to: P(7.5, 13.5), control1: P(14, 12.5), control2: P(10, 12.5))
        s.addLine(to: P(7, 16.5))
        s.addLine(to: P(3, 17.5))
        s.closeSubpath()
    case .camera:
        s.addRoundedRect(in: R(3, 6, 13, 12), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(16, 10)); for p in [P(21, 7), P(21, 17), P(16, 14)] { s.addLine(to: p) }; s.closeSubpath()
    case .cameraOff:
        s.addRoundedRect(in: R(3, 6, 13, 12), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(16, 10)); for p in [P(21, 7), P(21, 17), P(16, 14)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(3, 3)); s.addLine(to: P(21, 21))
    case .speaker:
        s.move(to: P(4, 9.5)); for p in [P(8, 9.5), P(13, 5), P(13, 19), P(8, 14.5), P(4, 14.5)] { s.addLine(to: p) }; s.closeSubpath()
        s.move(to: P(16, 9))
        s.addCurve(to: P(16, 15), control1: P(18, 11), control2: P(18, 13))
        s.move(to: P(18.5, 6.5))
        s.addCurve(to: P(18.5, 17.5), control1: P(22, 10), control2: P(22, 14))
    case .ear:
        s.addRoundedRect(in: R(8, 2.5, 8, 19), cornerSize: CGSize(width: 3.5 * u, height: 3.5 * u))
        s.move(to: P(10.5, 5.5)); s.addLine(to: P(13.5, 5.5))
        f.addEllipse(in: R(11.4, 17.9, 1.2, 1.2))
    case .bluetooth:
        s.move(to: P(7, 8)); for p in [P(17, 16), P(12, 20), P(12, 4), P(17, 8), P(7, 16)] { s.addLine(to: p) }
    case .headset:
        s.move(to: P(4, 15))
        s.addLine(to: P(4, 12))
        s.addCurve(to: P(20, 12), control1: P(4, 2), control2: P(20, 2))
        s.addLine(to: P(20, 15))
        s.addRoundedRect(in: R(3, 13, 4, 7), cornerSize: CGSize(width: 1.5 * u, height: 1.5 * u))
        s.addRoundedRect(in: R(17, 13, 4, 7), cornerSize: CGSize(width: 1.5 * u, height: 1.5 * u))
    case .screen:
        s.addRoundedRect(in: R(3, 4, 18, 12), cornerSize: CGSize(width: 2 * u, height: 2 * u))
        s.move(to: P(8, 20)); s.addLine(to: P(16, 20))
        s.move(to: P(12, 16)); s.addLine(to: P(12, 20))
        s.move(to: P(9, 11)); for p in [P(12, 8), P(15, 11)] { s.addLine(to: p) }
    case .flip:
        s.move(to: P(4, 12))
        s.addCurve(to: P(13, 4), control1: P(4, 7), control2: P(8, 4))
        s.addLine(to: P(18, 4))
        s.move(to: P(15, 1.5)); for p in [P(18, 4), P(15, 6.5)] { s.addLine(to: p) }
        s.move(to: P(20, 12))
        s.addCurve(to: P(11, 20), control1: P(20, 17), control2: P(16, 20))
        s.addLine(to: P(6, 20))
        s.move(to: P(9, 17.5)); for p in [P(6, 20), P(9, 22.5)] { s.addLine(to: p) }
    }
    return (s, f)
}
