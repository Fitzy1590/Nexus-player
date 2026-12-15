//! Pure `Profile → MpvOptions`. Cache is system RAM (not VRAM).
use super::profiler::Profile;

const MB: u64 = 1 << 20;
const MAX_FWD: u64 = 2048 * MB;
const DEFAULT_BITRATE_MBPS: u64 = 80; // worst-case 4K remux when stream bitrate unknown

#[derive(Clone, Debug, PartialEq)]
pub struct MpvOptions {
    pub vo: &'static str,
    pub gpu_api: &'static str,
    pub hwdec: &'static str,
    pub demuxer_max_bytes: u64,
    pub demuxer_max_back_bytes: u64,
    pub demuxer_readahead_secs: u32,
}

pub fn tune(p: &Profile, bitrate_mbps: Option<u64>) -> MpvOptions {
    let fwd = (p.ram_avail_mb * MB / 4).clamp(100 * MB, MAX_FWD); // a quarter of free RAM, 100 MB..2 GiB
    let bps = bitrate_mbps.unwrap_or(DEFAULT_BITRATE_MBPS).max(1) * 1_000_000 / 8;
    let back = (bps * 60).clamp(32 * MB, fwd / 2); // ~60 s back (instant backward seeks), bounded
    let secs = (fwd / bps).clamp(300, 1800) as u32; // time cap is only a ceiling; the byte cap binds first
    MpvOptions {
        vo: "gpu-next",
        gpu_api: if p.vulkan == Some(true) { "vulkan" } else { "d3d11" },
        hwdec: "auto-copy",
        demuxer_max_bytes: fwd,
        demuxer_max_back_bytes: back,
        demuxer_readahead_secs: secs,
    }
}

/// Fallback ladder used by auto-repair: overrides applied over the tuned options. Step 0 = as tuned.
pub fn ladder(step: usize) -> Option<&'static [(&'static str, &'static str)]> {
    match step {
        0 => Some(&[]),
        1 => Some(&[("gpu-api", "d3d11")]),
        2 => Some(&[("gpu-api", "d3d11"), ("hwdec", "no")]),
        3 => Some(&[("vo", "gpu"), ("gpu-api", "d3d11"), ("hwdec", "no")]),
        _ => None,
    }
}

/// Optional motion smoothing. mpv blends neighbouring frames to match the display refresh (`display-resample` +
/// `oversample`, the cheapest temporal scaler). It does not invent new frames or detail; off = mpv defaults.
pub fn smooth_pairs(on: bool) -> [(&'static str, &'static str); 3] {
    if on { [("video-sync", "display-resample"), ("interpolation", "yes"), ("tscale", "oversample")] }
    else { [("video-sync", "audio"), ("interpolation", "no"), ("tscale", "mitchell")] }
}

/// Optional on-disk demuxer cache. With `cache-on-disk` mpv applies `demuxer-max-bytes` to packet metadata only and its file is
/// append-only (deleted when playback closes, no size cap), so the forward window is limited by time instead (`DISK_READAHEAD_SECS`).
pub const DISK_READAHEAD_SECS: u32 = 600;
pub fn disk_cache_pairs(on: bool, dir: &str, ram_secs: u32) -> Vec<(&'static str, String)> {
    if on { vec![("cache", "yes".into()), ("cache-on-disk", "yes".into()), ("demuxer-cache-dir", dir.into()), ("demuxer-readahead-secs", DISK_READAHEAD_SECS.to_string())] }
    else { vec![("cache-on-disk", "no".into()), ("demuxer-readahead-secs", ram_secs.to_string())] }
}

impl MpvOptions {
    /// `pairs()` with the ladder overrides for `step` applied (None past the last step).
    pub fn pairs_at(&self, step: usize) -> Option<Vec<(&'static str, String)>> {
        let ov = ladder(step)?;
        Some(self.pairs().into_iter().map(|(k, v)| match ov.iter().find(|(ok, _)| *ok == k) { Some((_, nv)) => (k, nv.to_string()), None => (k, v) }).collect())
    }
    pub fn pairs(&self) -> Vec<(&'static str, String)> {
        vec![
            ("vo", self.vo.into()),
            ("gpu-api", self.gpu_api.into()),
            ("hwdec", self.hwdec.into()),
            ("demuxer-max-bytes", self.demuxer_max_bytes.to_string()),
            ("demuxer-max-back-bytes", self.demuxer_max_back_bytes.to_string()),
            ("demuxer-readahead-secs", self.demuxer_readahead_secs.to_string()),
            // HDR/DV: pass display metadata and let libplacebo tone-map (gpu-next). Real DV P5/P7/P8 support is build-dependent.
            ("target-colorspace-hint", "yes".into()),
            ("hdr-compute-peak", "auto".into()),
            // Seeks inside the cached range are served from the cache (no re-download); 2 MiB socket-side buffer = fewer proxy round trips.
            ("demuxer-seekable-cache", "yes".into()),
            ("stream-buffer-size", (2 * MB).to_string()),
            // Scalers apply to upscaling (`scale`/`cscale`) or downscaling (`dscale`) only when mpv actually has to resize; no shaders.
            ("scale", "spline36".into()),
            ("cscale", "spline36".into()),
            ("dscale", "mitchell".into()),
            ("correct-downscaling", "yes".into()),
            ("sigmoid-upscaling", "yes".into()),
        ]
    }
    pub fn args(&self) -> Vec<String> { self.pairs().into_iter().map(|(k, v)| format!("--{k}={v}")).collect() }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn p(avail: u64, vk: Option<bool>) -> Profile { Profile { ram_avail_mb: avail, vulkan: vk, ..Default::default() } }
    #[test]
    fn cache_bounds() {
        assert_eq!(tune(&p(100, None), None).demuxer_max_bytes, 100 * MB);
        assert_eq!(tune(&p(64_000, None), None).demuxer_max_bytes, 2048 * MB);
        assert_eq!(tune(&p(8_000, None), None).demuxer_max_bytes, 2000 * MB);
    }
    #[test]
    fn back_buffer_bounded_by_forward_half() {
        let o = tune(&p(1_000, None), None); // fwd 250 MB, 60 s @80 Mbps = 600 MB, bounded to fwd/2
        assert_eq!(o.demuxer_max_back_bytes, 125 * MB);
        assert!((300..=1800).contains(&o.demuxer_readahead_secs));
        let big = tune(&p(64_000, None), Some(8)); // 2 GiB at 8 Mbps = 2147 s → capped
        assert_eq!((big.demuxer_readahead_secs, big.demuxer_max_back_bytes), (1800, 60_000_000));
    }
    #[test]
    fn upscale_and_cache_defaults() {
        let pairs = tune(&p(8_000, None), None).pairs();
        for kv in [("scale", "spline36"), ("dscale", "mitchell"), ("demuxer-seekable-cache", "yes")] { assert!(pairs.contains(&(kv.0, kv.1.into())), "{kv:?}"); }
        assert!(!pairs.iter().any(|(k, _)| k.contains("glsl") || k.contains("shader")));
    }
    #[test]
    fn smooth_and_disk_pairs() {
        assert!(smooth_pairs(true).contains(&("interpolation", "yes")) && smooth_pairs(true).contains(&("video-sync", "display-resample")));
        assert!(smooth_pairs(false).contains(&("interpolation", "no")) && smooth_pairs(false).contains(&("video-sync", "audio")));
        let on = disk_cache_pairs(true, "C:\\t", 900);
        assert!(on.contains(&("cache-on-disk", "yes".into())) && on.contains(&("demuxer-cache-dir", "C:\\t".into())) && on.contains(&("demuxer-readahead-secs", "600".into())));
        assert!(disk_cache_pairs(false, "x", 900).contains(&("demuxer-readahead-secs", "900".into())));
    }
    #[test]
    fn ladder_degrades_then_ends() {
        let o = tune(&p(8_000, Some(true)), None);
        assert!(o.pairs_at(0).unwrap().contains(&("gpu-api", "vulkan".into())));
        let s2 = o.pairs_at(2).unwrap();
        assert!(s2.contains(&("gpu-api", "d3d11".into())) && s2.contains(&("hwdec", "no".into())));
        assert!(o.pairs_at(3).unwrap().contains(&("vo", "gpu".into())));
        assert!(o.pairs_at(4).is_none());
    }
    #[test]
    fn gpu_api_names_are_valid_values() {
        assert_eq!(tune(&p(8_000, Some(true)), None).gpu_api, "vulkan");
        assert_eq!(tune(&p(8_000, Some(false)), None).gpu_api, "d3d11");
        assert_eq!(tune(&p(8_000, None), None).hwdec, "auto-copy");
    }
}
