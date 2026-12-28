import NurseryLogCore
import Observation

/// Runs one request at a time and keeps its error for the form.
@MainActor @Observable
final class FormRequest {
    private(set) var isBusy = false
    private(set) var error = ""
    /// Tells an error that comes back from one that stayed.
    private(set) var failures = 0
    @ObservationIgnored private var task: Task<Void, Never>?

    func run(_ work: @escaping @MainActor () async throws -> Void) {
        guard !isBusy else { return }
        isBusy = true
        error = ""
        task = Task {
            do { try await work() } catch is CancellationError {} catch {
                self.error = errorMessage(error)
                failures += 1
            }
            isBusy = false
        }
    }

    func cancel() { task?.cancel() }
}
