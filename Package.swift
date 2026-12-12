// swift-tools-version:5.9
// Written by tools/release/prepare.sh (ADR-0017). Do not edit by hand: tools/release/publish.sh publishes only
// the Package.swift that prepare.sh writes, with the checksum of the zip that prepare.sh built and kept.
import PackageDescription

let package = Package(
    name: "Teslable",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "Teslable", targets: ["Teslable"]),
    ],
    targets: [
        .binaryTarget(
            name: "Teslable",
            url: "https://github.com/smallmiro/tesla-ble-kmp/releases/download/v1.1.0-beta.1/Teslable.xcframework.zip",
            checksum: "eca70c2a9b0e6a835e13b4d21f2869a3b7798189efaf633ce9b748d028b24b0c"
        ),
    ]
)
