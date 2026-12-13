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
            url: "https://github.com/smallmiro/tesla-ble-kmp/releases/download/v1.1.0/Teslable.xcframework.zip",
            checksum: "9b268ee1d2cf29136e674ec95392d479a441872bb1f2ae6d1e3f1632b75e4cf3"
        ),
    ]
)
