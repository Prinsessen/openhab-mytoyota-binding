# MyToyota Binding for openHAB

Toyota, Lexus and Subaru cars in Europe through the cloud behind the **MyToyota
app** (Toyota Connected Services Europe). The binding logs in exactly like the
app, with your MyToyota e-mail and password: no developer registration, no API
key of your own.

**What you get:** state of charge, range, charging status, odometer, fuel level
(hybrids), last parked position, trips with route, doors, windows, lights,
warnings in words, climate state, the messages the app shows, and the remote
commands the app offers: lock, climate with all its options, charge now, horn,
lights, trunk, and, per car, whatever else it reports it can do.

> Toyota publishes no API. The binding speaks the protocol of the mobile app,
> as documented by the [pytoyoda](https://github.com/pytoyoda/pytoyoda)
> project. Europe only. When Toyota changes something, this binding needs the
> same fix as pytoyoda; check there first when a channel stops updating, and
> open an issue here.

Requires openHAB 5.x. Built and tested on openHAB 5.2 with a 2025 bZ4X in
Denmark; see [What is verified](#what-is-verified) before relying on a command.

---

## Contents

1. [Installation](#installation)
2. [Things](#things)
3. [Channels](#channels)
4. [How fresh is the data, and what wakes the car](#how-fresh-is-the-data-and-what-wakes-the-car)
5. [Remote commands and capability channels](#remote-commands-and-capability-channels)
6. [Examples](#examples) (things, items, sitemap, rules, trip map)
7. [What is verified](#what-is-verified)
8. [Troubleshooting](#troubleshooting)
9. [Privacy](#privacy)
10. [Changelog, license, contributing](#changelog-license-contributing)

---

## Installation

From the openHAB add-on store (Settings → Add-ons → Bindings → search
"MyToyota"), or copy the JAR from the
[latest release](https://github.com/Prinsessen/openhab-mytoyota-binding/releases/latest)
into openHAB's `addons` folder. No other bundle is needed. When replacing an
older JAR, remove it first.

| release | file | sha256 |
|---|---|---|
| 1.9.15 | `org.openhab.binding.mytoyota-1.9.15.jar` | `c4ba3400cc6d9bb08959eecca4848bf7be132575c3041abdd6e2451fa9c59eb3` |
| 1.9.14 | `org.openhab.binding.mytoyota-1.9.14.jar` | `fe8c7c84843f320df3530eaca97ced296f49a8a07c36dbbd342868ef523df8b2` |
| 1.9.13 | `org.openhab.binding.mytoyota-1.9.13.jar` | `ef9bc0e9d967de597372c019abf8bb9653e4e9cbf9ff20ad0c7fc9c8cf2d254b` |
| 1.9.12 | `org.openhab.binding.mytoyota-1.9.12.jar` | `e98abfbe44a2c0f90269386b41bb85ae361059c4b8f98c53bac75320c64646d2` |
| 1.9.11 | `org.openhab.binding.mytoyota-1.9.11.jar` | `7f3537b5685b9bc2d1a4c7304eac88d855272860bf4429ec8b57afe94ceef1f7` |
| 1.9.10 | `org.openhab.binding.mytoyota-1.9.10.jar` | `315844299ecc6809c897a281e8f45fd2004f2d80b78ed15d9e69e1ee0562f040` |
| 1.9.9 | `org.openhab.binding.mytoyota-1.9.9.jar` | `eb04067adee2b3ede3fc2515f4b3c30e70506a256350f6248453b2fe500b930b` |
| 1.9.8 | `org.openhab.binding.mytoyota-1.9.8.jar` | `022480a981a8da7e4ad607c50700ba03e941d3e340d1ff9e817840f069612c1d` |
| 1.9.7 | `org.openhab.binding.mytoyota-1.9.7.jar` | `2b7b30f6ce607b4e78f3d04ab0d4d9a5a661d65877607997d6896f785347093a` |
| 1.9.6 | `org.openhab.binding.mytoyota-1.9.6.jar` | `2f2e44f48b72e66fefe6fbeadc8c1133854f55f84360a44fe563cbcb99c8a2ed` |
| 1.9.5 | `org.openhab.binding.mytoyota-1.9.5.jar` | `ce66f3f8417ec03948fac3b1647fe67cd77617cbd4d66c70d247064dc792b742` |
| 1.9.2 | `org.openhab.binding.mytoyota-1.9.2.jar` | `40325825bdc7b73d6a160959ddde781eb767bc5548b16ae8ca729922b81d7da9` |
| 1.9.1 | `org.openhab.binding.mytoyota-1.9.1.jar` | `ab0ec7e4134eb670b7baa9193c7265134a77ad98957618bada27ad6eabd8d431` |
| 1.9.0 | `org.openhab.binding.mytoyota-1.9.0.jar` | `6107069cdb70f68bd8c36667296636171428c500eb54d48e4e9e39be6ff00ad7` |
| 1.8.2 | `org.openhab.binding.mytoyota-1.8.2.jar` | `c5468aee8ab3e9d01213d1eb65d78d592958c328484518ade5b289a6abbb81de` |
| 1.8.1 | `org.openhab.binding.mytoyota-1.8.1.jar` | `6200a047e0257e695c414e0abddc35a9cf9033cf7b3b22adb5dbce00f39576f9` |
| 1.8.0 | `org.openhab.binding.mytoyota-1.8.0.jar` | `609a013f3a22fcedf575f834958e53234bac5293a30cacc668e42b650eca5d1c` |
| 1.7.1 | `org.openhab.binding.mytoyota-1.7.1.jar` | `f6c8dd35776e5aafa98bd7c3ce515d427a5be96a408ead2af4ba75c450d7cd35` |
| 1.7.0 | `org.openhab.binding.mytoyota-1.7.0.jar` | `76bc51ef7f6a485c9e175e1dc2f129af7012c2b10f9c875ceabaf13ef4738736` |

---

## Things

| thing | type | what |
|---|---|---|
| `mytoyota:account` | bridge | the app login; one per MyToyota account |
| `mytoyota:vehicle` | thing | one car under the account, found by **discovery** (Inbox) once the bridge is ONLINE |

### Account (bridge) parameters

| parameter | required | default | meaning |
|---|---|---|---|
| `username` | yes | | the e-mail of the MyToyota app login |
| `password` | yes | | its password |
| `brand` | no | `T` | `T` Toyota, `L` Lexus, `S` Subaru |
| `pollInterval` | no | 5 | minutes between reads of every vehicle. Reads fetch what the cloud holds; they do **not** wake the car |
| `wakeWhileCharging` | no | 10 | while the car reports that it is charging, ask it for a fresh state of charge before a poll, at most every this many minutes. `0` never |

### Vehicle parameters

| parameter | required | meaning |
|---|---|---|
| `vin` | yes | the 17-character VIN, filled in by discovery |

The vehicle thing carries properties from the account's vehicle list: model,
model year, nickname, generation, `evVehicle`, `fuelType` (Toyota's code: `B`
full hybrid, `E` electric, `I` plug-in hybrid, anything else fuel only),
`vehicleType` (the same in words) and `capabilities`, the true flags the car
reports (`doorLockUnlockCapable, climateCapable, …`). The capability channels
below are created from those flags. Since 1.8.0 the properties are written by
the binding itself on the first poll, so a thing defined in a `.things` file
shows them too; before that only a discovered thing had them.

### Combustion and hybrid cars

A car without a traction battery (a petrol or diesel Toyota, or a full hybrid
such as a Corolla or Yaris hybrid) is not asked for its battery: the electric
status read is skipped when the vehicle list says the car is not electric
(`vehicleType` fuel-only or full hybrid), and the `battery` channels stay UNDEF.
What such a car gets is everything else - odometer, fuel level and distance to
empty, trips with fuel used and consumption in l/100 km, service history,
location, doors, windows, lights, warnings, notifications and the commands it
reports it can do (engine start on hybrids that have it). Until 1.8.0 the
electric read was made for every car and its failure ended the whole poll, which
left a fuel car OFFLINE with all of that available behind it.

A plug-in hybrid gets both halves, plus `battery#usableLevel` and
`battery#totalRange`.

---

## Channels

All channels are read-only unless marked *command*. Quantity channels carry
units; give the linked items `unit="…"` metadata (see the items example) so
their state is stored in the unit you expect.

### battery

| channel | type | |
|---|---|---|
| `battery#level` | Number:Dimensionless | state of charge, % |
| `battery#range` | Number:Length | EV range |
| `battery#rangeWithAc` | Number:Length | EV range with A/C on |
| `battery#chargingStatus` | String | `none`, `charging`, `chargeComplete`, … as the car says it |
| `battery#charging` | Switch | ON while the status contains "charging" |
| `battery#remainingChargeTime` | Number:Time | minutes to full while charging, else UNDEF |
| `battery#chargingSchedule` | String | the schedules the car keeps for itself, one per line: `on · Mon Tue Wed Thu Fri · 22:00-06:00`; `none` for an empty list, UNDEF when the car does not send the field. A schedule left on refuses current from a charger that is offering it. A bZ4X sends no schedules at all |
| `battery#nextChargingEvent` | String | the car's next planned charge, e.g. `SUNDAY start 03:00`; UNDEF when there is none or the car does not send it (a bZ4X does not) |
| `battery#usableLevel` | Number:Dimensionless | plug-in hybrids: the part of the battery usable for EV driving, %; UNDEF otherwise |
| `battery#totalRange` | Number:Length | plug-in hybrids: fuel range plus EV range with A/C, as the app adds them; UNDEF otherwise |
| `battery#lastUpdate` | DateTime | when the car reported these values |

Not polled on a fuel-only or full-hybrid car (see above); all UNDEF there.

### telemetry

| channel | type | |
|---|---|---|
| `telemetry#odometer` | Number:Length | |
| `telemetry#distanceToEmpty` | Number:Length | |
| `telemetry#fuelLevel` | Number:Dimensionless | hybrids and combustion cars; UNDEF on a battery EV |
| `telemetry#lastUpdate` | DateTime | |

### trips

Read when the car parks (its position timestamp moves) and once an hour. The
cloud keeps about 12 months.

| channel | type | |
|---|---|---|
| `trips#latestStart`, `latestEnd` | DateTime | the newest trip |
| `trips#latestDistance` | Number:Length | |
| `trips#latestDuration` | Number:Time | |
| `trips#latestAverageSpeed` | Number:Speed | |
| `trips#latestFuel` | Number:Volume | litres; UNDEF on an EV |
| `trips#latestFuelEconomy` | Number | l/100 km for the trip, from fuel used and distance; UNDEF on an EV |
| `trips#latestEvDistance` | Number:Length | driven electrically |
| `trips#latestEvDuration` | Number:Time | time driven electrically (hybrids: the engine-off share) |
| `trips#latestScore` | Number | Toyota's driving score, 0–100 |
| `trips#latestScoreAcceleration`, `latestScoreBraking`, `latestScoreConstantSpeed`, `latestScoreAdvice` | Number | the parts behind the score, as far as the cloud sends them - a part it leaves out reads UNDEF. Which ones come depends on the car: a bZ4X (October 2026) gets acceleration and braking on every trip and never constant speed or advice, not even on a 20 km country-road trip, while a Corolla Cross gets constant speed per trip as well. The month carries constant speed for the bZ4X (below). Advice read 1 on the test car in September and has not been sent since |
| `trips#latestStartPosition`, `latestEndPosition` | Location | |
| `trips#latestRoute` | String | the route as `lat,lon,flags;…` (five decimals; flags `e` electric, `h` highway, `o` over the limit). For a map; do not persist |
| `trips#latestId` | String | the cloud's trip id |
| `trips#todayDistance`, `todayFuel` | Number:Length, Number:Volume | today's totals |
| `trips#monthDistance`, `monthDuration`, `monthFuel` | | this month's totals |
| `trips#monthFuelEconomy` | Number | this month's l/100 km |
| `trips#monthEvDistance` | Number:Length | this month driven electrically |
| `trips#monthScore` | Number | the cloud's driving score for the month |
| `trips#monthScoreAcceleration`, `monthScoreBraking`, `monthScoreConstantSpeed` | Number | the parts behind the month's score. Where a car gets no constant-speed score per trip, the month may still carry one |
| `trips#count30Days` | Number | trips in the last 30 days |
| `trips#recent` | String | the last twenty trips, one per line: `28/09 07:00 · 34.0 km · 41 min · 86`, plus fuel and l/100 km on a car that burns fuel |
| `trips#select` | String | **pick one of them**: the channel's options are the trips themselves, so a sitemap `Selection` (no mappings needed) or a UI dropdown lists them. Send a trip id and the channels below fill a moment later |
| `trips#selectedStart`, `selectedEnd`, `selectedDistance`, `selectedDuration`, `selectedAverageSpeed`, `selectedFuel`, `selectedFuelEconomy`, `selectedEvDistance`, `selectedScore`, `selectedStartPosition`, `selectedEndPosition`, `selectedRoute`, `selectedId` | as the `latest*` channels | the picked trip, route included |
| `trips#lastUpdate` | DateTime | when the history was read |

The list is read without routes (twenty routes would be a megabyte); the route
of a trip is fetched when it is picked, by its own day. The example map page
draws either the latest trip or the picked one: `trip-map.html?prefix=Car_Trip_Sel_`.

### service

| channel | type | |
|---|---|---|
| `service#count` | Number | service records the cloud holds |
| `service#lastDate` | DateTime | newest record |
| `service#lastCategory`, `lastProvider`, `lastDealer` | String | |
| `service#lastNotes` | String | the record's notes, when the dealer wrote any |
| `service#lastOperations` | String | what was done, one line, `; ` separated |
| `service#lastMileage` | Number:Length | odometer at that service |

### location

| channel | type | |
|---|---|---|
| `location#position` | Location | last parked position; updated when the car parks after a drive |
| `location#name` | String | the cloud's label, e.g. "Last Parked" |
| `location#lastUpdate` | DateTime | when the position was acquired |

### status (the app's status page, summarised)

| channel | type | |
|---|---|---|
| `status#locked` | Switch | ON when every door reports locked |
| `status#anyDoorOpen`, `anyWindowOpen`, `trunkOpen`, `hoodOpen` | Contact | OPEN also when it is only partly open |
| `status#hazardLights` | Switch | |
| `status#overall` | String | `ok` or `warning` |
| `status#warnings` | Number | how many items on the app's status page are red (unlocked or open doors, open windows). Not the health warnings |
| `status#lastUpdate` | DateTime | |

### doors, windows, lights (per item)

| channel | type | |
|---|---|---|
| `doors#driverLocked`, `driverOpen` … for `driver`, `passenger`, `rearLeft`, `rearRight`, `rearBack` (trunk) | Switch / Contact | |
| `doors#hoodOpen` | Contact | |
| `doors#rearSeatReminder` | String | `ok`, `notDetected`, or `warning: …` |
| `windows#driver` … `windows#rearRight` | String | `close`, `open`, `partialOpen`, `unknown` (cars with fixed rear windows report unknown) |
| `lights#hazard`, `tail`, `head` | Switch | |

### health

| channel | type | |
|---|---|---|
| `health#warnings` | String | active warnings in words with severity and start time, e.g. "Tire Pressure Warning System (severity 4) since 21/09 16:45"; "none" when clear |
| `health#warningCodes` | String | Toyota's codes, e.g. `TIRW` |
| `health#severity` | Number | worst active severity, 0 when none |
| `health#lastUpdate` | DateTime | |

### climate

| channel | type | |
|---|---|---|
| `climate#status` | String | `stopped`, `starting`, `running` |
| `climate#startedAt` | DateTime | when the running session began |
| `climate#remaining` | Number:Time | minutes left, `startedAt + duration - now`; 0 min once stopped |
| `climate#cabinTemperature` | Number:Temperature | measured cabin temperature; keeps the last run's value after the climate stops (the car sends it only while running) |
| `climate#targetTemperature` | Number:Temperature | what the session is aiming for |

With the climate off the car answers with nothing but `{"status":"stopped"}`, so the four
below read UNDEF; they fill in as the session starts. Measured on a bZ4X, 2026-09-24:
`targetTemperature` arrives with `starting`, and `startedAt`, `remaining` and
`cabinTemperature` a few seconds later with `running`. There is no countdown field in the
payload - the app's "3:10 left" is the arithmetic `remaining` does.

Two preconditions are the car's, not the binding's, and both answer `000000` from the cloud
before the car refuses a few seconds later, so watch the notifications rather than the
return code: **the car must be locked**, and it allows **20 minutes of climate in total
between two ignition starts**. Past that it says so in a notification and does nothing.

### notifications (what the app shows)

| channel | type | |
|---|---|---|
| `notifications#latest` | String | the newest message, e.g. "Your request could not be completed because a keyfob was detected in your vehicle." |
| `notifications#latestTime` | DateTime | |
| `notifications#latestCategory` | String | `RemoteControl`, `VehicleStatusAlert`, … |
| `notifications#unread` | Number | messages not yet opened in the app (the binding cannot mark them read) |
| `notifications#recent` | String | the five newest, one per line with date and time |

### control (*command*)

Always present:

| channel | type | |
|---|---|---|
| `control#refresh` | Switch | ON wakes the car for a fresh state of charge and door state; polled again after 45 s, and again up to three times while the car has not reported since the wake; returns to OFF |
| `control#lock` | Switch | ON locks, OFF unlocks. Mirrors the car's lock state |
| `control#hazardLights` | Switch | on / off. Mirrors the car |
| `control#horn`, `control#findVehicle` | Switch | ON runs it once |
| `control#climate` | Switch | ON starts the remote climate with the setpoints below, OFF stops it. Mirrors `climate#status` |
| `control#climateTemperature` | Number:Temperature | target for the next start; seeded from the car's saved setting |
| `control#climateDuration` | Number:Time | minutes the climate runs; seeded from the car |
| `control#chargeNow` | Switch | ON starts charging now while plugged in, overriding the car's own schedule |
| `control#chargeReservation` | String | **untested on a car** (advanced). Sets the next charge: `SUNDAY 03:00` (or `SUNDAY start 03:00`) starts then, `SUNDAY end 07:00` is done by then - a start or an end, not both; days in full or three letters. Sent as `RESERVE_CHARGE` after pytoyoda's model. Read back on `battery#nextChargingEvent` where the car reports it. **Do not use it alongside a wallbox that decides when to charge** - a reservation in the car can make it refuse the current |
| `control#lastCommandResult` | String | last command and the cloud's return code, e.g. `door-lock: 000000 (Success)`. If the car refuses it within 15 minutes: `climate-start: refused by the car (…)` |
| `control#lastWake`, `lastPoll` | DateTime | bookkeeping |

Created per car from its capabilities (absent otherwise):

| channel | created when the car reports | |
|---|---|---|
| `control#trunkLock` | `trunkLockUnlockCapable` | ON locks the trunk, OFF unlocks; mirrors the trunk's lock state |
| `control#buzzer` | `buzzerCapable` | ON sounds the warning buzzer once |
| `control#engine` | `remoteEngineStartStop` | ON remote engine start, OFF stop (hybrids) |
| `control#headlights` | `lightsCapable` | on / off |
| `control#windowsOpen`, `windowsClose` | `windowsOpenCapable` / `windowsCloseCapable` | one-shot |
| `control#ventilation` | `ventilatorCapable` | one-shot |
| `control#defrostFront`, `defrostRear`, `steeringHeater`, `mirrorHeater` | `frontDefogger`, `rearDefogger`, `steeringHeater`, `mirrorHeater` | climate options, see below |
| `control#seatHeaterDriver`, `seatHeaterPassenger`, `seatHeaterRearLeft`, `seatHeaterRearRight` | `frontDriverSeatHeater` … | climate options |

**Climate options** are the app's "climate schedule": each is a Switch that is
seeded from the car's saved settings, sent with every climate start, and saved
in the car (`saveSettings`), so the app and openHAB show the same.

---

## How fresh is the data, and what wakes the car

The cloud holds what the car last sent. A parked, sleeping car sends nothing,
so values keep their timestamp (the `lastUpdate` channels say how old they
are). Position and trips update when the car parks after a drive. While
charging the car reports by itself now and then.

Two things wake the car's modem: `control#refresh` (on demand) and the
`wakeWhileCharging` setting (automatic while charging, so the state of charge
is current for a charging automation). Every wake draws on the 12 V battery;
the binding never wakes the car on every poll, and you should not automate the
refresh every minute. Remote commands wake the car as well.

Since 1.9.14 the wake uses the route the app uses now
(`/v2/remote/electric/realtime-status`). On the old one the cloud said Success
while the test car could stay silent for hours; the binding only goes back to
it if the cloud refuses the new one. If you read the state of charge another
way (a CAN tracker, a wallbox), set `wakeWhileCharging=0` and spare the modem.

---

## Remote commands and capability channels

Every command pytoyoda knows is in the binding, but a car only gets the
channels it reports it can use: on the first poll the binding reads the
account's vehicle list (`extendedCapabilities` and `remoteServiceCapabilities`,
which spell the same abilities two ways - `remoteEngineStartStop` and
`estartStopCapable`, `lightsCapable` and `headLightCapable`, and so on; either
counts) and creates the matching command channels on the thing. A bZ4X gets trunk lock, buzzer, defrost, seat
and steering wheel heaters; a hybrid also gets engine start and stop; nobody
gets channels for things their car cannot do. The `capabilities` property on
the thing lists the flags.

A command is acknowledged by the cloud (return code `000000` = accepted, shown
on `control#lastCommandResult`) and followed by a confirming poll 45 seconds
later, so the state channels show what the car actually did. A car may refuse:
for example a lock with the key fob inside is accepted by the cloud and
refused by the car. The reason appears on `notifications#latest`, and when it
arrives within 15 minutes also on `control#lastCommandResult`.

Not covered: changing the car's own weekly charging schedules and its daily
charging time (`SET_CHARGING_TIME`). The next single charge can be set with
`control#chargeReservation`, which has not been tried on a car.

---

## Examples

All files are in [`examples/`](examples/) with generic item names (`Car_*`).

### Things: `examples/mytoyota.things`

```java
Bridge mytoyota:account:home [ username="me@example.com", password="secret", brand="T", pollInterval=5, wakeWhileCharging=10 ] {
    Thing vehicle car "My car" [ vin="JTMXXXXXXXXXXXXXX" ]
}
```

Or add the bridge in the UI and pick the car from the Inbox; discovery fills
in the VIN and the properties.

### Items: `examples/mytoyota.items`

The essentials (the file has every channel):

```java
Number:Dimensionless Car_SoC        "Battery [%.0f %%]"      { channel="mytoyota:vehicle:home:car:battery#level", unit="%" }
Number:Length        Car_Range      "Range [%.0f km]"        { channel="mytoyota:vehicle:home:car:battery#range", unit="km" }
String               Car_Charging   "Charging [%s]"          { channel="mytoyota:vehicle:home:car:battery#chargingStatus" }
DateTime             Car_Battery_At "Battery reported [%1$td/%1$tm %1$tR]" { channel="mytoyota:vehicle:home:car:battery#lastUpdate" }
Location             Car_Position   "Parked at"              { channel="mytoyota:vehicle:home:car:location#position" }
Switch               Car_Locked     "Locked [%s]"            { channel="mytoyota:vehicle:home:car:status#locked" }
String               Car_Warnings   "Warnings [%s]"          { channel="mytoyota:vehicle:home:car:health#warnings" }
String               Car_Says       "Car says [%s]"          { channel="mytoyota:vehicle:home:car:notifications#latest" }
Switch               Car_Lock       "Doors"                  { channel="mytoyota:vehicle:home:car:control#lock", autoupdate="false" }
Switch               Car_Climate    "Climate"                { channel="mytoyota:vehicle:home:car:control#climate", autoupdate="false" }
Switch               Car_Refresh    "Refresh from car"       { channel="mytoyota:vehicle:home:car:control#refresh", autoupdate="false" }
String               Car_LastCmd    "Last command [%s]"      { channel="mytoyota:vehicle:home:car:control#lastCommandResult" }
```

`unit="%"` and `unit="km"` keep the item states in the units you expect;
without them openHAB stores `0.18` and `85500 m`. `autoupdate="false"` on the
command switches makes them show what the car reports, not what was clicked.

### Sitemap: `examples/mytoyota.sitemap`

A page with the daily numbers, one-row commands that also show the state
("Doors [OFF] · Lock / Unlock"), the climate options as On/Off buttons, and the
trip map as a webview.

### Rules: `examples/rules/`

| file | what it shows |
|---|---|
| `preheat-before-departure.js` | start the climate 20 minutes before a weekday departure time, only when the car is parked at home |
| `plug-in-reminder.js` | evening mail when the car is parked at home below 40 % and not charging |
| `charge-to-target.js` | the pattern for a charger automation: stop when the state of charge reaches a target, with a freshness check on `battery#lastUpdate` |
| `night-lock.js` | lock at 23:00 if unlocked; report if the car refused (key fob inside) using `notifications#latest` |

### Trip map: `examples/trip-map.html`

A Leaflet page that reads `trips#latestRoute` through openHAB's REST API and
draws the newest trip with electric, highway and over-the-limit segments in
different colours. Copy it to openHAB's `html/` folder and embed it with
`Webview url="/static/trip-map.html" height=18`.

---

## What is verified

| | Toyota bZ4X 2025 (Denmark) |
|---|---|
| login, discovery, all reads (battery, telemetry, location, status, doors/windows/lights, health, climate, notifications) | verified |
| capability channels created from the car's flags | verified (trunk, buzzer, defrost, seat and steering heaters appeared; engine, headlights, windows did not) |
| wake (`control#refresh`, `wakeWhileCharging`) | verified: 29 of 29 wakes over a night charge answered within 8-11 s (1.9.14), door state within 15 s |
| `control#lock` | verified (again on 1.9.15, 2026-12-17: the car confirmed within a minute), including the car refusing it with the key fob inside, reported on `notifications#latest` |
| trips with the route, service history | verified: 118 trips in 30 days; 12 of the newest 13 came with a route |
| unlock, `control#trunkLock` both ways, climate start and stop, horn, hazard lights on | verified: carried out and confirmed by the car's own message. The hazard lights go off by themselves |
| hazard lights off, find vehicle | not offered by this car: the cloud answers `CTP-REMOTE-40006` |
| charge now | accepted by the cloud, refused by the car when it has no charging plan; never seen to start a charge |
| buzzer, charge reservation | same request shape as the app (the reservation: as pytoyoda sends it); not yet exercised on a car |
| Lexus, Subaru | same service, different realm; untested |

| | Toyota RAV4 plug-in hybrid 2025 (forum report, 2026-09-23) |
|---|---|
| reads | reported working on 1.7.1 |
| properties, capabilities | empty on 1.7.1 for a thing from a `.things` file - the reason for 1.8.0's property write; not yet confirmed on that car |

Please report what works on your model, with the `capabilities` property.

---

## Troubleshooting

| symptom | cause and fix |
|---|---|
| bridge OFFLINE "Login failed: user not found" / "authenticate returned 401" | wrong e-mail or password. The bridge retries every 10 minutes |
| bridge OFFLINE, or every read and command fails, with `403 APIGW-403` "Missing required field: x-osname" or "2.14.0 is not allowed" | Toyota's gateway refuses 1.9.14 and older since 2026-12-16. Update to 1.9.15 or newer. The same words with a newer version number mean Toyota has raised the bar again: please open an issue |
| bridge OFFLINE "429" or "5xx" | Toyota's gateway rate-limits; the binding retries with 2, 4, 8 s pauses and reports the last answer. Wait |
| vehicle OFFLINE "VIN must have 17 characters" | check the VIN, or use discovery |
| values never change | the car is asleep; look at `*#lastUpdate`. Use `control#refresh` once |
| `location#position` never changes, `location#lastUpdate` stays old, and the app says "Vehicle location is currently unavailable because you have privacy preferences turned on" | the car's privacy setting stops position upload; the cloud keeps the last point it got. Turn location sharing on in the car (multimedia screen → Settings → Privacy), then `control#refresh`. Dealers often leave it on. Trips depend on the same data |
| `status#warnings` is 5 but `health#warnings` says "none" | different things: 5 is the app's red marks (unlocked doors), health is tyre pressure etc. |
| states update but **every command is ignored**, and `openhab.log` has `Could not create channels for channel group … could not be found` from the last JAR replace | the thing was rebuilt from the `.things` file before the binding's channel types existed, so it has no channels; core drops commands for a channel the thing lacks. Since 1.9.5 the binding puts the channels back at start and logs `channel(s) put back`. On older versions: `bundle:restart <id>` of the binding in the console, or restart openHAB | 1.9.5 |
| a command answers `not offered for this car (CTP-REMOTE-40006)` | the EU backend rejects commands the car does not have, whatever the capability flags say: hazard-off and find-vehicle on a bZ4X. Nothing to fix; the channel stays for cars that have it | — |
| a command returns `000000` but nothing happens | the car refused; `notifications#latest` says why (key fob inside, doors open, battery too low for climate) |
| `trips#*` stay UNDEF | no trip in the cloud yet, the car has not parked since the last read, or privacy is on in the car (see above) |
| after a Toyota app update something stops | compare with pytoyoda and open an issue with the log at DEBUG for `org.openhab.binding.mytoyota` |

Logs: `log:set DEBUG org.openhab.binding.mytoyota` in the console. Remote
commands and notifications are logged at INFO.

---

**A fuel or hybrid car stood OFFLINE with "electric status … failed"** before
1.8.0: the battery read was made for every car and its failure ended the poll.
Since 1.8.0 each read stands on its own, the battery is only asked of electric
cars, and a read that fails three times in a row is retried hourly and said so
once in the log (INFO). The thing goes OFFLINE only when every read of a poll
failed.

**`electric status … failed: 403`** - Toyota moved the electric read in
September 2026 (`/v1/global/remote/electric/status` → `/v1/vehicle/electric/status`,
pytoyoda 5.2.8). The binding switches to the new route on the first 403 and
logs that it did.

## Privacy

The VIN is shown only in the thing configuration; logs and notification texts
show it shortened or replaced by "the car". Credentials stay in the bridge
configuration. Trip routes are kept in a String channel and not persisted
unless you choose to.

---

## Changelog, license, contributing

See [CHANGELOG.md](CHANGELOG.md). EPL-2.0. Issues and pull requests on
[GitHub](https://github.com/Prinsessen/openhab-mytoyota-binding); community
thread on the
[openHAB forum](https://community.openhab.org/t/mytoyota-binding-toyota-lexus-and-subaru-europe/170453).
Not affiliated with Toyota Motor Corporation.
