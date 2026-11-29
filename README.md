<p align="center">
  <img src="docs/assets/logo-v3.png" alt="NOOP" width="72">
</p>

<h1 align="center">NOOP · fork</h1>

<p align="center"><b>A personal Android build of NOOP: a dark, redesigned interface and training-plan sync.<br>
Your strap. Your data. Your phone.</b></p>

<p align="center">
  <a href="https://github.com/bartmuskala/noop/releases/latest"><b>⬇&nbsp;Download the latest APK</b></a>
</p>

This is a fork of [**ryanbr/noop**](https://github.com/ryanbr/noop), the offline, on-device companion app
for WHOOP 4.0 and 5.0/MG straps. It pairs over Bluetooth, keeps everything in a database on the phone and
computes recovery, effort, HRV and sleep locally. This fork changes the Android app only: the macOS and
iOS targets are left as upstream has them and are not built or released from here.

The original project README, with the full feature list, architecture and build guide, is kept at
[`docs/README-upstream.md`](docs/README-upstream.md).

<table align="center">
  <tr>
    <td align="center"><img src="docs/fork/today.jpg" width="220" alt="Today"><br><sub>Today</sub></td>
    <td align="center"><img src="docs/fork/today-metrics.jpg" width="220" alt="Today: metrics and journal"><br><sub>Today: metrics and journal</sub></td>
    <td align="center"><img src="docs/fork/today-effort-recovery.jpg" width="220" alt="Effort & Recovery, tonight's sleep"><br><sub>Effort & Recovery, tonight's sleep</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/fork/trends-recovery.jpg" width="220" alt="Trends: Recovery"><br><sub>Trends: Recovery</sub></td>
    <td align="center"><img src="docs/fork/trends-hrv.jpg" width="220" alt="Trends: HRV"><br><sub>Trends: HRV</sub></td>
    <td align="center"><img src="docs/fork/workouts.jpg" width="220" alt="Workouts and today's JOIN plan"><br><sub>Workouts and today's JOIN plan</sub></td>
  </tr>
</table>

---

## What this fork adds

### A redesigned Today screen
- Recovery, Effort and Sleep dials for the selected day, with VO2max and Fitness Age as they stood on it.
- **Tap the day label** to open a month calendar coloured by recovery and jump straight to an earlier day,
  or step a day at a time with the arrows.
- An Effort & Recovery chart for the week, heart rate and stress through the day with sleep and workout
  bands, the journal week, and tonight's recommended bedtime and alarm.

### Detail screens in the same style
Recovery, Effort and Sleep detail pages (with a sleep hypnogram), Trends, Stress, Journal,
"What moves you", Fitness age, Workouts and Alarms.

### Training plans and rides
- **JOIN**: planned workouts are read from the JOIN web planner (plan.join.cc, one-time device sign-in)
  and mirrored into the intervals.icu calendar for the next 14 days.
- **intervals.icu**: rides (for example from a Hammerhead Karoo) come in through intervals.icu and are
  scored, also historically, from the strap's heart rate or the ride's own heart-rate stream.
- Planned workouts open to their intervals, coloured by power zone against the FTP set in JOIN.
- The Workouts calendar pages and swipes back in time.

<p align="center"><img src="docs/fork/workouts-plan.jpg" width="260" alt="Coming up: planned JOIN workouts, intervals.icu fitness and fatigue"></p>

### Scoring fixes
- A day without a detected night of its own keeps its Effort instead of showing none.
- A long night that starts before 20:00 opens its own day cycle instead of being treated as a nap.

---

## Install

1. Download `NOOP-android-v<version>.apk` from the [latest release](https://github.com/bartmuskala/noop/releases/latest).
2. Open it on the phone and allow installing from that source.

The app id is `com.noop.whoop.staging`, so it installs **beside** the official NOOP app with its own data.
**Settings → Check for updates** looks at this fork's releases.

## Privacy

Everything is computed and stored on the phone; there is no server, account or telemetry. The only
network calls are the ones you switch on: intervals.icu (your API key), JOIN (your sign-in) and the
update check, which sends no health data. See [`docs/PRIVACY_SECURITY.md`](docs/PRIVACY_SECURITY.md).

---

## Attribution

NOOP stands on community interoperability and protocol-documentation work. With
thanks:

- **`johnmiddleton12/my-whoop`** — the WHOOP 4.0 BLE protocol; the `WhoopProtocol`
  and `WhoopStore` packages and the collection logic are adapted from this work.
- **`b-nnett/goose`** — the WHOOP 5.0 / MG BLE protocol documentation (the `fd4b0001-…`
  service family, CRC16-Modbus header, and "puffin" packet types) that NOOP's
  WHOOP 5.0 path is ported from.
- **`groue/GRDB.swift`** — SQLite persistence.
- **`weichsel/ZIPFoundation`** — export unzipping.

NOOP contains no WHOOP proprietary code, firmware, logos, or assets, and performs
no DRM circumvention. Full detail in [`ATTRIBUTION.md`](ATTRIBUTION.md).

---

## Disclaimer

NOOP is an independent, unofficial, non-commercial interoperability project. It is
**not affiliated with, endorsed by, or connected to WHOOP, Inc.** All references to
"WHOOP" are nominative — used only to identify the third-party hardware NOOP
interoperates with.

**NOOP is not a medical device.** Heart rate, HRV, recovery, strain, sleep stages,
SpO₂, respiratory rate, and skin temperature are **approximations** computed from
published methods. They are not clinically validated and are not medical advice. Do
not use them to diagnose, treat, or make health decisions — consult a qualified
professional.

Provided **as-is**, with **no warranty**, for **personal and educational use**. You
use it at your own risk. Read the full notice in [`DISCLAIMER.md`](DISCLAIMER.md).

---

## License

NOOP is **source-available** under the [PolyForm Noncommercial License 1.0.0](LICENSE):
**free for personal and other non-commercial use** — read it, run it, fork it, and
contribute. Commercial use is not granted by this license. (PolyForm Noncommercial is
a proper software license with patent terms; it is deliberately *not* an OSI
"open-source" licence, because that would permit the commercial use this project's
non-commercial nature rules out.)

The license covers NOOP's own original code and docs. Protocol facts (frame layouts,
command numbers, byte offsets) are uncopyrightable and free to reuse; bundled
dependencies keep their own licenses (GRDB.swift and ZIPFoundation are MIT — see
[`NOTICE`](NOTICE)). By opening a pull request you agree your contribution is licensed
under the same terms — see [`docs/CONTRIBUTING.md`](docs/CONTRIBUTING.md).

### Mirroring & forking

NOOP is public and built to be hard to erase. **Clone it freely** — `git clone https://github.com/ryanbr/noop.git` — and you're welcome to **mirror or fork it** to Codeberg, GitLab or your own server. More copies make the project more resilient, which is the whole point after being deplatformed.

Two simple asks:

- **Keep it non-commercial** and keep the [`LICENSE`](LICENSE) + `Copyright 2026 NoopApp` notice intact (PolyForm Noncommercial — mirror and use freely, just don't sell it or ship it in a paid product).
- **Point people back to the canonical home, [github.com/ryanbr/noop](https://github.com/ryanbr/noop)**, so everyone lands on the current code and releases rather than a stale fork.

That's it — copy away.
