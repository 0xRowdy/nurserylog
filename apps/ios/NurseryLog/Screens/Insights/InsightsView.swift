import NurseryLogCore
import SwiftUI

/// Trends, Growth and Report. `AppModel.insightsPage` holds the selected page.
struct InsightsView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    /// Moves with the journal and the minute, never with the seconds, because the pages read the whole journal.
    @State private var now = Date.now.ms
    @State private var position = ScrollPosition(edge: .top)

    var body: some View {
        @Bindable var app = app
        Screen(title) {
            Choices(
                "Insights", options: [(.trends, "Trends"), (.growth, "Growth"), (.report, "Report")],
                selection: $app.insightsPage, showsTitle: false, track: Palette.line, identifier: "insights"
            )
            .padding(.bottom, 22)
            if let state = session.state {
                switch app.insightsPage {
                case .trends: TrendsView(entries: state.entries, units: state.baby.units, now: now)
                case .growth: GrowthView(entries: state.entries, units: state.baby.units, now: now)
                case .report: ReportView(entries: state.entries, baby: state.baby, now: now)
                }
            }
        }
        .scrollPosition($position)
        .onChange(of: app.insightsVisit) { position.scrollTo(edge: .top) }
        .onChange(of: app.minute) { now = Date.now.ms }
        .onChange(of: session.state?.entries) { now = Date.now.ms }
    }

    private var title: String {
        switch app.insightsPage {
        case .trends: "Trends"
        case .growth: "Growth"
        case .report: "Pediatrician report"
        }
    }
}

extension DynamicTypeSize {
    /// Whether a label and its value no longer share a row.
    func stacksRows(isNarrow: Bool) -> Bool { self >= (isNarrow ? .xLarge : .xxxLarge) }
}

/// Side by side, or stacked when the text is large.
struct ReflowRow<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    var alignment = VerticalAlignment.center
    var spacing = Spacing.icon
    @ViewBuilder let content: Content

    var body: some View {
        let layout = typeSize.stacksRows(isNarrow: isNarrow)
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: spacing)) : AnyLayout(HStackLayout(alignment: alignment, spacing: spacing))
        layout { content }
    }
}

/// Columns as wide as the page allows. The ideal width gives every column the room of the widest,
/// so `ViewThatFits` can tell whether each content fits in its own column.
struct EqualColumns: Layout {
    var spacing: CGFloat = 0

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let count = CGFloat(subviews.count)
        let widest = subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        let width = proposal.width ?? widest * count + spacing * (count - 1)
        let column = ProposedViewSize(width: columnWidth(width, count), height: nil)
        return CGSize(width: width, height: subviews.map { $0.sizeThatFits(column).height }.max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let column = columnWidth(bounds.width, CGFloat(subviews.count))
        for (index, subview) in subviews.enumerated() {
            let center = bounds.minX + CGFloat(index) * (column + spacing) + column / 2
            subview.place(at: CGPoint(x: center, y: bounds.minY), anchor: .top, proposal: ProposedViewSize(width: column, height: bounds.height))
        }
    }

    private func columnWidth(_ width: CGFloat, _ count: CGFloat) -> CGFloat { (width - spacing * (count - 1)) / count }
}

/// Rows with a rule below each, 40 at a time. Not lazy: on iOS 26 a lazy stack whose rows differ in height can
/// lay out forever when they change, which freezes the app.
struct PagedRows<Data: RandomAccessCollection, ID: Hashable, Row: View>: View {
    private static var page: Int { 40 }

    @State private var limit = page
    let data: Data
    let id: KeyPath<Data.Element, ID>
    var more = "Show more"
    @ViewBuilder let row: (Data.Element) -> Row

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(data.prefix(limit), id: id) { element in
                row(element)
                Hairline()
            }
            if data.count > limit {
                Button(more) { limit += Self.page }
                    .buttonStyle(.compact(.secondary))
                    .padding(.vertical, 22)
                    .frame(maxWidth: .infinity)
            }
        }
    }
}

/// How VoiceOver reads a total. A dash on its own is easily missed.
func spokenTotal(_ text: String) -> String { text == "—" ? "not logged" : text }

extension TypeStyle {
    static let insightHeading = nunito(19.2, lineHeight: 1.3)
    static let readingHeading = nunito(15.2, lineHeight: 1.3)
    static let reading = figtree(25.6, 720, lineHeight: 1.35)
    static let caption = figtree(14, 600)
    static let insightNote = figtree(14.4, lineHeight: 1.5)
}
