import SwiftUI

/// The bundled font and icon licenses. Push it from a navigation stack.
struct LicensesView: View {
    private let licenses = (Bundle.main.urls(forResourcesWithExtension: "txt", subdirectory: "licenses") ?? [])
        .sorted { $0.lastPathComponent < $1.lastPathComponent }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: Spacing.section) {
                ForEach(licenses, id: \.self) { url in
                    Text((try? String(contentsOf: url, encoding: .utf8)) ?? "").type(.small).textSelection(.enabled)
                }
            }
            .padding(Spacing.gutter)
        }
        .background(Palette.bg)
        .fadesBehindTabBar()
        .navigationTitle("Open-source licenses")
        .navigationBarTitleDisplayMode(.inline)
    }
}
