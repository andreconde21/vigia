# Vigia

Your [Uptime Kuma](https://github.com/louislam/uptime-kuma) at a glance on Android.

- One screen: what is down or pending first, everything else grouped by product, with search.
- Tap a monitor to open it in Kuma.
- Works with the **Yoke** launcher: a status dot on the home screen (`● 2` when two monitors
  are down) and the full list in Yoke's long-press sheet.
- No account, no tracking, no background job: Vigia refreshes only while you look at it or at
  the Yoke dot.

## Setup

1. In Kuma: **Settings → API Keys → Generate**. Copy the key (it starts with `uk`).
2. In Vigia: enter your Kuma address (https) and paste the key. If your Kuma has "Disable Auth" on, leave the key empty. Vigia reads Kuma's `/metrics` endpoint
   with it (Basic auth, the key as the password).
3. Optional, in Yoke: **Settings → Connections → Status dots → Vigia**.

If Kuma is only reachable on a private network (Tailscale, VPN), the phone must be on it.

## Yoke integration

Vigia serves Yoke's *launcher details* contract from a content provider
(`com.outsmartis.vigia.details`, declared with the `com.outsmartis.launcher.DETAILS_AUTHORITY`
meta-data):

| Path | What |
| --- | --- |
| `/summary` | `monitoring`, `attention_count`, `updated_at`, `contract_version` (4), `badge_count`, `badge_level` (`ok`/`warn`/`alert`/`stale`), `summary_text`, `empty_text` |
| `/items` | one row per monitor: `id`, `title`, `subtitle`, `state` (`blocked` = down, `needsInput` = pending, `finished` = up, `idle` = maintenance), `updated_at` (first seen down), `deep_link` (the monitor in Kuma), `project` (group), `active` (1 = down or pending) |

Only apps signed with a trusted key (Yoke's) can read it: monitor names are not for every app
on the phone.

## Build

```sh
./gradlew testDebugUnitTest assembleDebug
VIGIA_KEYSTORE=… VIGIA_KEYSTORE_PASSWORD=… ./release.sh 0.1.0   # signed release + GitHub Release
```

MIT licence.
