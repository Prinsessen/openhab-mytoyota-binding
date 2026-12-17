| Key | Value |
|----|----|
| uid | mytoyota |
| type | binding |
| author | Nanna Agesen |
| version range | \[5.0.0;6.0.0) |
| download | [org.openhab.binding.mytoyota-1.9.15.jar](https://github.com/Prinsessen/openhab-mytoyota-binding/releases/download/v1.9.15/org.openhab.binding.mytoyota-1.9.15.jar) |

# MyToyota Binding — Toyota, Lexus and Subaru (Europe)

Bring your car into openHAB through the cloud behind the **MyToyota app**: state of charge, range, charging status,
odometer, fuel level, where it is parked, trips with the route, every door, window and light, warnings in words,
the messages the app shows, and the remote commands the app offers — lock, climate with all its options, charge now,
horn, lights, trunk, and per car whatever else it reports it can do.
**No developer registration, no API key of your own: the binding logs in exactly like the app**, with your MyToyota
e-mail and password.

> **Update to 1.9.15 (2026-12-17).** Since 2026-12-16 Toyota's gateway refuses every request from 1.9.14 and older
> (`403`, "Missing required field: x-osname"): no new values, no lock, no climate. 1.9.15 fixes it; nothing to change in
> your things or items.

> **Note:** Toyota publishes no API. The binding speaks the protocol of the mobile app, as documented by the
> [pytoyoda](https://github.com/pytoyoda/pytoyoda) project. Europe only (Toyota Connected Services Europe); Lexus
> and Subaru (Alliance) accounts use the same service. When Toyota changes something, the binding needs the same
> fix as pytoyoda — please open an issue.

---

## Supported Things

| Thing Type | Description |
|----|-----|
| `account` (Bridge) | Your MyToyota login; one per account |
| `vehicle` | One car under the account — found by **discovery** (Inbox) after the bridge is ONLINE |

| Bridge parameter | Default | Meaning |
|----|----|----|
| `brand` | `T` | `T` Toyota, `L` Lexus, `S` Subaru |
| `pollInterval` | 5 | Minutes between reads. Reads fetch what the cloud holds; they do **not** wake the car |
| `wakeWhileCharging` | 10 | While charging, ask the car for a fresh state of charge at most every N minutes (0 = never; use 0 if you read the state of charge another way) |

---

## Channels

### Battery, telemetry, location (read-only)

| Channel | Type | Description |
|----|----|----|
| `battery#level` | Number:Dimensionless | State of charge (%) as last reported by the car |
| `battery#range` / `battery#rangeWithAc` | Number:Length | EV range, without and with A/C |
| `battery#chargingStatus` | String | `none`, `charging`, `chargeComplete`, … |
| `battery#charging` | Switch | ON while the status says charging |
| `battery#remainingChargeTime` | Number:Time | Minutes to full while charging |
| `battery#lastUpdate` | DateTime | When the car reported these values |
| `telemetry#odometer` / `telemetry#distanceToEmpty` | Number:Length | Odometer, distance to empty |
| `telemetry#fuelLevel` | Number:Dimensionless | Fuel (%) — hybrids and combustion cars |
| `location#position` | Location | Last parked position (updated when the car is parked) |
| `location#name` / `location#lastUpdate` | String / DateTime | The cloud's label ("Last Parked") and when it was acquired |

### Status, doors, windows, lights (read-only) — the app's status page

| Channel | Type | Description |
|----|----|----|
| `status#locked` | Switch | ON when every door reports locked |
| `status#anyDoorOpen` / `anyWindowOpen` / `trunkOpen` / `hoodOpen` | Contact | Summaries; OPEN also when something is only partly open |
| `status#overall` / `status#warnings` | String / Number | `ok` or a warning state; the number of red marks in the app |
| `doors#driverLocked`, `driverOpen`, `passenger…`, `rearLeft…`, `rearRight…`, `rearBack…` | Switch / Contact | Lock and open state of every door and the trunk |
| `doors#hoodOpen`, `doors#rearSeatReminder` | Contact / String | Hood, rear seat reminder |
| `windows#driver`, `passenger`, `rearLeft`, `rearRight` | String | `close`, `open`, `partialOpen` or `unknown` per window |
| `lights#hazard`, `tail`, `head` | Switch | Lights left on |
| `health#warnings` | String | The warnings behind the count, in words ("Tire Pressure Warning System"), or `none` |
| `health#warningCodes` / `health#severity` | String / Number | Codes and the worst severity |
| `climate#status` | String | `stopped`, `starting`, `running` |

### Trips and service history (read-only)

| Channel | Type | Description |
|----|----|----|
| `trips#latestStart` / `latestEnd` | DateTime | The newest trip |
| `trips#latestDistance`, `latestDuration`, `latestAverageSpeed`, `latestFuel`, `latestEvDistance`, `latestScore` | Number | Its numbers |
| `trips#latestStartPosition` / `latestEndPosition` | Location | Where it began and ended |
| `trips#latestRoute` | String | The route as `lat,lon,flags;…` (e = electric, h = highway, o = over the limit) — see the map page in `examples/` |
| `trips#todayDistance`, `monthDistance`, `monthDuration`, `monthFuel`, `count30Days` | Number | Totals |
| `service#count`, `lastDate`, `lastCategory`, `lastProvider`, `lastMileage` | | The service history |

### Notifications (read-only) — what the app shows

| Channel | Type | Description |
|----|----|----|
| `notifications#latest` | String | The newest message, e.g. "Your request could not be completed because a keyfob was detected in your vehicle." |
| `notifications#latestTime` / `latestCategory` | DateTime / String | When, and `RemoteControl`, `VehicleStatusAlert`, … |
| `notifications#unread` | Number | Messages not yet opened in the app |
| `notifications#recent` | String | The five newest, one per line |

### Control (read/write)

| Channel | Type | Description |
|----|----|----|
| `control#refresh` | Switch | ON: wake the car for a fresh state of charge and door state; the bZ4X answers within about 10 s, polled again 45 s later |
| `control#lock` | Switch | ON locks, OFF unlocks — mirrors `status#locked` |
| `control#climate` | Switch | ON starts the remote climate with the setpoints and options below, OFF stops it |
| `control#climateTemperature` / `climateDuration` | Number | Target and minutes for the next climate start (seeded from the car's saved setting) |
| `control#chargeNow` | Switch | ON: start charging now while plugged in |
| `control#chargeReservation` | String | Advanced, **not tried on a car yet**: the next single charge, a start (`SUNDAY 03:00`) **or** an end (`SUNDAY end 07:00`). Since 1.9.14 a window (`SUNDAY 03:00-07:00`) is no longer accepted |
| `control#hazardLights` / `horn` / `findVehicle` | Switch | Hazard lights, horn once, flash the lights |
| `control#lastCommandResult` | String | Last command and the cloud's return code, e.g. `door-lock: 000000 (Success)` - replaced by `climate-start: refused by the car (…)` when the car says no |

**Created only when the car reports the capability** (thing property `capabilities`): `control#trunkLock`, `buzzer`,
`engine`, `headlights`, `windowsOpen`, `windowsClose`, `ventilation`, and the climate options `defrostFront`,
`defrostRear`, `steeringHeater`, `mirrorHeater`, `seatHeaterDriver`, `seatHeaterPassenger`, `seatHeaterRearLeft`,
`seatHeaterRearRight`. The options are switches you set once; they go with every climate start and are saved in the car,
like the app's climate schedule settings.

Every command is acknowledged by the cloud (return code `000000` = accepted) and followed by a confirming poll 45 s
later, so the state channels show what the car actually did. A car may refuse: a lock with the key fob inside is
accepted by the cloud and refused by the car. The reason appears on `notifications#latest`, and when it arrives within
15 minutes also on `control#lastCommandResult`.

---

## Quick Start

```
Bridge mytoyota:account:home [ username="me@example.com", password="secret", brand="T", pollInterval=5, wakeWhileCharging=10 ] {
    Thing vehicle car "My car" [ vin="JTMXXXXXXXXXXXXXX" ]
}
```

```
Number:Dimensionless Car_SoC       "Battery [%.0f %%]"     { channel="mytoyota:vehicle:home:car:battery#level", unit="%" }
Number:Length        Car_Range     "Range [%.0f km]"       { channel="mytoyota:vehicle:home:car:battery#range", unit="km" }
String               Car_Charging  "Charging [%s]"         { channel="mytoyota:vehicle:home:car:battery#chargingStatus" }
Location             Car_Position  "Position"              { channel="mytoyota:vehicle:home:car:location#position" }
Switch               Car_Locked    "Locked [%s]"           { channel="mytoyota:vehicle:home:car:status#locked" }
String               Car_Warnings  "Warnings [%s]"         { channel="mytoyota:vehicle:home:car:health#warnings" }
String               Car_Says      "Car says [%s]"         { channel="mytoyota:vehicle:home:car:notifications#latest" }
Switch               Car_Lock      "Doors"                 { channel="mytoyota:vehicle:home:car:control#lock", autoupdate="false" }
Switch               Car_Climate   "Climate"               { channel="mytoyota:vehicle:home:car:control#climate", autoupdate="false" }
Switch               Car_Refresh   "Refresh from car"      { channel="mytoyota:vehicle:home:car:control#refresh", autoupdate="false" }
String               Car_LastCmd   "Last command [%s]"     { channel="mytoyota:vehicle:home:car:control#lastCommandResult" }
```

`unit="%"` and `unit="km"` keep the item states in the units you expect; without them openHAB stores `0.18` and
`85500 m`. `autoupdate="false"` on the command switches makes them show what the car reports, not what was clicked.

**Complete examples** in the repository's [`examples/`](https://github.com/Prinsessen/openhab-mytoyota-binding/tree/main/examples)
folder: a things file, an items file with **every** channel, a sitemap page, four rules (preheat before departure,
plug-in reminder, charge to a target with a freshness check, night lock with the car's refusal reason), and a Leaflet
page that draws the newest trip from `trips#latestRoute` as a webview.

---

## How fresh is the data?

The cloud holds what the car last sent. Parked and asleep, the car sends nothing, so values keep their timestamp
(see the `lastUpdate` channels). Position and trips arrive when the car is parked after a drive. While charging the
car reports by itself now and then; `wakeWhileCharging` asks it for a fresh state of charge more often, and
`control#refresh` does the same on demand. Since 1.9.14 both use the app's present route: over a night charge the test
car answered 29 of 29 wakes within 8-11 s, where it could stay silent for hours on the old one. Every wake reaches the car's modem
over the mobile network and draws on its 12 V battery — that is why the binding never wakes the car on every poll, and why you should not automate the
refresh every minute.

If `location#position` never changes and the app says *"Vehicle location is currently unavailable because you have
privacy preferences turned on"*, the car's privacy setting is blocking position upload (dealers often leave it on).
Turn location sharing on in the car's multimedia settings, then `control#refresh`. Trips depend on the same data.

---

## Tested on

- **Toyota bZ4X 2025** (Denmark): login, discovery, all reads (battery, telemetry, location, status, per-door /
  window / light, health, climate, notifications), the capability channels the car reports (trunk, buzzer, defrost,
  seat and steering heaters appeared; engine, headlights and windows did not), and the wake.
- **Commands the bZ4X has carried out and confirmed:** lock, unlock, trunk lock and unlock, climate start and stop, horn,
  hazard lights on (they go off by themselves). It has also refused some, with the reason shown: lock with the key fob
  inside, climate with the doors unlocked, charge now without a charging plan in the car.
- **Trips with their route, and the service history:** read every day (118 trips in the last 30 days).
- **Not offered by this car:** find vehicle and hazard lights off - the cloud answers `CTP-REMOTE-40006`.
- **Not confirmed on a car yet:** charge reservation, buzzer, and a charge now that the car accepts.

**If you own a different Toyota, Lexus or Subaru, please post what works** — model, year and the `capabilities`
thing property are all that is needed to extend the binding.

---

## Resources

* **Download JAR:** [org.openhab.binding.mytoyota-1.9.15.jar](https://github.com/Prinsessen/openhab-mytoyota-binding/releases/download/v1.9.15/org.openhab.binding.mytoyota-1.9.15.jar)
* **Source Code:** [github.com/Prinsessen/openhab-mytoyota-binding](https://github.com/Prinsessen/openhab-mytoyota-binding)
* **Full Documentation:** [README.md](https://github.com/Prinsessen/openhab-mytoyota-binding/blob/main/README.md)
* **Examples:** [examples/](https://github.com/Prinsessen/openhab-mytoyota-binding/tree/main/examples)
* **Changelog:** [CHANGELOG.md](https://github.com/Prinsessen/openhab-mytoyota-binding/blob/main/CHANGELOG.md)
* **Release:** [v1.9.15 — MyToyota Binding 1.9.15](https://github.com/Prinsessen/openhab-mytoyota-binding/releases/tag/v1.9.15)
* **License:** EPL-2.0

---

*Tested on openHAB 5.2. Not affiliated with Toyota Motor Corporation; "Toyota", "Lexus", "Subaru" and "MyToyota" are trademarks of their owners.*
