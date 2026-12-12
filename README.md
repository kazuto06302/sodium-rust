# Sodium-Rust 0.1.0

A Windows x64 Fabric client mod that establishes a Rust JNI runtime alongside Sodium.

## Target versions

- Minecraft 26.3
- Java 25
- Fabric Loader 0.20.1
- Fabric Loom 1.19-SNAPSHOT
- Fabric API 0.166.2+26.3
- Sodium 0.9.4 for Fabric 26.3
- Rust stable, target `x86_64-pc-windows-msvc`

Version references were checked against the Fabric 26.3 development page, Fabric's 26.3 example mod, and Sodium's 26.3 release metadata on 2026-12-11. Loom and API versions can move; re-check the Fabric Develop page before upgrading.

## Prerequisites

1. JDK 25 x64.
2. Gradle 9.6.0 installed, or generate a Gradle wrapper with `gradle wrapper --gradle-version 9.6.0`.
3. Rust stable with the MSVC toolchain.
4. Visual Studio Build Tools with the C++ build tools / Windows SDK.
5. Install the Rust target:

```powershell
rustup target add x86_64-pc-windows-msvc
```

Verify:

```powershell
java -version
gradle --version
rustc --version
cargo --version
```

## Build

From the project root:

```powershell
gradle build
```

The Gradle build invokes Cargo, copies `sodium_rust.dll` into generated resources, and packages it into the mod JAR.

Run the development client:

```powershell
gradle runClient
```

Sodium 0.9.4 is included as a development runtime dependency only. It is not shaded or bundled into the Sodium-Rust JAR.

## Expected startup log

When Sodium is present and the native library loads, the log should contain a message similar to:

```text
Rust runtime initialized. Probe result: [1.0, 12.0, 64.0, -8.0, ...]
```

The exact floating-point values may differ slightly.

## Current MVP limitations

- Windows x64 only.
- JNI smoke test and CPU-side camera-vector calculation only.
- No custom GPU draw call yet.
- No Sodium internal API hooks.
- No Iris compatibility guarantee.
- No Rust worker pool yet.

This is intentional: the first milestone verifies the native boundary before introducing rendering API/version coupling.

## Native library extraction

At runtime the DLL is extracted to:

`<instance>/config/sodium-rust/native/0.1.0/sodium_rust.dll`

The DLL is loaded with `System.load` using its absolute path.

## Tests

```powershell
cargo test --manifest-path native/Cargo.toml
gradle build
```

## Troubleshooting

- `cargo` not found: install Rust with rustup and reopen the terminal.
- MSVC linker errors: install Visual Studio Build Tools and the Windows SDK.
- DLL missing from JAR: inspect `build/generated/resources/main/natives/windows-x86_64/`.
- Sodium not found: install Sodium 0.9.4 for Fabric 26.3 in the development runtime.
- Native load failure: check Windows architecture, DLL extraction permissions, and MSVC runtime requirements.
