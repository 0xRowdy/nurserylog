import UIKit

/// The system print dialog for the report. Only one is open at a time.
@MainActor enum ReportPrinter {
    /// Identifies the open dialog, so that a late completion never closes a newer one.
    private static var open: UUID?

    /// Closes the dialog and forgets the report. Runs when access to the journal ends, and at launch: the system
    /// keeps the PDF in the temporary folder, and leaves it there if the app quits while the dialog is open.
    static func cancel() {
        if let open {
            close(open)
            UIPrintInteractionController.shared.dismiss(animated: false)
        }
        // Photos on their way into an entry share this folder. Nothing but printing makes PDFs.
        let files = FileManager.default
        for file in (try? files.contentsOfDirectory(at: files.temporaryDirectory, includingPropertiesForKeys: nil)) ?? []
        where file.pathExtension == "pdf" || file.lastPathComponent == "PrintPreviewPDF" {
            try? files.removeItem(at: file)
        }
    }

    /// A popover at `anchor`, in window coordinates, on iPad, and a sheet on iPhone.
    static func present(_ html: String, from anchor: CGRect) {
        guard open == nil,
              let window = UIApplication.shared.connectedScenes.lazy.compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first else { return }
        let formatter = UIMarkupTextPrintFormatter(markupText: html)
        formatter.perPageContentInsets = UIEdgeInsets(top: 36, left: 36, bottom: 36, right: 36)
        let info = UIPrintInfo.printInfo()
        info.jobName = "Pediatrician report"
        let controller = UIPrintInteractionController.shared
        controller.printInfo = info
        controller.printFormatter = formatter
        let dialog = UUID()
        open = dialog
        if !controller.present(from: anchor, in: window, animated: true, completionHandler: { _, _, _ in close(dialog) }) { close(dialog) }
    }

    private static func close(_ dialog: UUID) {
        guard open == dialog else { return }
        UIPrintInteractionController.shared.printFormatter = nil
        open = nil
    }
}
