import NurseryLogCore
import SwiftUI

/// Text inside a chart stops growing here, where its values and dates still fit beside each other.
let maxChartTextScale: CGFloat = 1.5

/// Grid lines with their values on the left, a plot drawn over them and labels below it.
struct ChartFrame<Plot: View, Labels: View>: View {
    @ScaledMetric private var scale = 1.0
    /// What VoiceOver calls the chart.
    let title: String
    let axis: ChartAxis
    @ViewBuilder let plot: Plot
    @ViewBuilder let labels: Labels

    var body: some View {
        Grid(horizontalSpacing: 6, verticalSpacing: 10 * max(1, min(scale, maxChartTextScale))) {
            GridRow {
                ticks { tick in
                    Text(tick, format: .number.precision(.fractionLength(0...3)))
                        .type(.figtree(12, 600), maxScale: maxChartTextScale)
                        .foregroundStyle(Palette.muted)
                        .fixedSize()
                }
                .frame(minWidth: 32, alignment: .trailing)
                .fixedSize(horizontal: true, vertical: false)
                ZStack {
                    ticks { _ in Hairline() }
                    plot
                }
            }
            .frame(height: 160)
            GridRow {
                Color.clear.frame(width: 0, height: 0)
                labels
            }
        }
        .padding(.trailing, 6)
        // Time runs to the right in every language.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
        .accessibilityIdentifier("chart")
    }

    private func ticks(_ row: @escaping (Double) -> some View) -> some View {
        VStack(alignment: .trailing, spacing: 0) {
            ForEach(axis.ticks.reversed(), id: \.self) { tick in
                row(tick).frame(height: 0)
                if tick != axis.ticks.first { Spacer(minLength: 0) }
            }
        }
        .accessibilityHidden(true)
    }
}
