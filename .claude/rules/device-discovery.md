---
paths:
  - "app/src/**/cast/**"
  - "app/src/**/data/CastDevice.kt"
---
# Device Discovery Rules (SPEC §24)
- `NsdManager`, service type `_nexusplayer._tcp`. TV registers; phone discovers. Stop discovery when the sheet closes.
- Resolve with the API-appropriate call (`resolveService` is deprecated on API 34+; use service-info callback there). minSdk is 26.
- Room: `CastDeviceEntity` (`device_id`, `display_name`, `ip_address`, `port`, `last_connected_timestamp`, `is_favorite`) + `CastDeviceDao`. Adding it bumps the DB version (now 3): write a real `Migration`, extend `DbMigrationTest`.
- Remembered devices list: ping via TCP connect to saved `ip:port` with short timeout; show Online/Offline with colour + text label, not colour alone. IP may change: re-match by `device_id` when a scan finds it.
- Tap on a remembered device connects at once; scan runs in parallel and updates the list.
- Manifest: needs only what NSD requires; verify on a real API 33+ device before adding permissions.
