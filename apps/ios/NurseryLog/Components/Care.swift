import NurseryLogCore
import SwiftUI

extension Kind {
    var icon: Icon {
        switch self {
        case .feed: .careFeed
        case .diaper: .careDiaper
        case .sleep: .moonStar
        case .pump: .droplets
        case .growth: .ruler
        case .milestone: .bookHeart
        case .note: .stickyNote
        case .tummy: .footprints
        case .visit: .heartPulse
        case .vaccine: .syringe
        case .medicine: .pill
        case .temperature: .thermometer
        }
    }

    var tone: Tone {
        switch self {
        case .feed: .feed
        case .diaper: .diaper
        case .sleep: .sleep
        case .pump, .growth, .tummy: .pump
        case .milestone, .medicine, .vaccine, .temperature, .visit: .rose
        case .note: .neutral
        }
    }
}

struct CareIcon: View {
    private let kind: Kind
    private let size: CGFloat

    init(_ kind: Kind, size: CGFloat = 22) {
        self.kind = kind
        self.size = size
    }

    var body: some View { Glyph(kind.icon, size: size) }
}

#Preview("Activities", traits: .themes) {
    LazyVGrid(columns: [GridItem(.adaptive(minimum: 60))], spacing: Spacing.controls) {
        ForEach(Kind.allCases, id: \.self) { kind in
            SymbolBadge(tone: kind.tone) { CareIcon(kind) }
        }
    }
}
