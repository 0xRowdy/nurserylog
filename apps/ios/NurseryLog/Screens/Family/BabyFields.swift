import NurseryLogCore
import SwiftUI

/// The baby's profile while it is typed. The birth date stays empty until someone picks one.
struct BabyDraft: Equatable {
    var name = ""
    var birthDate: Date?
    var units = Units.us

    init() {}

    init(_ baby: Baby) {
        name = baby.name
        birthDate = Format.startOfDate(baby.birthDate, .current).map(Date.init(ms:))
        units = baby.units
    }

    var baby: Baby {
        Baby(name: name, birthDate: birthDate.map { Format.dateKey($0.ms, .current) } ?? "", units: units)
    }
}

struct BabyFields: View {
    /// January 1, 1900, as on the web.
    private static let earliest = Date(timeIntervalSince1970: -2_208_988_800)

    @Binding var baby: BabyDraft

    var body: some View {
        TextEntryField("Baby’s name", text: $baby.name, prompt: "A nickname works, too", limit: 60)
            .textInputAutocapitalization(.words)
            .autocorrectionDisabled()
            .accessibilityIdentifier("field-baby")
        if let birthDate = Binding($baby.birthDate) {
            DateTimeField("Birth date", date: birthDate, in: Self.earliest...Date.now, components: .date)
                .accessibilityIdentifier("field-birth")
        } else {
            AdaptiveRow {
                Text("Birth date").type(.label).accessibilityHidden(true)
            } trailing: {
                Button("Choose") { baby.birthDate = .now }
                    .buttonStyle(.text)
                    .accessibilityLabel("Choose birth date")
                    .accessibilityIdentifier("field-birth")
            }
            .frame(minHeight: 46)
        }
        SelectRow("Family units", options: [(.us, "US · oz, lb, °F"), (.metric, "Metric · ml, kg, °C")], selection: $baby.units)
    }
}
