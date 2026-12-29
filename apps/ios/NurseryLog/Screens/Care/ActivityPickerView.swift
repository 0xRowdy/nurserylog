import NurseryLogCore
import SwiftUI

struct ActivityPickerView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    var body: some View {
        SheetScaffold("Log an activity") {
            let isLarge = typeSize.isAccessibilitySize
            let tile = isLarge ? AnyLayout(HStackLayout(spacing: Spacing.controls)) : AnyLayout(VStackLayout(spacing: 9))
            LazyVGrid(columns: Array(repeating: GridItem(spacing: 9, alignment: .top), count: isLarge ? 1 : verticalSizeClass == .compact ? 6 : 3), spacing: 9) {
                ForEach(Kind.allCases, id: \.self) { kind in
                    Button { app.log(kind) } label: {
                        tile {
                            SymbolBadge(tone: kind.tone, size: 46) { CareIcon(kind) }
                            FittingText(kind.label)
                                .type(.figtree(isNarrow ? 13.6 : 14.9, 720, lineHeight: 1.25))
                                .multilineTextAlignment(isLarge ? .leading : .center)
                        }
                        .padding(.vertical, 9)
                        .frame(maxWidth: .infinity, minHeight: 90, alignment: isLarge ? .leading : .center)
                        .contentShape(.rect)
                    }
                    .buttonStyle(PressedScaleStyle())
                    .accessibilityIdentifier("pick-\(kind.rawValue)")
                }
            }
        }
    }
}
