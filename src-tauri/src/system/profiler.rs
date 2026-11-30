//! Read-only hardware snapshot. `None` = not probed / unknown (never guessed).
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Profile {
    pub logical_cores: u32,
    pub efficiency_cores: Option<u32>,
    pub ram_total_mb: u64,
    pub ram_avail_mb: u64,
    pub vram_mb: Option<u64>,
    pub vulkan: Option<bool>,
    pub refresh_hz: Option<f32>,
}

#[cfg(windows)]
pub fn probe() -> Profile {
    use windows::Win32::System::SystemInformation::{GlobalMemoryStatusEx, MEMORYSTATUSEX};
    let mut m = MEMORYSTATUSEX { dwLength: std::mem::size_of::<MEMORYSTATUSEX>() as u32, ..Default::default() };
    // SAFETY: `m` is a valid MEMORYSTATUSEX with dwLength set.
    let ok = unsafe { GlobalMemoryStatusEx(&mut m) }.is_ok();
    Profile {
        logical_cores: std::thread::available_parallelism().map(|n| n.get() as u32).unwrap_or(1),
        ram_total_mb: if ok { m.ullTotalPhys / (1 << 20) } else { 0 },
        ram_avail_mb: if ok { m.ullAvailPhys / (1 << 20) } else { 0 },
        refresh_hz: crate::win32::display::current_refresh(),
        ..Default::default() // TODO: DXGI VRAM, Vulkan presence, P/E cores, decoder probes
    }
}
