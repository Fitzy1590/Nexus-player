---
paths:
  - "app/src/**/audio/**"
---
# Audio DSP Rules
- DSP runs as a Media3 `AudioProcessor` on PCM only; passthrough/bitstream and tunneled playback bypass it (`DspEngine.bypass`) → disable DSP UI, show `PASSTHROUGH`/`TUNNELED`. Settings: Passthrough Auto/Off (Off = PCM + DSP), Tunneled Off/On; both apply next playback.
- Clarity 0–100 %: 80 Hz high-pass, 3.2 kHz presence (≤+6 dB) + 300 Hz mud cut (≤−3 dB), both centre ch when ≥3 ch, split-band de-esser (>5.5 kHz), gentle compressor when the preset has none; all 0 → transparent.
- Voice Boost 0–12 dB, 5-band EQ, DRC: atomic param swap, never re-init the audio sink on change.
- Software volume 0–200 %: ≤100 % linear; >100 % is +0.18 dB per % (+18 dB at 200 %) and lives in the DSP gain stage behind a sample-peak limiter (−1 dBFS ceiling = headroom for inter-sample overshoot; no oversampling) (`Player.setVolume` caps at 1.0).
- EQ visualizer bars show configured band gains, not live spectrum (no FFT tap exists yet).
- Transparency: neutral params (`DspParams()`) leave PCM bit-exact (no float round trip, no limiter). The −1 dBFS limiter ceiling applies only while something can raise the level (volume >100 %, any boost, Clarity, compressor make-up); cut-only settings use 0 dBFS. Reason: an always-on −1 dBFS limiter squashed loud bass peaks (≈ −2 dB on a 0.98 bass burst in a simulation) and dipped the content after them.
