fn main() {
    // `tauri` is a Windows-only dependency; tauri-build needs it on the target.
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") { tauri_build::build() }
}
