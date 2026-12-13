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
            url: "https://github.com/smallmiro/tesla-ble-kmp/releases/download/v1.1.0-beta.2/Teslable.xcframework.zip",
            checksum: "6b0f3a80e3cf123f0f6b99681b179622b36b66e45c5c4e2828181d7ebec9ca95"
        ),
    ]
)
