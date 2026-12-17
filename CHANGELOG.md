# Changelog

## 1.9.15 — 2026-12-17

**Everybody needs this one: without it nothing works.** On 2026-12-16, about 17:00 CET, Toyota's gateway began to
refuse every read and every remote command of 1.9.14 and older with `403 APIGW-403`.

- **Every request says which system the app runs on** (`x-osname: Android`); without it the answer is
  "Missing required field: x-osname" (pytoyoda #378).
- **The app version we present is 2.26.1** (was 2.14.0, now "not allowed"); 2.26.1 is the lowest the gateway
  takes (found by pytoyoda #379).
- Nothing to change in things or items. Unit tests: `GatewayHeadersTest`.

## 1.9.14 — 2026-12-11

After a pass through pytoyoda 6.1.0-7.0.3 (December 2026).

- **A window that is open a little counts as open.** The cloud reports it as `partialOpen`, a word the
  binding did not know, so `status#anyWindowOpen` said CLOSED (doors, trunk and hood the same way).
  `windows#...` still shows the cloud's own word (pytoyoda #356).
- **The wake for a fresh state of charge uses the app's present route**,
  `/v2/remote/electric/realtime-status` (pytoyoda #337). The old route still answers Success, but the
  test car has stayed silent after it for hours while charging. If the cloud refuses the new route for
  an account (403 or 404), the binding goes back to the old one and says so in the log. Over a whole night
  charge (45 to 100 %) the test car answered 29 of 29 wakes, each within 8-11 s.
- **`control#chargeReservation` sends the words of a single charge** (`SET_CHARGING_START_TIME` or
  `SET_CHARGING_END_TIME`), not those of the weekly schedules (pytoyoda #340). It is therefore a start
  (`SUNDAY 03:00`, `SUNDAY start 03:00`) or an end (`SUNDAY end 07:00`); **a window
  (`SUNDAY 03:00-07:00`) is no longer accepted** and says so on `lastCommandResult`. Still untested on a car.
- **`lastCommandResult` reads `ReturnCode` too**, as the electric commands can spell it; it showed
  "no return code" (pytoyoda #340).
- Unit tests: `PytoyodaSevenTest` (9 tests, one or more for each of the four).

## 1.9.13 — 2026-11-29

- **`lastCommandResult` says when the car refused a command.** The cloud answers a remote command
  `000000` - or with no return code at all, shown as "Success" - before the car has tried it. When the
  car then cannot do it (Charge Now without a charging plan, a key inside the car, the car being driven,
  the 20-minute climate limit), its only answer is a notification minutes later, and
  `lastCommandResult` kept saying "Success" (forum thread #15-16). The binding now remembers the last
  accepted command, and a refusal among the notifications within 15 minutes of it replaces the result:
  `charge-now: refused by the car (There was an error while processing your request. ...)`. Confirmations
  ("The vehicle is now locked") and status messages are left alone; it is reported once.
- Unit tests: `CarRefusalTest` (every refusal text the bZ4X has sent, confirmations, the time window)
  and `CommandRefusalTest` (the handler: refused once, not at every poll; an old error is not the answer
  to a new command).

## 1.9.12 — 2026-11-03

- **The account comes back by itself after a network outage.** A vehicle's failed poll takes the
  account OFFLINE, and a vehicle stops polling while its account is OFFLINE - so nothing ever polled
  again, and account and car stayed OFFLINE until the thing was restarted by hand (seen here when a
  firewall rebooted: OFFLINE from 08:13 and never back). The account now asks the cloud for the
  vehicle list once per poll interval while it is OFFLINE; when the cloud answers it goes ONLINE and
  the vehicles poll again. One retry is pending at a time, and dispose cancels it.
- Unit tests: `AccountRecoveryTest` (4 of its 5 tests fail on 1.9.11; the fifth holds the existing
  "a successful poll brings the account back at once").

## 1.9.11 — 2026-11-02

- **No `route` parameter on the trip lists.** pytoyoda 6.0.0 dropped it and the cloud has ignored
  it since about 2026-09-30 (the route comes only from the single-trip endpoint `/v1/trips/{id}`),
  so the two list calls no longer send `route=false`. Nothing else in the requests changes.
- **The cloud's raw climate words at DEBUG.** `seedClimateSettings` logs the temperature, duration,
  `heatingOptions` and `seatOptions` exactly as the cloud sent them, so the next change of
  vocabulary (like `on` -> `heater`/`off` on 2026-10-22) can be read in a DEBUG log instead of
  guessed from a 400.
- First unit tests: `TripEndpointsTest` (the list URLs, the single-trip URL).

## 1.9.10 — 2026-10-22

- **Climate start works again.** Since 2026-10-22 the cloud answers `400 CTP-REMOTE-40005 "Invalid
  seat options provided. Allowed values (off|heater|ventilation)"` to the seat heaters sent as
  `"on"`, which it had accepted every morning until 2026-10-21 (`000000 Success` at 06:29).
  The seat switches now go out as `heater`/`off`; `heater` and `ventilation` (and the older
  `on`/`low`/`medium`/`high`) are read back as ON. The heating options (defrosters, steering
  wheel, mirrors) still go as `on`/`off` — the cloud did not complain about those. Seen on a
  bZ4X; a car with ventilated seats could get a `ventilation` channel later. Verified on the
  test car the same morning: `climate-start: 000000 (Success)` at 08:06:59, stop 27 s later.

## 1.9.9 — 2026-10-13

- New command channel `control#chargeReservation` (advanced, **untested on a car**): sets the car's
  next charge, `SUNDAY 03:00` or `SUNDAY 03:00-07:00`, sent as `RESERVE_CHARGE` the way pytoyoda
  (4.2.0) does it. Not to be used next to a wallbox that decides when to charge: a reservation in
  the car can make it refuse the current. Reports welcome.
- `battery#chargingSchedule` read the days and times from the wrong level of each schedule and could
  not have shown one correctly; it now follows pytoyoda's shape (`days {mon..sun}`, `startTime`,
  `endTime`) and lists every schedule with on/off. `battery#nextChargingEvent` shows `SUNDAY start
  03:00` instead of the raw JSON. Neither has been seen from a car yet: a bZ4X sends neither field,
  nor `canSetNextChargingEvent`.

## 1.9.8 — 2026-10-13

- New channels `trips#monthScoreAcceleration`, `monthScoreBraking` and `monthScoreConstantSpeed`:
  the parts behind the month's score. The cloud sends a bZ4X acceleration and braking per trip but
  never constant speed (checked on twenty trips, up to 20.6 km), while the month summary does carry
  it - so this is the only constant-speed score such a car gets.
  On the test car the month read acceleration 75, braking 78, constant speed 80 under a total of 76.
- DEBUG log of which score fields each trip and the month carry, so a "why is this UNDEF" can be
  answered from the log. `latestScoreAdvice` has not been sent to the test car since September.

## 1.9.7 — 2026-10-13

- **Trip routes are back.** Since about 2026-09-30 Toyota's `/v1/trips` list returns every trip
  without its GPS points, whatever `route=` says; the official app still shows them because it
  reads each trip from `/v1/trips/{id}`, where the route is still served under `payload.route`
  ([pytoyoda #322](https://github.com/pytoyoda/pytoyoda/issues/322), fixed there the same way in
  #328). `trips#latestRoute` now comes from the newest trip's own endpoint - one extra call per
  new trip, kept until the next trip, and asked again if the cloud has not finished processing it -
  and `trips#selectedRoute` reads the picked trip from its endpoint instead of listing its day again.
  The list query now says `route=false`, which is what it gets anyway.
  Checked on a bZ4X the morning it was deployed: the newest trip's route came back with 106
  points eight seconds after the bundle loaded, and a 12 km trip from 12 October with 433.
- Toyota also stopped sending the hybrid Charge/Eco/Power split (`chargeDist`, `ecoDist`,
  `powerDist` in `hdc`) at the same time; the binding never read them, `evDistance`/`evTime` remain.

## 1.9.6 — 2026-10-12

- Climate status after the run: the car answers `{"status":"stopped"}` and nothing else once the
  climate is off, and the started time, cabin and target temperature went UNDEF with it. They now
  keep the last run's values, and `climate#remaining` reads 0 min instead of UNDEF - a page looked
  at after the morning preheat shows what happened. Only a payload that carries a field replaces it.

## 1.9.5 — 2026-09-29

**Fixes a regression in 1.9.4, which was live for about an hour.** 1.9.4 read
three capability flags as proof that a car burns fuel: `hybridPulse`,
`fuelLevelAvailable` and `fuelRangeAvailable`. The last two are set to true on a
bZ4X as well, a car with no engine at all, so 1.9.4 reported every battery car
as a plug-in hybrid. Only `hybridPulse` separates the two cars this was checked
against, and it is only consulted for a car the registry already calls electric,
so a full hybrid never reaches it. Anyone who ran 1.9.4 on an EV saw the wrong
`vehicleType` property and a wrong word in one log line; nothing else keys off
it, and updating is enough to put it right.

## 1.9.4 — 2026-09-29

Two things a plug-in hybrid owner found on the forum.

**A plug-in hybrid was called electric.** Toyota's own registry returns
`fuelType: E` for some plug-in hybrids - a 2025 RAV4 PHEV among them - and both
this binding and pytoyoda 5.2.9 took that at face value, so the thing's
`vehicleType` property read "electric" on a car with a petrol tank. The same
payload knows better: the car advertises `fuelLevelAvailable`,
`fuelRangeAvailable` and `hybridPulse`. A car that reports a fuel level is not
a battery car, so the capabilities now win over the code. The property and the
log line are the only places this shows; nothing else keys off it.

**The usable battery level was read from a field that does not exist.** 1.9.0
and 1.8.x read `phevUsableBatteryLevel`, a name that appears neither in
pytoyoda nor in the payload of the car it was written for, so `battery#usableLevel`
stayed UNDEF on exactly the plug-in hybrids it was meant to serve. Rather than
guess another name, the binding now takes any numeric field in the electric
payload whose name contains "usable", and logs which one matched at INFO so the
real name can be written down. Still UNDEF on every car seen so far, but
honestly so, and the channel's description says as much.

Not a bug, for the record: `trips#latestFuelEconomy` reading 0.0 l/100km on a
plug-in hybrid means the car reported zero fuel for that trip, which is what a
trip driven on the battery uses. A missing figure gives UNDEF, never 0.0.

## 1.9.3 — 2026-09-29

The thing heals its own channel list. When the binding's JAR is replaced, a
thing from a `.things` file can be rebuilt by the file provider before the
bundle has registered its channel types - core logs "Could not create channels
for channel group … could not be found" and creates the thing with no channels.
States still reach the items (they travel by link), so nothing looks wrong; but
core drops every command with "non-existing channel", and until 1.9.2 the first
poll's provisioning wrote that empty thing back with only the optional channels
on it. On 2026-09-29 the test car stood ONLINE all morning with every command
dead, the preheat wake included; a `bundle:restart` cured it. Now `initialize()`
asks core for the channel builders of every group of the thing type and puts
back what is missing, and says so once at INFO.

## 1.9.2 — 2026-09-29

A command the car does not offer is reported in words. The EU backend answers
`CTP-REMOTE-40006 "Missing/Invalid remote command request"` for commands a
car does not have, whatever its capability flags say - hazard-off on the
bZ4X on 2026-09-24, find-vehicle on the same car today. `control#lastCommandResult`
now reads `find-vehicle: not offered for this car (CTP-REMOTE-40006)` and the
log says so at INFO; a real failure still reads `failed` and logs a WARN.

## 1.9.1 — 2026-09-29

- `trips#monthScore`: the cloud's driving score for the month (pytoyoda 5.2.6,
  `hybrid_score`).
- A wake is followed up until the car has answered: the poll 45 s after
  `control#refresh` is repeated up to three times while the electric status
  still carries a timestamp older than the wake. One poll caught the test car
  every time; a car on a weak cellular link can be slower (ha_toyota #431).

## 1.9.0 — 2026-09-28

Trips beyond the latest one. `trips#recent` lists the last twenty as text,
and `trips#select` lets a sitemap `Selection` or a UI dropdown pick one - its
options are the trips themselves (date, distance, duration, score, fuel),
filled by the binding through a dynamic state description, so nothing is
mapped by hand. The picked trip arrives on thirteen `trips#selected*`
channels, route included; the map page draws it with `?prefix=`. The list is
read without routes and the route of one trip is fetched by its own day when
picked, so the cloud is never asked for twenty routes at once.

## 1.8.2 — 2026-09-28

A car that nothing answers for stays OFFLINE. 1.8.0 and 1.8.1 put every failed
read on an hourly retry after three failures, and a poll in which every read
was waiting out that retry attempted nothing - and then fell through to ONLINE.
A car the cloud had dropped therefore showed ONLINE for 55 minutes of every
hour. Found by walking through what 1.8.1 would do if 2026-09-26 happened
again, before it did. No other change.

## 1.8.1 — 2026-09-28

A car that is not in the account's vehicle list is looked for again every
hour instead of once. On 2026-09-26 the MyToyota cloud dropped the test car
("your car was successfully removed from the app") and the owner had to add
the VIN again; with 1.8.0 a car that came back that way would have been polled
without its properties and capability channels until openHAB restarted. No
other change.

## 1.8.0 — 2026-09-28

For the cars that burn fuel, after the first forum report (a RAV4 plug-in
hybrid with "no capabilities for the petrol side" and a thing showing only
`vendor: Toyota`), and a pass through pytoyoda 5.2.9 for what it reads that
this did not.

- **A fuel-only or full-hybrid car no longer goes OFFLINE.** The electric
  status was read for every car and its failure ended the whole poll. Now every
  read stands on its own, the battery is asked only of cars the vehicle list
  calls electric (pytoyoda's rule: `evVehicle`, `fuelType` E or I, or
  `econnectVehicleStatusCapable`), a read that fails three times in a row is
  retried hourly and logged once, and the thing goes OFFLINE only when every
  read of a poll failed.
- **Properties for every thing**, not just discovered ones: VIN, model, year,
  nickname, generation, `evVehicle`, and new `fuelType` and `vehicleType`
  (electric / plug-in hybrid / full hybrid / fuel-only), and `capabilities` now
  covering both `extendedCapabilities` and `remoteServiceCapabilities`.
- **Capability channels see both spellings** - `estartStopCapable`,
  `headLightCapable`, `powerWindowCapable`, `trunkCapable`,
  `steeringWheelHeaterCapable` count alongside the `extendedCapabilities`
  names, so a hybrid's engine start gets its channel.
- **Trips:** `latestFuelEconomy` and `monthFuelEconomy` (l/100 km),
  `todayFuel`, `latestEvDuration`, `monthEvDistance`, and the four parts of
  the driving score (`latestScoreAcceleration`, `latestScoreBraking`,
  `latestScoreConstantSpeed`, `latestScoreAdvice`).
- **Service:** `lastNotes`, `lastOperations`, `lastDealer`.
- **Plug-in hybrids:** `battery#usableLevel` (`phevUsableBatteryLevel`,
  pytoyoda 5.2.9) and `battery#totalRange` (fuel range + EV range with A/C).
- **Electric status route:** Toyota fenced `/v1/global/remote/electric/status`
  behind SigV4 in September 2026; a 403 switches the handler to
  `/v1/vehicle/electric/status` (pytoyoda 5.2.8) and logs it. The old route
  still answers here, so it stays first.
- From 2026-09-25, unreleased until now: the whole climate-status payload
  (`climate#startedAt`, `remaining`, `cabinTemperature`, `targetTemperature`),
  the car's own charging schedule and next charging event
  (`battery#chargingSchedule`, `nextChargingEvent`), the location record's
  refresh time (`location#reportedAt`), and a filter for the 65535 sentinel in
  `remainingChargeTime` while not charging.
- Housekeeping: a raw NUL byte sat in `MyToyotaVehicleHandler.java` (a `"\0"`
  sentinel); it compiled, but `file` called the source data and grep skipped
  the file. Written as `"\u0000"` now.

## 1.7.1 — 2026-09-22

Command channels that mirror the car (lock, trunk, hazard, climate, engine,
headlights) show the commanded state as soon as the cloud accepts the request,
instead of flicking back to the old state for the 45 s until the confirming
poll. If the car refuses, that poll puts the real state back. Trunk unlock
verified on the bZ4X.

## 1.7.0 — 2026-09-22

Everything pytoyoda reads, and the whole app status page, in one release
(1.3 to 1.7 were built and tested on one car in a week and are published
together):

- **Trips** (`trips` group): the newest trip with start, end, distance,
  duration, average speed, fuel, electric distance, score, start and end
  positions (Location), the full route as a compact point list with electric /
  highway / overspeed flags for a map, and the trip id; today's and this
  month's totals; trips in 30 days. Read hourly and after every parking.
- **Service history** (`service` group): count, date, category, provider and
  odometer of the last service. Read every six hours.
- **Fuel level** (`telemetry#fuelLevel`) for hybrids and combustion cars.
- **Doors, windows, lights** (groups `doors`, `windows`, `lights`): lock and
  open state per door and the trunk, hood, per window, hazard / tail / head
  lights, and the rear seat reminder: the same detail as the app's status page.
- **Health** (`health` group): the warnings behind the app's warning count, in
  words, with codes, worst severity and timestamp.
- **Capability channels**: trunk lock, buzzer, engine start/stop, headlights,
  windows open/close, ventilation and the climate options (front and rear
  defrost, steering wheel, mirror and seat heaters) are created per car from
  the capabilities it reports; a car without a feature never shows the channel.
  The climate options are sent with the climate start and saved in the car.
- Climate status is re-read after every climate command; trunk lock mirrors
  the trunk's lock state; one-shot commands rest at OFF.
- Documentation: full README with every channel, `examples/` with things,
  items (every channel), sitemap, four rules and the trip map page.

## 1.2.0 — 2026-09-21

Notifications: the messages the app shows, as channels (latest, time, category,
unread count, five newest). Includes 1.1.1's command-state mirroring.

## 1.1.1 — 2026-09-21 (folded into 1.2.0)

Command channels mirror the car: `control#lock` follows the door lock state,
`control#hazardLights` the hazard lights, `control#climate` the climate status; the
one-shot channels (refresh, horn, find, charge now) rest at OFF instead of NULL.
`control#lastWake` is also set by remote commands.

## 1.1.0 — 2026-09-21

Remote commands: lock/unlock, hazard lights, horn, find vehicle, climate
start/stop with temperature and duration setpoints, charge now, and a
last-command-result channel. Every command is followed by a confirming poll.

## 1.0.0 — 2026-09-21 (never published on its own; included in 1.1.0)

First version. Account bridge with the MyToyota app login, vehicle discovery,
read channels for battery, range, charging, telemetry, last parked position,
doors, windows, lights and climate state, and a refresh command that wakes the
car for a fresh state of charge. Tested on a 2025 bZ4X in Denmark.
