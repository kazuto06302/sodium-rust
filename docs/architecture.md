# Sodium-Rust MVP Architecture

## Scope

MVP 0.1.0 proves:

1. Fabric client mod loading.
2. Optional Sodium detection.
3. Windows x64 native DLL extraction and loading.
4. Versioned JNI calls.
5. Rust-side CPU computation and Java result transfer.
6. Graceful disablement when Sodium or the native runtime is unavailable.

It does **not** yet submit GPU commands or draw geometry. The first milestone deliberately avoids depending on undocumented Sodium internals or guessing at 26.3 GPU API signatures.

## Ownership boundaries

- Minecraft owns world/game state and the window.
- Sodium owns its chunk renderer and its GPU resources.
- Sodium-Rust owns its native runtime and CPU-side computations.
- The Java adapter owns Minecraft GPU API objects in the initial renderer milestone.
- Rust must never free or mutate Minecraft/Sodium-owned GPU resources.

## JNI protocol v1

`nativeInitialize(int)` validates the protocol version.

`nativeProbe(float...)` returns seven floats:

`[protocol, cameraX, cameraY, cameraZ, forwardX, forwardY, forwardZ]`

`nativeShutdown()` marks the native runtime as stopped.

The probe is intentionally synchronous and tiny. Long-running work must later move to bounded worker queues with explicit buffer ownership.

## Next rendering milestone

Before adding a world-render hook, inspect the exact Minecraft 26.3 + Fabric API 0.166.2 source/API and implement a Java-owned GPU adapter. Do not use raw OpenGL calls, create another GPU device, or depend on Sodium's private renderer classes for the first extension pass.
