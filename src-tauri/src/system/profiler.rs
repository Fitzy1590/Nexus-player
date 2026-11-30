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
        efficiency_cores: efficiency_cores(),
        vram_mb: vram_mb(),
        vulkan: Some(vulkan_loader()),
        ..Default::default() // decoder probes (D3D11 video profiles) not implemented
    }
}

/// Cores whose efficiency class is below the highest class (hybrid CPUs); 0 = homogeneous; None = probe failed.
#[cfg(windows)]
fn efficiency_cores() -> Option<u32> {
    use windows::Win32::System::SystemInformation::{GetLogicalProcessorInformationEx, RelationProcessorCore};
    let mut len = 0u32;
    // SAFETY: size query; fails with INSUFFICIENT_BUFFER and sets `len`.
    unsafe { let _ = GetLogicalProcessorInformationEx(RelationProcessorCore, None, &mut len); }
    if len == 0 { return None; }
    let mut buf = vec![0u8; len as usize];
    // SAFETY: `buf` has `len` bytes.
    unsafe { GetLogicalProcessorInformationEx(RelationProcessorCore, Some(buf.as_mut_ptr().cast()), &mut len).ok()?; }
    let (mut off, mut classes) = (0usize, vec![]);
    // Entry layout: Relationship u32, Size u32, then PROCESSOR_RELATIONSHIP { Flags u8, EfficiencyClass u8, .. }.
    while off + 10 <= len as usize {
        classes.push(buf[off + 9]);
        let size = u32::from_ne_bytes(buf[off + 4..off + 8].try_into().ok()?) as usize;
        if size == 0 { break; }
        off += size;
    }
    let max = *classes.iter().max()?;
    Some(classes.iter().filter(|&&c| c < max).count() as u32)
}

/// Largest dedicated VRAM among hardware DXGI adapters.
#[cfg(windows)]
fn vram_mb() -> Option<u64> {
    use windows::Win32::Graphics::Dxgi::{CreateDXGIFactory1, IDXGIFactory1, DXGI_ADAPTER_FLAG_SOFTWARE};
    // SAFETY: plain COM calls on objects we own.
    unsafe {
        let f: IDXGIFactory1 = CreateDXGIFactory1().ok()?;
        let (mut best, mut i) = (0u64, 0);
        while let Ok(a) = f.EnumAdapters1(i) {
            if let Ok(d) = a.GetDesc1() {
                if d.Flags & DXGI_ADAPTER_FLAG_SOFTWARE.0 as u32 == 0 { best = best.max(d.DedicatedVideoMemory as u64 / (1 << 20)); }
            }
            i += 1;
        }
        (best > 0).then_some(best)
    }
}

/// True when the Vulkan loader DLL is present (not proof of a usable device).
#[cfg(windows)]
fn vulkan_loader() -> bool {
    use windows::core::w;
    use windows::Win32::System::LibraryLoader::LoadLibraryW;
    // SAFETY: loads a system DLL by name; handle intentionally leaked.
    unsafe { LoadLibraryW(w!("vulkan-1.dll")).is_ok() }
}
