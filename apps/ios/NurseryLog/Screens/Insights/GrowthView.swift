import NurseryLogCore
import SwiftUI

struct GrowthView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    let entries: [Entry]
    let units: Units
    let now: Milliseconds

    var body: some View {
        let history = entries.filter { $0.kind == .growth && $0.start <= now }
        VStack(alignment: .leading, spacing: 0) {
            Button("Log growth", icon: .plus) { app.log(.growth) }
                .buttonStyle(.compact(.primary))
                .padding(.bottom, 20)
            GrowthPanel(history: history, units: units)
            if !history.isEmpty {
                Text("Measurements").type(.insightHeading).accessibilityAddTraits(.isHeader).padding(.top, 28).padding(.bottom, 8)
                PagedRows(data: history, id: \.id, more: "Show older entries", row: row)
            }
        }
    }

    private func row(_ entry: Entry) -> some View {
        let date = Format.fullDate(entry.start, calendar) + " · " + Format.time(entry.start, calendar)
        let note = entry.note ?? ""
        return Button { app.edit(entry) } label: {
            HStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(date).type(.figtree(16, 720, lineHeight: 1.4))
                    Group {
                        Text(growthText(entry, units))
                        if !note.isEmpty { Text(note) }
                    }
                    .type(.figtree(16, lineHeight: 1.4))
                    .foregroundStyle(Palette.muted)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                Glyph(.chevronRight, size: 19).foregroundStyle(Palette.muted)
            }
            .padding(.vertical, Spacing.stack)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel([date, growthText(entry, units), note, session.authors(of: entry)].filter { !$0.isEmpty }.joined(separator: ", "))
        .accessibilityIdentifier("entry-row")
    }
}

private struct GrowthPoint {
    let date: Milliseconds
    let value: Double
}

private struct GrowthPanel: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    /// Newest first.
    let history: [Entry]
    let units: Units

    var body: some View {
        let measure = app.insights.measure ?? Measure.allCases.first { measure in history.first.map { measure.value(in: $0) != nil } ?? false } ?? .weightG
        let points = history.reversed().compactMap { entry in
            measure.value(in: entry).map { GrowthPoint(date: entry.start, value: $0) }
        }
        VStack(alignment: .leading, spacing: 0) {
            Choices(
                "Growth measurement", options: [(.weightG, "Weight"), (.lengthCm, "Length"), (.headCm, "Head")],
                selection: Binding { measure } set: { app.insights.measure = $0 }, showsTitle: false, spokenNames: [.headCm: Measure.headCm.label]
            )
            if let first = points.first, let last = points.last {
                VStack(alignment: .leading, spacing: 2) {
                    Text(measure.label + " · " + Format.fullDate(last.date, calendar)).type(.readingHeading).foregroundStyle(Palette.muted)
                    Text(measure.text(last.value, units)).type(.reading)
                }
                .accessibilityElement(children: .combine)
                .padding(.top, Spacing.section)
                if first.date == last.date {
                    Text("Log another measurement later to see the change over time.")
                        .type(.insightNote)
                        .foregroundStyle(Palette.muted)
                        .padding(.top, 16)
                } else {
                    let unit = measure == .weightG ? Format.weightUnit(units) : Format.lengthUnit(units)
                    Text("\(measure.label) (\(unit))").type(.caption).foregroundStyle(Palette.muted).padding(.vertical, Spacing.section)
                    GrowthChart(
                        title: "\(measure.label) in \(unit). \(Format.plural(points.count, "measurement")), listed below.",
                        measure: measure, points: points, units: units)
                }
            } else {
                Text(measure.label).type(.insightHeading).accessibilityAddTraits(.isHeader).padding(.top, 28)
                Text("Log \(measure.label.lowercased()) to start this chart.").foregroundStyle(Palette.muted).padding(.top, 7).padding(.bottom, 6)
            }
        }
        .panel(padding: Spacing.stack)
    }
}

private struct GrowthChart: View {
    @Environment(\.calendar) private var calendar
    let title: String
    let measure: Measure
    /// Oldest first, on at least two dates.
    let points: [GrowthPoint]
    let units: Units

    var body: some View {
        let values = points.map {
            measure == .weightG ? Format.weightToChart($0.value, units) : Format.lengthToDisplay($0.value, units, places: nil)
        }
        let axis = computeAxis(values)
        let first = points[0].date
        let last = points[points.count - 1].date
        let color = Kind.growth.tone.foreground
        ChartFrame(title: title, axis: axis) {
            GeometryReader { plot in
                let places = zip(points, values).map { point, value in
                    CGPoint(
                        x: plot.size.width * Double(point.date - first) / Double(last - first),
                        y: plot.size.height * (1 - axis.percent(value) / 100))
                }
                Path { $0.addLines(places) }
                    .stroke(color, style: StrokeStyle(lineWidth: 2.5, lineJoin: .round))
                    .accessibilityHidden(true)
                ForEach(points.indices, id: \.self) { index in
                    Circle()
                        .fill(color)
                        .stroke(Palette.paper, lineWidth: 1.5)
                        .frame(width: 9, height: 9)
                        .frame(width: 44, height: 44)
                        .contentShape(.accessibility, .rect)
                        .accessibilityElement()
                        .accessibilityLabel(Format.fullDate(points[index].date, calendar))
                        .accessibilityValue(measure.text(points[index].value, units))
                        // VoiceOver would otherwise start at the highest point.
                        .accessibilitySortPriority(Double(-index))
                        .position(places[index])
                }
            }
        } labels: {
            HStack {
                Text(Format.shortDate(first, calendar))
                Spacer(minLength: 8)
                Text(Format.shortDate(last, calendar))
            }
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .type(.caption, maxScale: maxChartTextScale)
            .foregroundStyle(Palette.muted)
            .accessibilityHidden(true)
        }
    }
}
