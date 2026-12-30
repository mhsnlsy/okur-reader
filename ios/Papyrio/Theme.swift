import CoreText
import SwiftUI

/// Paper, ink and one brass accent: the same colours as on Android and the Mac.
enum Ink {
    private static func pair(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(UIColor { t in
            let v = t.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1)
        })
    }
    static let paper = pair(0xFAF7F1, 0x131110)
    static let card = pair(0xF1ECE2, 0x211E1B)
    static let accentCard = pair(0xE9DDC6, 0x3A3123)
    static let text = pair(0x231E17, 0xEDE6DA)
    static let soft = pair(0x6F675B, 0xA79F92)
    static let line = pair(0xDCD6CB, 0x37322C)
    static let accent = pair(0x85652F, 0xDDBB80)
}

enum Fonts {
    /// Makes the bundled reading fonts available to the interface.
    static func register() {
        let dir = URL(fileURLWithPath: Bundle.main.bundlePath + "/fonts")
        let files = ((try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []).filter { $0.pathExtension == "ttf" }
        CTFontManagerRegisterFontURLs(files as CFArray, .process, true, nil)
        if #unavailable(iOS 16.0) { UITableView.appearance().backgroundColor = .clear }   // see PaperList
    }
    static func serif(_ size: CGFloat, _ style: Font.TextStyle = .title2) -> Font { .custom("Literata-Bold", size: size, relativeTo: style) }
    /// A preview of a family of the reading settings.
    static func sample(_ family: String, _ size: CGFloat) -> Font {
        switch family {
        case "Literata", "Lora", "Merriweather": return .custom(family + "-Regular", size: size)
        case "Source Sans": return .custom("SourceSans3-Regular", size: size)
        case "Atkinson Hyperlegible": return .custom("AtkinsonHyperlegibleNext-Regular", size: size)
        case "serif": return .system(size: size, design: .serif)
        case "monospace": return .system(size: size, design: .monospaced)
        default: return .system(size: size)
        }
    }
}

struct Pill: View {
    let label: String; let on: Bool; let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(label).font(.subheadline.weight(.medium)).lineLimit(1).padding(.horizontal, 15).frame(height: 36)
                .foregroundColor(on ? Ink.paper : Ink.text)
                .background(Capsule().fill(on ? Ink.text : .clear))
                .overlay(Capsule().stroke(on ? .clear : Ink.line))
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct RoundButton: View {
    let icon: String; let label: String; var accent = false; let action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 18, weight: .medium)).foregroundColor(accent ? Ink.accent : Ink.text).frame(width: 44, height: 44)
                .background(Circle().fill(accent ? Ink.accentCard : Ink.card))
        }.buttonStyle(.plain).accessibilityLabel(label)
    }
}

struct Bar: View {
    let value: Double
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) { Capsule().fill(Ink.text.opacity(0.12)); Capsule().fill(Ink.accent).frame(width: g.size.width * min(max(value, 0), 1)) }
        }.frame(height: 3).accessibilityHidden(true)
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: items, applicationActivities: nil) }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}
struct SharedItem: Identifiable { let id = UUID(); let items: [Any] }

/// The larger screen gets larger covers and a page no wider than a comfortable line.
let onPad = UIDevice.current.userInterfaceIdiom == .pad

/// Half-height sheets where the system has them (iOS 16); full sheets on iOS 15.
struct HalfSheet: ViewModifier {
    var tall = false
    func body(content: Content) -> some View {
        if #available(iOS 16.0, *) { content.presentationDetents(tall || onPad ? [.large] : [.medium, .large]).presentationDragIndicator(.visible) } else { content }
    }
}

/// Forms and lists on the app's own paper instead of the system grey.
struct PaperList: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 16.0, *) { content.scrollContentBackground(.hidden).background(Ink.paper.ignoresSafeArea()) } else { content.background(Ink.paper.ignoresSafeArea()) }
    }
}

/// The amber filter for reading in the evening.
struct WarmFilter: View {
    @EnvironmentObject var store: Store
    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { t in
            let s = store.settings
            let hour = Calendar.current.component(.hour, from: t.date)
            let on = s?.warmMode == "ON" || (s?.warmMode == "EVENING" && (hour >= 19 || hour < 7))
            Color(hex: "#FF8A1E").opacity(on ? 0.30 * (s?.warmth ?? 0) : 0).ignoresSafeArea()
        }.allowsHitTesting(false).accessibilityHidden(true)
    }
}

struct Toast: View {
    @EnvironmentObject var store: Store
    var body: some View {
        if let t = store.toast {
            Text(t).font(.subheadline.weight(.medium)).multilineTextAlignment(.center).foregroundColor(Ink.paper).padding(.horizontal, 18).padding(.vertical, 12)
                .background(RoundedRectangle(cornerRadius: 22).fill(Ink.text)).padding(.horizontal, 24).padding(.bottom, 24)
                .transition(.move(edge: .bottom).combined(with: .opacity)).accessibilityIdentifier("toast")
        }
    }
}
