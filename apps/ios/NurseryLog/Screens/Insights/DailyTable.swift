import NurseryLogCore
import SwiftUI

/// One row per day, or one block per day at accessibility text sizes.
/// Use it with `equatable()`, so that a long report is formatted only when its days change.
struct DailyTable: View, Equatable {
    @Environment(\.calendar) private var calendar
    @Environment(\.dynamicTypeSize) private var typeSize
    let days: [DayTotals]
    let units: Units

    nonisolated static func == (a: Self, b: Self) -> Bool { a.units == b.units && a.days == b.days }

    var body: some View {
        let titles = ["Date", "Feeds", "Bottle intake", "Diapers", "Wet", "Dirty", "Sleep"]
        let rows = days.map { day in
            [
                Format.shortDate(day.date, calendar), count(day.feeds), day.bottleMl > 0 ? Format.volume(day.bottleMl, units) : "—",
                count(day.diapers), count(day.wet), count(day.dirty), day.sleepMs > 0 ? Format.duration(day.sleepMs) : "—",
            ]
        }
        Group {
            if typeSize.isAccessibilitySize { DayBlocks(titles: titles, rows: rows) } else { SidewaysTable(titles: titles, rows: rows) }
        }
        .contentShape(.accessibility, .rect)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Daily care totals")
    }

    private func count(_ value: Int) -> String { value == 0 ? "—" : "\(value)" }
}

private func spokenRow(_ titles: [String], _ cells: [String]) -> String {
    cells[0] + zip(titles, cells).dropFirst().map { ", \($0) \(spokenTotal($1))" }.joined()
}

private struct DayBlocks: View {
    let titles: [String]
    let rows: [[String]]

    var body: some View {
        PagedRows(data: rows.indices, id: \.self) { index in
            let cells = rows[index]
            VStack(alignment: .leading, spacing: 3) {
                Text(cells[0]).type(.figtree(16, 700, lineHeight: 1.4))
                ForEach(titles.indices.dropFirst(), id: \.self) { Text("\(titles[$0]): \(cells[$0])") }
            }
            .type(.figtree(16, lineHeight: 1.4))
            .padding(.vertical, 10)
            .accessibilityElement()
            .accessibilityLabel(spokenRow(titles, cells))
        }
    }
}

/// Comes to rest only where a column begins. Otherwise 10.85 could stay cut to 0.85 beside the date.
/// Without any stops it scrolls freely.
private struct ColumnStops: ScrollTargetBehavior {
    let stops: [CGFloat]

    func updateTarget(_ target: inout ScrollTarget, context: TargetContext) {
        target.rect.origin.x = nearest(to: target.rect.minX)
    }

    func nearest(to x: CGFloat) -> CGFloat { stops.min { abs($0 - x) < abs($1 - x) } ?? x }
}

private struct SidewaysScroll: Equatable {
    var x: CGFloat = 0
    var visible: CGFloat = 0
}

/// Scrolls sideways when it is wider than the page. A lazy stack inside a sideways scroll view would load
/// every row, so the rows stay in the page and an empty scroll view on top of them only moves them.
private struct SidewaysTable: View {
    @State private var scroll = SidewaysScroll()
    @State private var position = ScrollPosition(edge: .leading)
    @State private var widths: [CGFloat]
    private let titles: [String]
    private let rows: [[String]]
    /// The values of each column with every digit as 0. Digits are equally wide, so these few include the widest.
    private let patterns: [Set<String>]

    init(titles: [String], rows: [[String]]) {
        self.titles = titles
        self.rows = rows
        patterns = titles.indices.map { column in Set(rows.map { String($0[column].map { $0.isNumber ? "0" : $0 }) }) }
        _widths = State(initialValue: titles.map { _ in 0 })
    }

    var body: some View {
        let natural = widths.reduce(0, +)
        let stretch = natural > 0 ? max(1, scroll.visible / natural) : 1
        let hidden = natural * stretch - scroll.visible - scroll.x
        let columns = widths.dropFirst().dropLast().reduce(into: [0]) { $0.append($0[$0.count - 1] + $1) }
        let end = max(0, natural - scroll.visible)
        // A column too wide to fit beside the date would never show its value at a stop.
        let fits = widths[0] + (widths.dropFirst().max() ?? 0) <= scroll.visible
        let lastColumn = fits ? columns.first { $0 >= end } : nil
        let behavior = ColumnStops(stops: lastColumn.map { last in columns.filter { $0 <= last } } ?? [])
        let width = scroll.visible + (lastColumn ?? end)
        TableRows(titles: titles, rows: rows, widths: widths.map { $0 * stretch })
            .frame(width: max(natural * stretch, width))
            .offset(x: -scroll.x)
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
            .coordinateSpace(.named(tableSpace))
            .clipped()
            .background { sizes.hidden() }
            .overlay(alignment: .trailing) {
                LinearGradient(colors: [Palette.paper.opacity(0), Palette.paper], startPoint: .leading, endPoint: .trailing)
                    .frame(width: 24)
                    .opacity(min(max(hidden / 24, 0), 1))
            }
            .overlay {
                ScrollView(.horizontal) { Color.clear.frame(width: width) }
                    .scrollPosition($position)
                    .scrollTargetBehavior(behavior)
                    .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
                    .scrollIndicatorsFlash(onAppear: true)
                    .onScrollGeometryChange(for: SidewaysScroll.self) {
                        SidewaysScroll(x: $0.contentOffset.x, visible: $0.containerSize.width)
                    } action: { scroll = $1 }
                    .accessibilityHidden(true)
            }
            // Other dates or a turned phone move the columns.
            .onChange(of: behavior.stops) { position.scrollTo(x: behavior.nearest(to: scroll.x)) }
            .environment(\.layoutDirection, .leftToRight)
    }

    private var sizes: some View {
        ZStack {
            ForEach(titles.indices, id: \.self) { column in
                ZStack {
                    Text(titles[column]).type(.tableTitle)
                    ForEach(Array(patterns[column]), id: \.self) { Text($0).type(column == 0 ? .tableTitle : .tableValue) }
                }
                .fixedSize()
                .padding(.trailing, column == 0 ? 7 : 14)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { widths[column] = $0 }
            }
        }
    }
}

private extension TypeStyle {
    static let tableTitle = figtree(15.2, 700)
    static let tableValue = figtree(15.2)
}

private let tableSpace = "daily-table"

private struct TableRows: View {
    let titles: [String]
    let rows: [[String]]
    let widths: [CGFloat]

    /// The rows and the heading are all equally high. On iOS 26 a lazy stack whose rows differ in height can
    /// lay out forever when they change, which freezes the app.
    var body: some View {
        LazyVStack(alignment: .leading, spacing: 0, pinnedViews: .sectionHeaders) {
            Section {
                ForEach(rows.indices, id: \.self) { index in
                    row(rows[index])
                        .type(.tableValue)
                        .accessibilityElement()
                        .accessibilityLabel(spokenRow(titles, rows[index]))
                }
            } header: {
                row(titles)
                    .type(.tableTitle)
                    .foregroundStyle(Palette.muted)
                    // Reaches up behind the navigation bar, or rows would show there again. The table clips the rest.
                    .background(alignment: .bottom) { Palette.paper.frame(height: 240).allowsHitTesting(false) }
                    .accessibilityHidden(true)
            }
        }
    }

    private func row(_ cells: [String]) -> some View {
        HStack(spacing: 0) {
            Text(cells[0])
                .type(.tableTitle)
                .fixedSize()
                .padding(.vertical, 9)
                .frame(width: widths[0], alignment: .leading)
                .background(Palette.paper)
                // Stays in place while the other columns slide under it.
                .visualEffect { date, place in date.offset(x: max(0, -place.frame(in: .named(tableSpace)).minX)) }
                .zIndex(1)
            ForEach(cells.indices.dropFirst(), id: \.self) { column in
                Text(cells[column])
                    .fixedSize()
                    .padding(.trailing, 7)
                    .frame(width: widths[column], alignment: .trailing)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .bottom) { Hairline() }
    }
}
