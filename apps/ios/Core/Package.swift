// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "Core",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [.library(name: "NurseryLogCore", targets: ["NurseryLogCore"])],
    targets: [
        .target(name: "NurseryLogCore"),
        .testTarget(name: "NurseryLogCoreTests", dependencies: ["NurseryLogCore"]),
    ],
    swiftLanguageModes: [.v6]
)
