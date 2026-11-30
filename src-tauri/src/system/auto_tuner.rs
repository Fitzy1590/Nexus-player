//! Pure `Profile → MpvOptions`. Cache is system RAM (not VRAM).
use super::profiler::Profile;

const MB: u64 = 1 << 20;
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
    let fwd = (p.ram_avail_mb * MB / 4).clamp(100 * MB, 500 * MB);
    let bps = bitrate_mbps.unwrap_or(DEFAULT_BITRATE_MBPS).max(1) * 1_000_000 / 8;
    let back = (bps * 15).clamp(32 * MB, fwd / 2); // ~15 s back, bounded
    let secs = (fwd / bps).clamp(60, 120) as u32;
    MpvOptions {
        vo: "gpu-next",
        gpu_api: if p.vulkan == Some(true) { "vulkan" } else { "d3d11" },
        hwdec: "auto-copy",
        demuxer_max_bytes: fwd,
        demuxer_max_back_bytes: back,
        demuxer_readahead_secs: secs,
    }
}

impl MpvOptions {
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
        assert_eq!(tune(&p(64_000, None), None).demuxer_max_bytes, 500 * MB);
    }
    #[test]
    fn back_buffer_bounded_by_forward_half() {
        let o = tune(&p(1_000, None), None); // fwd 250 MB, 15 s @80 Mbps = 150 MB
        assert_eq!(o.demuxer_max_back_bytes, 125 * MB);
        assert!((60..=120).contains(&o.demuxer_readahead_secs));
    }
    #[test]
    fn gpu_api_names_are_valid_values() {
        assert_eq!(tune(&p(8_000, Some(true)), None).gpu_api, "vulkan");
        assert_eq!(tune(&p(8_000, Some(false)), None).gpu_api, "d3d11");
        assert_eq!(tune(&p(8_000, None), None).hwdec, "auto-copy");
    }
}
