/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.mytoyota.internal.handler;

import static org.openhab.binding.mytoyota.internal.MyToyotaBindingConstants.*;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mytoyota.internal.MyToyotaStateDescriptionProvider;
import org.openhab.binding.mytoyota.internal.MyToyotaVehicleInfo;
import org.openhab.binding.mytoyota.internal.api.MyToyotaApiClient;
import org.openhab.binding.mytoyota.internal.api.MyToyotaApiException;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * One vehicle: polls the cloud on the bridge's interval and maps the answers to channels.
 *
 * Reads used (all GET, VIN in a header): electric status (battery, range, charging), telemetry (odometer,
 * distance to empty), location (last parked), vehicle status (doors, windows, lights, warnings) and climate
 * status. Two POSTs wake the car: realtime-status makes it report a fresh state of charge, remote/status
 * refreshes the door/window cache. The car's modem is woken by them, so they are rate-limited: only while
 * charging (bridge setting) or on the refresh channel.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
public class MyToyotaVehicleHandler extends BaseThingHandler {

    private static final int REPOLL_AFTER_WAKE_SECONDS = 45;
    /**
     * A wake asks the car to report; the cloud answers the request at once and the car some seconds to
     * a minute later. One poll 45 s after the wake caught it on the test car every time, but a car on
     * a weak cellular link can be slower (ha_toyota #431 saw stale state of charge after its refresh
     * button), so the poll is repeated, up to this many times, until the electric status carries a
     * timestamp newer than the wake.
     */
    private static final int REPOLLS_AFTER_WAKE = 3;
    private Instant wakeIssuedAt = Instant.EPOCH;
    private int repollsLeft;
    private @Nullable Instant electricReportedAt;

    /** Above a day, a remaining-charge time is Toyota's placeholder rather than an estimate. */
    private static final int MAX_PLAUSIBLE_CHARGE_MINUTES = 1440;

    private final Logger logger = LoggerFactory.getLogger(MyToyotaVehicleHandler.class);

    private String vin = "";
    private @Nullable ScheduledFuture<?> pollJob;
    private @Nullable ScheduledFuture<?> repollJob;
    private Instant lastWake = Instant.EPOCH;
    private boolean charging;
    private @Nullable String usableLevelKey;
    /** Setpoints for a climate start; seeded once from the car's saved settings. */
    private double climateTemperature = 21;
    private int climateDuration = 20;
    private boolean climateSeeded;
    private boolean channelsProvisioned;
    /** This car's entry in the account's vehicle list; null until read, empty when the car is not listed. */
    private @Nullable JsonObject vehicleInfo;
    /** False for a full hybrid or a combustion car: there is no traction battery the cloud reports on. */
    private boolean electricCapable = true;
    private String electricEndpoint = MyToyotaApiClient.ENDPOINT_ELECTRIC_STATUS;
    private String realtimeEndpoint = MyToyotaApiClient.ENDPOINT_ELECTRIC_REALTIME;
    private final Map<String, Integer> readFailures = new HashMap<>();
    private final Map<String, Instant> readRetryAt = new HashMap<>();
    private int pollAttempted;
    private int pollOk;
    private @Nullable String lastReadError;
    private static final int FAILURES_BEFORE_BACKOFF = 3;
    /** When to look at the vehicle list again for a car that was not in it. */
    private Instant vehicleInfoRetryAt = Instant.EPOCH;
    private static final long FAILED_READ_RETRY_S = 3600;
    private Instant lastTripsFetch = Instant.EPOCH;
    private Instant lastServiceFetch = Instant.EPOCH;
    private String lastLocationStamp = "";
    private static final long TRIPS_INTERVAL_S = 3600;
    private static final long SERVICE_INTERVAL_S = 6 * 3600;
    /** Climate options sent with a start: channel id -> "on"/"off" */
    private final Map<String, String> climateOptions = new HashMap<>();
    /** Last states we posted, for the few places where a later step needs them */
    private final Map<String, String> lastSeen = new HashMap<>();

    private @Nullable String items(String channel) {
        return lastSeen.get(channel);
    }

    private final MyToyotaStateDescriptionProvider stateOptions;
    /** The recent trips as the cloud listed them, newest first, id -> trip (summary, scores, hdc; no route). */
    private final java.util.LinkedHashMap<String, JsonObject> recentTrips = new java.util.LinkedHashMap<>();
    /** The newest trip whose route has been fetched, and that route, so an hourly poll costs one call, not two */
    private @Nullable String latestRouteTripId;
    private State latestRoute = UnDefType.UNDEF;
    private static final int RECENT_TRIPS = 20;

    public MyToyotaVehicleHandler(Thing thing, MyToyotaStateDescriptionProvider stateOptions) {
        super(thing);
        this.stateOptions = stateOptions;
    }

    @Override
    public void initialize() {
        vin = getConfigAs(MyToyotaVehicleConfiguration.class).vin.trim().toUpperCase();
        if (vin.length() != 17) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "VIN must have 17 characters");
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        ensureAllChannels();
        startPolling();
    }

    /** The channel groups of the vehicle thing type, in the order of thing-types.xml. */
    private static final String[] CHANNEL_GROUPS = { "battery", "telemetry", "trips", "service", "location", "status",
            "doors", "windows", "lights", "health", "climate", "notifications", "control" };

    /**
     * Puts back every channel the thing type defines that the thing does not have.
     *
     * When the binding's JAR is replaced, a thing from a .things file can be rebuilt by the file
     * provider before the bundle has registered its channel types; core then logs "Could not create
     * channels for channel group ... could not be found" and creates the thing with no channels. State
     * updates still reach the items (they travel by link), so nothing looks wrong - but a command is
     * dropped by core with "non-existing channel", and until 1.9.2 the first poll's provisioning then
     * wrote that empty thing back with only the optional channels on it. On 2026-09-29 the bZ4X stood
     * ONLINE all morning with every command dead, the preheat wake included. The channel builders come
     * from core's own registry, so the channels are exactly the ones the thing type declares.
     */
    private void ensureAllChannels() {
        ThingHandlerCallback callback = getCallback();
        if (callback == null) {
            return;
        }
        List<Channel> channels = new ArrayList<>(getThing().getChannels());
        List<String> restored = new ArrayList<>();
        for (String group : CHANNEL_GROUPS) {
            ChannelGroupUID groupUID = new ChannelGroupUID(getThing().getUID(), group);
            List<ChannelBuilder> builders;
            try {
                builders = callback.createChannelBuilders(groupUID, new ChannelGroupTypeUID(BINDING_ID, group));
            } catch (RuntimeException e) {
                logger.debug("No channel builders for group {} of {}: {}", group, shortVin(), e.getMessage());
                continue;
            }
            for (ChannelBuilder b : builders) {
                Channel c = b.build();
                if (getThing().getChannel(c.getUID()) == null) {
                    channels.add(c);
                    restored.add(c.getUID().getId());
                }
            }
        }
        if (!restored.isEmpty()) {
            updateThing(editThing().withChannels(channels).build());
            logger.info("{}: {} channel(s) put back that the thing had lost (a JAR replace can rebuild a .things thing before the channel types exist): {}",
                    shortVin(), restored.size(), String.join(", ", restored));
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            startPolling();
        } else {
            stopPolling();
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    private synchronized void startPolling() {
        stopPolling();
        MyToyotaAccountHandler account = getAccount();
        if (account == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_UNINITIALIZED);
            return;
        }
        int minutes = Math.max(1, account.getAccountConfig().pollInterval);
        pollJob = scheduler.scheduleWithFixedDelay(this::poll, 5, minutes * 60L, TimeUnit.SECONDS);
    }

    private synchronized void stopPolling() {
        ScheduledFuture<?> job = pollJob;
        if (job != null) {
            job.cancel(true);
            pollJob = null;
        }
        ScheduledFuture<?> re = repollJob;
        if (re != null) {
            re.cancel(true);
            repollJob = null;
        }
    }

    @Override
    public void dispose() {
        stopPolling();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            scheduler.execute(this::poll);
            return;
        }
        String id = channelUID.getId();
        switch (id) {
            case CHANNEL_CONTROL_REFRESH -> {
                if (command == OnOffType.ON) {
                    scheduler.execute(() -> {
                        wake(true);
                        updateState(CHANNEL_CONTROL_REFRESH, OnOffType.OFF);
                        scheduleRepoll();
                    });
                }
            }
            case CHANNEL_TRIPS_SELECT -> {
                String tripId = command.toString();
                updateState(CHANNEL_TRIPS_SELECT, new StringType(tripId));
                scheduler.execute(() -> selectTrip(tripId));
            }
            case CHANNEL_CONTROL_LOCK -> remoteCommand(command == OnOffType.ON ? "door-lock" : "door-unlock", id, command);
            case CHANNEL_CONTROL_HAZARD -> remoteCommand(command == OnOffType.ON ? "hazard-on" : "hazard-off", id, command);
            case CHANNEL_CONTROL_HORN -> {
                if (command == OnOffType.ON) {
                    remoteCommand("sound-horn");
                    updateState(CHANNEL_CONTROL_HORN, OnOffType.OFF);
                }
            }
            case CHANNEL_CONTROL_FIND -> {
                if (command == OnOffType.ON) {
                    remoteCommand("find-vehicle");
                    updateState(CHANNEL_CONTROL_FIND, OnOffType.OFF);
                }
            }
            case CHANNEL_CONTROL_CLIMATE -> climateCommand(command == OnOffType.ON);
            case CHANNEL_CONTROL_CLIMATE_TEMPERATURE -> {
                Double t = commandNumber(command);
                if (t != null) {
                    climateTemperature = t;
                    updateState(CHANNEL_CONTROL_CLIMATE_TEMPERATURE, new QuantityType<>(t, SIUnits.CELSIUS));
                }
            }
            case CHANNEL_CONTROL_CLIMATE_DURATION -> {
                Double d = commandNumber(command);
                if (d != null) {
                    climateDuration = Math.max(1, d.intValue());
                    updateState(CHANNEL_CONTROL_CLIMATE_DURATION, new QuantityType<>(climateDuration, Units.MINUTE));
                }
            }
            case CHANNEL_CONTROL_CHARGE_NOW -> {
                if (command == OnOffType.ON) {
                    JsonObject body = new JsonObject();
                    body.addProperty("command", "CHARGE_NOW");
                    sendRemote(MyToyotaApiClient.ENDPOINT_ELECTRIC_COMMAND, body, "charge-now");
                    updateState(CHANNEL_CONTROL_CHARGE_NOW, OnOffType.OFF);
                }
            }
            case CHANNEL_CONTROL_CHARGE_RESERVATION -> {
                if (command instanceof StringType) {
                    JsonObject body = chargeReservation(command.toString());
                    if (body == null) {
                        updateState(CHANNEL_CONTROL_LAST_RESULT, new StringType("charge-reservation: \""
                                + command + "\" is not DAY HH:MM, DAY start HH:MM or DAY end HH:MM"));
                    } else {
                        sendRemote(MyToyotaApiClient.ENDPOINT_ELECTRIC_COMMAND, body, "charge-reservation");
                    }
                }
            }
            case CHANNEL_CONTROL_TRUNK_LOCK -> remoteCommand(command == OnOffType.ON ? "trunk-lock" : "trunk-unlock", id, command);
            case CHANNEL_CONTROL_ENGINE -> remoteCommand(command == OnOffType.ON ? "engine-start" : "engine-stop", id, command);
            case CHANNEL_CONTROL_HEADLIGHTS -> remoteCommand(command == OnOffType.ON ? "headlight-on" : "headlight-off", id, command);
            case CHANNEL_CONTROL_BUZZER -> oneShot(id, command, "buzzer-warning");
            case CHANNEL_CONTROL_WINDOWS_OPEN -> oneShot(id, command, "power-window-on");
            case CHANNEL_CONTROL_WINDOWS_CLOSE -> oneShot(id, command, "power-window-close");
            case CHANNEL_CONTROL_VENTILATION -> oneShot(id, command, "ventilation-on");
            case CHANNEL_CONTROL_DEFROST_FRONT, CHANNEL_CONTROL_DEFROST_REAR, CHANNEL_CONTROL_STEERING_HEATER,
                    CHANNEL_CONTROL_MIRROR_HEATER, CHANNEL_CONTROL_SEAT_DRIVER, CHANNEL_CONTROL_SEAT_PASSENGER,
                    CHANNEL_CONTROL_SEAT_REAR_LEFT, CHANNEL_CONTROL_SEAT_REAR_RIGHT -> {
                if (command instanceof OnOffType) {
                    climateOptions.put(id, command == OnOffType.ON ? "on" : "off");
                    updateState(id, (OnOffType) command);
                }
            }
            default -> {
                // read-only channel
            }
        }
    }

    // ------------------------------------------------------------ remote commands

    /** {"command":"door-lock"} and friends on /v1/global/remote/command */
    private void remoteCommand(String name) {
        remoteCommand(name, null, null);
    }

    /**
     * Same, for a command channel that mirrors a state of the car: once the cloud accepts the request the channel
     * shows the commanded state at once instead of the old mirrored one, so the UI does not flick back for the
     * 45 s until the confirming poll. If the car refuses, that poll puts the real state back.
     */
    private void remoteCommand(String name, @Nullable String channel, @Nullable Command expected) {
        JsonObject body = new JsonObject();
        body.addProperty("command", name);
        sendRemote(MyToyotaApiClient.ENDPOINT_COMMAND, body, name, channel, expected);
    }

    /** Climate start with the held temperature and duration, or stop. */
    private void climateCommand(boolean start) {
        JsonObject body = new JsonObject();
        body.addProperty("command", start ? "start" : "stop");
        if (start) {
            JsonObject temp = new JsonObject();
            temp.addProperty("value", climateTemperature);
            temp.addProperty("unit", "C");
            body.add("temperature", temp);
            body.addProperty("duration", climateDuration);
            // the options the app keeps under "climate schedule", only those the car has channels for
            JsonObject heating = new JsonObject();
            putOption(heating, "frontDefroster", CHANNEL_CONTROL_DEFROST_FRONT);
            putOption(heating, "rearDefogger", CHANNEL_CONTROL_DEFROST_REAR);
            putOption(heating, "steeringHeater", CHANNEL_CONTROL_STEERING_HEATER);
            putOption(heating, "mirrorHeater", CHANNEL_CONTROL_MIRROR_HEATER);
            if (heating.size() > 0) {
                body.add("heatingOptions", heating);
            }
            // Seats are not on/off to the cloud: since 2026-10-22 it answers 400 CTP-REMOTE-40005
            // "Allowed values (off|heater|ventilation)" to "on", which it had accepted until the day
            // before. A switch channel means the heater; ventilation has no channel yet.
            JsonObject seats = new JsonObject();
            putSeatOption(seats, "driverSeat", CHANNEL_CONTROL_SEAT_DRIVER);
            putSeatOption(seats, "passengerSeat", CHANNEL_CONTROL_SEAT_PASSENGER);
            putSeatOption(seats, "rearDriverSeat", CHANNEL_CONTROL_SEAT_REAR_LEFT);
            putSeatOption(seats, "rearPassengerSeat", CHANNEL_CONTROL_SEAT_REAR_RIGHT);
            if (seats.size() > 0) {
                body.add("seatOptions", seats);
            }
            body.addProperty("saveSettings", true);   // so the app's "climate schedule" shows the same
        }
        sendRemote(MyToyotaApiClient.ENDPOINT_CLIMATE_CONTROL, body, start ? "climate-start" : "climate-stop",
                CHANNEL_CONTROL_CLIMATE, OnOffType.from(start));
    }

    /**
     * Sends a command, shows the cloud's return code on lastCommandResult, and polls the car 45 s later so
     * the state channels confirm what happened. Return code 000000 means the gateway accepted the request;
     * whether the car did it is only visible in the state channels afterwards.
     */
    private void sendRemote(String endpoint, JsonObject body, String label) {
        sendRemote(endpoint, body, label, null, null);
    }

    private void sendRemote(String endpoint, JsonObject body, String label, @Nullable String channel,
            @Nullable Command expected) {
        scheduler.execute(() -> {
            MyToyotaAccountHandler account = getAccount();
            MyToyotaApiClient client = account == null ? null : account.getClient();
            if (client == null) {
                updateState(CHANNEL_CONTROL_LAST_RESULT, new StringType(label + ": account offline"));
                return;
            }
            try {
                JsonObject r = client.post(endpoint, vin, body);
                String code = returnCode(r);
                String msg = firstMessage(r);
                String result = label + ": " + (code == null ? "no return code" : code)
                        + (msg == null ? "" : " (" + msg + ")");
                logger.info("Remote command on {}: {}", shortVin(), result);
                updateState(CHANNEL_CONTROL_LAST_RESULT, new StringType(result));
                if (code == null || "000000".equals(code)) {
                    commandAccepted(label, Instant.now());   // the car may still refuse it - see updateNotifications
                }
                if (channel != null && expected instanceof State expectedState && "000000".equals(code)) {
                    updateState(channel, expectedState);   // accepted: show it now, the repoll confirms or corrects
                }
                lastWake = Instant.now();
                updateState(CHANNEL_CONTROL_LAST_WAKE, new DateTimeType(ZonedDateTime.now()));
                if (label.startsWith("climate")) {
                    try {
                        client.post(MyToyotaApiClient.ENDPOINT_CLIMATE_REFRESH, vin);   // faster confirmation
                    } catch (MyToyotaApiException e) {
                        logger.debug("Climate refresh after {} failed: {}", label, e.getMessage());
                    }
                }
                scheduleRepoll();
            } catch (MyToyotaApiException e) {
                // CTP-REMOTE-40006 "Missing/Invalid remote command request" is the EU backend's way of
                // saying the car does not offer this command: hazard-off on the bZ4X (2026-09-24),
                // find-vehicle on the same car (2026-09-29). Not a fault, so not a WARN, and said in
                // words the sitemap can show instead of a 400 with a JSON body.
                String m = e.getMessage() == null ? "" : e.getMessage();
                java.util.regex.Matcher code = java.util.regex.Pattern.compile("CTP-[A-Z]+-\\d{5}").matcher(m);
                String ctp = code.find() ? code.group() : null;
                if ("CTP-REMOTE-40006".equals(ctp)) {
                    logger.info("Remote command {} on {}: not offered for this car ({})", label, shortVin(), ctp);
                    updateState(CHANNEL_CONTROL_LAST_RESULT,
                            new StringType(label + ": not offered for this car (" + ctp + ")"));
                } else {
                    logger.warn("Remote command {} on {} failed: {}", label, shortVin(), m);
                    updateState(CHANNEL_CONTROL_LAST_RESULT,
                            new StringType(label + ": failed" + (ctp == null ? ", " + m : " (" + ctp + ")")));
                }
            }
        });
    }

    /** The cloud's return code; the electric command endpoint can spell it "ReturnCode" (pytoyoda #340). */
    static @Nullable String returnCode(JsonObject resp) {
        JsonObject p = object(resp, "payload");
        String code = string(p, "returnCode");
        return code != null ? code : string(p, "ReturnCode");
    }

    private static @Nullable String firstMessage(JsonObject resp) {
        JsonObject status = object(resp, "status");
        if (status == null) {
            return null;
        }
        JsonElement msgs = status.get("messages");
        if (msgs == null || !msgs.isJsonArray() || msgs.getAsJsonArray().isEmpty()) {
            return null;
        }
        JsonElement first = msgs.getAsJsonArray().get(0);
        return first.isJsonObject() ? string(first.getAsJsonObject(), "description") : null;
    }

    private static @Nullable Double commandNumber(Command command) {
        if (command instanceof QuantityType<?> q) {
            return q.doubleValue();
        }
        if (command instanceof DecimalType d) {
            return d.doubleValue();
        }
        return null;
    }

    // ------------------------------------------------------------------ polling

    private @Nullable MyToyotaAccountHandler getAccount() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        return bridge.getHandler() instanceof MyToyotaAccountHandler h ? h : null;
    }

    private void poll() {
        MyToyotaAccountHandler account = getAccount();
        MyToyotaApiClient client = account == null ? null : account.getClient();
        if (account == null || client == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        try {
            int wakeMinutes = account.getAccountConfig().wakeWhileCharging;
            if (charging && wakeMinutes > 0
                    && Instant.now().isAfter(lastWake.plusSeconds(wakeMinutes * 60L))) {
                wake(false);
            }
            if (vehicleInfo == null && Instant.now().isAfter(vehicleInfoRetryAt)) {
                loadVehicleInfo(account);
            }
            // Every read on its own, so one endpoint a car does not have cannot take the rest of it
            // offline. Until 1.8.0 the electric status was asked of every car and its failure ended
            // the poll: a Yaris or a Corolla hybrid stood OFFLINE with odometer, fuel, trips and
            // doors all available behind it. pytoyoda gates that read on the car being electric and
            // treats a failure as optional; both are done here.
            pollAttempted = 0;
            pollOk = 0;
            if (electricCapable) {
                read("electric status", () -> readElectric(client), this::updateElectric);
                if (repollsLeft > 0) {
                    Instant reported = electricReportedAt;
                    if (reported != null && reported.isAfter(wakeIssuedAt)) {
                        repollsLeft = 0;                       // the car has answered the wake
                    } else if (--repollsLeft > 0) {
                        logger.debug("{} has not reported since the wake at {}; polling again in {} s", shortVin(),
                                wakeIssuedAt, REPOLL_AFTER_WAKE_SECONDS);
                        scheduleRepoll();
                    } else {
                        logger.debug("{} did not report after the wake at {}; giving up until the next poll",
                                shortVin(), wakeIssuedAt);
                    }
                }
            }
            read("telemetry", () -> client.get(MyToyotaApiClient.ENDPOINT_TELEMETRY, vin), this::updateTelemetry);
            read("location", () -> client.get(MyToyotaApiClient.ENDPOINT_LOCATION, vin), this::updateLocation);
            read("vehicle status", () -> client.get(MyToyotaApiClient.ENDPOINT_VEHICLE_STATUS, vin), this::updateVehicleStatus);
            read("climate status", () -> client.get(MyToyotaApiClient.ENDPOINT_CLIMATE_STATUS, vin), this::updateClimate);
            read("notifications", () -> client.get(MyToyotaApiClient.ENDPOINT_NOTIFICATIONS, vin), this::updateNotifications);
            read("health", () -> client.get(MyToyotaApiClient.ENDPOINT_HEALTH, vin), this::updateHealth);
            // trips: hourly, and right after the car parks (its position timestamp moves)
            String locStamp = String.valueOf(items(CHANNEL_LOCATION_TIMESTAMP));
            boolean parkedSince = !locStamp.equals(lastLocationStamp);
            if (parkedSince || Instant.now().isAfter(lastTripsFetch.plusSeconds(TRIPS_INTERVAL_S))) {
                updateTrips(client);
                lastTripsFetch = Instant.now();
                lastLocationStamp = locStamp;
            }
            if (Instant.now().isAfter(lastServiceFetch.plusSeconds(SERVICE_INTERVAL_S))) {
                read("service history", () -> client.get(MyToyotaApiClient.ENDPOINT_SERVICE_HISTORY, vin), this::updateService);
                lastServiceFetch = Instant.now();
            }
            if (!climateSeeded) {
                read("climate settings", () -> client.get(MyToyotaApiClient.ENDPOINT_CLIMATE_SETTINGS, vin), this::seedClimateSettings);
            }
            updateState(CHANNEL_CONTROL_LAST_POLL, new DateTimeType(ZonedDateTime.now()));
            // Nothing answered - whether every read failed or every read is waiting out its hourly
            // backoff. Either way the car is not there, and the thing must say so; 1.8.0 and 1.8.1
            // fell through to ONLINE while all reads were backed off, so a car the cloud had dropped
            // showed ONLINE for 55 minutes of every hour.
            if (pollOk == 0) {
                String why = lastReadError;
                throw new MyToyotaApiException(why == null ? "no read answered" : why);
            }
            lastReadError = null;
            if (getThing().getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
                restOneShotChannels();
            }
            account.reportCommunication(true, null);
        } catch (MyToyotaApiException e) {
            logger.debug("Poll of {} failed: {}", shortVin(), e.getMessage());
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            account.reportCommunication(false, e.getMessage());
        } catch (RuntimeException e) {
            logger.warn("Unexpected answer while polling {}: {}", shortVin(), e.toString());
        }
    }

    @FunctionalInterface
    private interface ApiRead {
        JsonObject get() throws MyToyotaApiException;
    }

    /**
     * One endpoint of the poll. A failure is logged and counted, never thrown: the other reads go on,
     * and the thing only goes offline when every read of a poll failed. After three failures in a row
     * an endpoint is retried hourly instead of every poll - a car that lacks it will lack it tomorrow
     * too, and the log should say so once, not every five minutes.
     */
    private boolean read(String name, ApiRead call, java.util.function.Consumer<JsonObject> apply) {
        Instant retryAt = readRetryAt.get(name);
        if (retryAt != null && Instant.now().isBefore(retryAt)) {
            return false;                              // backed off, not attempted
        }
        pollAttempted++;
        try {
            apply.accept(call.get());
            pollOk++;
            if (readFailures.remove(name) != null) {
                readRetryAt.remove(name);
                logger.info("{} of {} answers again", name, shortVin());
            }
            return true;
        } catch (MyToyotaApiException e) {
            int n = readFailures.merge(name, 1, Integer::sum);
            lastReadError = name + ": " + e.getMessage();
            if (n >= FAILURES_BEFORE_BACKOFF) {
                readRetryAt.put(name, Instant.now().plusSeconds(FAILED_READ_RETRY_S));
            }
            if (n == FAILURES_BEFORE_BACKOFF) {
                logger.info("{} of {} failed {} times ({}); the rest of the car is polled as before, this is retried hourly",
                        name, shortVin(), n, e.getMessage());
            } else {
                logger.debug("{} of {} failed: {}", name, shortVin(), e.getMessage());
            }
            return false;
        }
    }

    /**
     * The electric status, from the route that answers. Toyota fenced /v1/global/remote/electric/status
     * behind AWS SigV4 in September 2026 and the app moved to /v1/vehicle/electric/status (pytoyoda
     * 5.2.8); the global route still answers for the test car, so it is tried first and a 403 switches
     * this handler to the new one for good.
     */
    private JsonObject readElectric(MyToyotaApiClient client) throws MyToyotaApiException {
        try {
            return client.get(electricEndpoint, vin);
        } catch (MyToyotaApiException e) {
            if (e.getStatusCode() == 403 && MyToyotaApiClient.ENDPOINT_ELECTRIC_STATUS.equals(electricEndpoint)) {
                logger.info("Electric status of {} answered 403 on {}; using {} from now on", shortVin(),
                        electricEndpoint, MyToyotaApiClient.ENDPOINT_ELECTRIC_STATUS_V2);
                electricEndpoint = MyToyotaApiClient.ENDPOINT_ELECTRIC_STATUS_V2;
                return client.get(electricEndpoint, vin);
            }
            throw e;
        }
    }

    /**
     * What the account's vehicle list says about this car: its properties, whether it has a battery
     * worth asking about, and which command channels it can use. Read once; a car that is not in the
     * list is polled without any of it, and said so once.
     *
     * Until 1.8.0 the properties were written by discovery only, so a thing from a .things file showed
     * nothing but "vendor: Toyota" - which is what the first forum report looked like.
     */
    private void loadVehicleInfo(MyToyotaAccountHandler account) {
        JsonObject vehicle;
        try {
            vehicle = account.findVehicle(vin);
        } catch (MyToyotaApiException e) {
            logger.debug("Could not read the vehicle list for {}: {}", shortVin(), e.getMessage());
            return;                                    // try again next poll
        }
        if (vehicle == null) {
            // A car can leave the account and come back: on 2026-09-26 the MyToyota cloud dropped
            // the test car ("successfully removed from the app") and the owner had to add the VIN
            // again. The list is therefore read again every hour rather than once, so a car that
            // returns gets its properties and channels without a restart.
            logger.info("{} is not in the account's vehicle list; polled without capabilities, list read again in an hour",
                    shortVin());
            vehicleInfoRetryAt = Instant.now().plusSeconds(FAILED_READ_RETRY_S);
            channelsProvisioned = true;
            return;
        }
        vehicleInfo = vehicle;
        electricCapable = MyToyotaVehicleInfo.electricCapable(vehicle);
        Map<String, String> props = editProperties();
        props.putAll(MyToyotaVehicleInfo.properties(vehicle));
        updateProperties(props);
        logger.info("{} is a {} {} ({}); electric status {}", shortVin(), MyToyotaVehicleInfo.text(vehicle, "modelName"),
                MyToyotaVehicleInfo.text(vehicle, "modelYear"), MyToyotaVehicleInfo.vehicleType(vehicle),
                electricCapable ? "is polled" : "is not polled - no traction battery the cloud reports on");
        provisionOptionalChannels(vehicle);
    }

    /** Asks the car for a fresh state of charge (and, if full, for fresh door/window state). */
    private void wake(boolean full) {
        MyToyotaAccountHandler account = getAccount();
        MyToyotaApiClient client = account == null ? null : account.getClient();
        if (client == null) {
            return;
        }
        try {
            JsonObject r = postRealtime(client);
            if (full) {
                client.post(MyToyotaApiClient.ENDPOINT_REFRESH_STATUS, vin);
            }
            lastWake = Instant.now();
            wakeIssuedAt = lastWake;
            repollsLeft = REPOLLS_AFTER_WAKE;
            updateState(CHANNEL_CONTROL_LAST_WAKE, new DateTimeType(ZonedDateTime.now()));
            String code = returnCode(r);
            if (code != null && !"000000".equals(code)) {
                logger.debug("Wake of {} answered returnCode {}", shortVin(), code);
            }
        } catch (MyToyotaApiException e) {
            logger.debug("Wake of {} failed: {}", shortVin(), e.getMessage());
        }
    }

    /**
     * The wake for a fresh state of charge, on the route the app uses since autumn 2026 (pytoyoda #337, 6.1.0).
     * The route before it still answers Success, but on 2026-10-05 the test car reported after none of six such wakes.
     * Should the cloud refuse the new route for an account (403 or 404), the old one is used from then on.
     */
    JsonObject postRealtime(MyToyotaApiClient client) throws MyToyotaApiException {
        try {
            return client.post(realtimeEndpoint, vin);
        } catch (MyToyotaApiException e) {
            if ((e.getStatusCode() == 403 || e.getStatusCode() == 404)
                    && MyToyotaApiClient.ENDPOINT_ELECTRIC_REALTIME.equals(realtimeEndpoint)) {
                logger.info("Wake of {} answered {} on {}; using {} from now on", shortVin(), e.getStatusCode(),
                        realtimeEndpoint, MyToyotaApiClient.ENDPOINT_ELECTRIC_REALTIME_V1);
                realtimeEndpoint = MyToyotaApiClient.ENDPOINT_ELECTRIC_REALTIME_V1;
                return client.post(realtimeEndpoint, vin);
            }
            throw e;
        }
    }

    private synchronized void scheduleRepoll() {
        ScheduledFuture<?> re = repollJob;
        if (re != null) {
            re.cancel(false);
        }
        repollJob = scheduler.schedule(this::poll, REPOLL_AFTER_WAKE_SECONDS, TimeUnit.SECONDS);
    }

    // ----------------------------------------------------------------- mapping

    private void updateElectric(JsonObject resp) {
        JsonObject p = payload(resp);
        updateState(CHANNEL_BATTERY_LEVEL, quantity(p.get("batteryLevel"), Units.PERCENT));
        updateState(CHANNEL_BATTERY_RANGE, distance(p.get("evRange")));
        updateState(CHANNEL_BATTERY_RANGE_AC, distance(p.get("evRangeWithAc")));
        String status = string(p, "chargingStatus");
        updateState(CHANNEL_BATTERY_CHARGING, status == null ? UnDefType.UNDEF : new StringType(status));
        charging = status != null && status.toLowerCase().contains("charging");
        updateState(CHANNEL_BATTERY_CHARGING_ACTIVE, OnOffType.from(charging));
        updateState(CHANNEL_BATTERY_REMAINING_TIME, remainingChargeTime(p));
        updateState(CHANNEL_BATTERY_TIMESTAMP, dateTime(string(p, "lastUpdateTimestamp")));
        try {
            String stamp = string(p, "lastUpdateTimestamp");
            electricReportedAt = stamp == null ? null : Instant.parse(stamp);
        } catch (DateTimeParseException e) {
            electricReportedAt = null;
        }
        // plug-in hybrids: the usable part of the battery, and fuel + EV range together
        updateState(CHANNEL_BATTERY_USABLE_LEVEL, usableBatteryLevel(p));
        updateState(CHANNEL_BATTERY_TOTAL_RANGE, totalRange(p));
        // The payload carries more than this in some states - charging schedules and the
        // car's own next charging event among them - and none of it has been seen from the
        // car here yet, because the one capture was taken while it stood idle. Logged whole
        // at debug level so a channel can be built on an observed shape rather than a guess.
        logger.debug("Electric status payload: {}", p);
        updateState(CHANNEL_BATTERY_SCHEDULE, chargeSchedules(p.get("chargingSchedules")));
        updateState(CHANNEL_BATTERY_NEXT_EVENT, nextChargingEvent(object(p, "nextChargingEvent")));
    }

    private static final String[] DAY_KEYS = { "mon", "tue", "wed", "thu", "fri", "sat", "sun" };
    private static final String[] DAY_NAMES = { "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY",
            "SUNDAY" };

    /** "HH:MM" from {"hour":3,"minute":0}, or null. */
    private static @Nullable String hhmm(@Nullable JsonObject t) {
        Double h = number(t == null ? null : t.get("hour"));
        Double m = number(t == null ? null : t.get("minute"));
        return h == null || m == null ? null
                : String.format(java.util.Locale.ROOT, "%02d:%02d", h.intValue(), m.intValue());
    }

    /**
     * The car's charging schedules (electric status "chargingSchedules", after pytoyoda's
     * ChargingSchedule: id, enabled, type, startTime {hour, minute}, endTime, days {mon..sun: 0/1}),
     * one per line. UNDEF when the car does not send the field, "none" when it sends an empty list.
     * Until 1.9.9 the days and times were read from the schedule itself rather than from "days" and
     * "startTime", which no car sends; no car here sends schedules at all (a bZ4X, October 2026), so
     * this is still written to the documented shape and not to an observed one.
     */
    private static State chargeSchedules(@Nullable JsonElement e) {
        if (e == null || !e.isJsonArray()) {
            return UnDefType.UNDEF;
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement el : e.getAsJsonArray()) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject sc = el.getAsJsonObject();
            JsonElement en = sc.get("enabled");
            boolean on = en != null && en.isJsonPrimitive() && en.getAsBoolean();
            StringBuilder days = new StringBuilder();
            JsonObject d = object(sc, "days");
            for (int i = 0; i < DAY_KEYS.length; i++) {
                Double v = number(d == null ? null : d.get(DAY_KEYS[i]));
                if (v != null && v.intValue() != 0) {
                    days.append(days.length() == 0 ? "" : " ")
                            .append(DAY_NAMES[i].charAt(0)).append(DAY_NAMES[i].substring(1, 3).toLowerCase());
                }
            }
            String start = hhmm(object(sc, "startTime"));
            String end = hhmm(object(sc, "endTime"));
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(on ? "on" : "off").append(" · ").append(days.length() == 0 ? "no days" : days)
                    .append(" · ").append(start == null ? "?" : start).append(end == null ? "" : "-" + end);
        }
        return new StringType(sb.length() == 0 ? "none" : sb.toString());
    }

    /** "SUNDAY start 03:00" / "SUNDAY end 07:00" from {"weekDay":..,"startTime":{..},"endTime":{..}}. */
    private static State nextChargingEvent(@Nullable JsonObject ev) {
        String day = string(ev, "weekDay");
        if (ev == null || day == null) {
            return UnDefType.UNDEF;
        }
        String start = hhmm(object(ev, "startTime"));
        String end = hhmm(object(ev, "endTime"));
        if (start == null && end == null) {
            return UnDefType.UNDEF;
        }
        return new StringType(day + (start != null ? " start " + start : "") + (end != null ? " end " + end : ""));
    }

    /**
     * {"command":"RESERVE_CHARGE","reservationCharge":{...}} from "SUNDAY 03:00" or "SUNDAY start 03:00" (charging
     * starts then) or "SUNDAY end 07:00" (done by then), the words battery#nextChargingEvent reads back. Days may be
     * written in full or as three letters, in any case. Null when the text is not understood.
     *
     * The event is a start or an end, never both: until 1.9.14 this sent chargeType "startOnly"/"startEnd", the
     * words of the weekly schedules, and took a window; pytoyoda #340 (6.1.0) separated the two. Untested on a car.
     */
    static @Nullable JsonObject chargeReservation(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\s*([A-Za-z]+)\\s+(?:(start|end)\\s+)?(\\d{1,2}):(\\d{2})\\s*",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(text);
        if (!m.matches()) {
            return null;
        }
        String d = m.group(1).toUpperCase(java.util.Locale.ROOT);
        String day = null;
        for (String n : DAY_NAMES) {
            if (n.equals(d) || (d.length() == 3 && n.startsWith(d))) {
                day = n;
            }
        }
        int hour = Integer.parseInt(m.group(3)), minute = Integer.parseInt(m.group(4));
        if (day == null || hour > 23 || minute > 59) {
            return null;
        }
        boolean end = "end".equalsIgnoreCase(m.group(2));
        JsonObject time = new JsonObject();
        time.addProperty("hour", hour);
        time.addProperty("minute", minute);
        JsonObject res = new JsonObject();
        res.addProperty("chargeType", end ? "SET_CHARGING_END_TIME" : "SET_CHARGING_START_TIME");
        res.addProperty("day", day);
        res.add(end ? "endTime" : "startTime", time);
        JsonObject body = new JsonObject();
        body.addProperty("command", "RESERVE_CHARGE");
        body.add("reservationCharge", res);
        return body;
    }

    /**
     * Minutes to a full charge, with Toyota's sentinel filtered out.
     *
     * The backend sends a placeholder - 65535 and 65335 have both been seen - in this field
     * when the car is not charging, and left alone that renders as forty-five days remaining.
     * Above a day it is not believable unless the car is charging, and then it is: a slow
     * trickle really can take that long, and there is nothing else to tell the two apart.
     * Same rule pytoyoda settled on in 5.2.5.
     */
    /**
     * The usable part of a plug-in hybrid's battery. Which key carries it is not known: 1.8.0 read
     * "phevUsableBatteryLevel", a name that appears neither in pytoyoda 5.2.9 nor in the payload of
     * the 2025 RAV4 PHEV on the forum, so the channel stayed UNDEF on exactly the cars it was
     * written for (2026-09-29). Rather than guess another name, any numeric field whose name
     * contains "usable" is taken, and the one that matched is logged once so the real name can be
     * written down here. UNDEF when the car reports no such field, which is every car seen so far.
     */
    private State usableBatteryLevel(@Nullable JsonObject p) {
        if (p == null) {
            return UnDefType.UNDEF;
        }
        for (Map.Entry<String, JsonElement> e : p.entrySet()) {
            if (!e.getKey().toLowerCase(Locale.ROOT).contains("usable")) {
                continue;
            }
            State q = quantity(e.getValue(), Units.PERCENT);
            if (!(q instanceof UnDefType)) {
                if (!e.getKey().equals(usableLevelKey)) {
                    usableLevelKey = e.getKey();
                    logger.info("{} reports its usable battery level as \"{}\"; please pass that name on", shortVin(),
                            e.getKey());
                }
                return q;
            }
        }
        return UnDefType.UNDEF;
    }

    private State remainingChargeTime(@Nullable JsonObject p) {
        Double v = number(p == null ? null : p.get("remainingChargeTime"));
        if (v == null) {
            return UnDefType.UNDEF;
        }
        if (v > MAX_PLAUSIBLE_CHARGE_MINUTES && !charging) {
            logger.debug("Ignoring implausible remainingChargeTime {} while not charging", v);
            return UnDefType.UNDEF;
        }
        return new QuantityType<>(v, Units.MINUTE);
    }

    private void updateTelemetry(JsonObject resp) {
        JsonObject p = payload(resp);
        // Logged for the same reason as the electric payload: when an owner reports that a channel
        // carries the wrong figure, the only way to tell a binding fault from what the cloud
        // actually sent is to see the field. A 2025 RAV4 PHEV owner reported fuelLevel reading as
        // the battery percentage (2026-09-30) and there is no path in this binding from a battery
        // field to that channel, so the answer has to be in here.
        logger.debug("Telemetry payload: {}", p);
        updateState(CHANNEL_TELEMETRY_ODOMETER, distance(p.get("odometer")));
        updateState(CHANNEL_TELEMETRY_DTE, distance(p.get("distanceToEmpty")));
        updateState(CHANNEL_TELEMETRY_FUEL, quantity(p.get("fuelLevel"), Units.PERCENT));   // null on a battery EV
        updateState(CHANNEL_TELEMETRY_TIMESTAMP, dateTime(string(p, "timestamp")));
    }

    private void updateLocation(JsonObject resp) {
        JsonObject p = payload(resp);
        JsonObject loc = object(p, "vehicleLocation");
        if (loc == null) {
            updateState(CHANNEL_LOCATION_POSITION, UnDefType.UNDEF);
            return;
        }
        Double lat = number(loc.get("latitude"));
        Double lon = number(loc.get("longitude"));
        updateState(CHANNEL_LOCATION_POSITION, lat == null || lon == null ? UnDefType.UNDEF
                : new PointType(new DecimalType(lat), new DecimalType(lon)));
        String name = string(loc, "displayName");
        updateState(CHANNEL_LOCATION_NAME, name == null ? UnDefType.UNDEF : new StringType(name));
        State acquired = dateTime(string(loc, "locationAcquisitionDatetime"));
        updateState(CHANNEL_LOCATION_TIMESTAMP, acquired);
        lastSeen.put(CHANNEL_LOCATION_TIMESTAMP, acquired.toString());
        // Two different times, and the difference matters. The one above is when the car
        // fixed its position; this one is when the backend last had anything from the car at
        // all. Half an hour apart in the first capture taken here. A car that has gone quiet
        // - modem asleep on a tired 12 V battery, for instance - keeps its old fix and stops
        // advancing this, which is the only way to tell "has not moved" from "is not there".
        updateState(CHANNEL_LOCATION_REPORTED, dateTime(string(p, "lastTimestamp")));
    }

    void updateVehicleStatus(JsonObject resp) {
        JsonObject p = payload(resp);
        String overall = string(p, "overallStatus");
        updateState(CHANNEL_STATUS_OVERALL, overall == null ? UnDefType.UNDEF : new StringType(overall));
        Double warnings = number(p.get("overallWarningCounts"));
        updateState(CHANNEL_STATUS_WARNINGS,
                warnings == null ? UnDefType.UNDEF : new DecimalType(warnings.intValue()));
        updateState(CHANNEL_STATUS_TIMESTAMP, dateTime(string(p, "lastUpdateTimestamp")));

        JsonObject doors = object(p, "doors");
        if (doors != null) {
            boolean allLocked = true, anyLockKnown = false, anyOpen = false;
            for (Map.Entry<String, JsonElement> e : doors.entrySet()) {
                if (!e.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject door = e.getValue().getAsJsonObject();
                String lock = nested(door, "lockStatus", "status");
                if (lock != null) {
                    anyLockKnown = true;
                    allLocked &= "locked".equalsIgnoreCase(lock);
                }
                String open = nested(door, "openStatus", "status");
                if (open != null && !"hood".equals(e.getKey()) && !"rearBack".equals(e.getKey())) {
                    anyOpen |= isOpen(open);
                }
            }
            updateState(CHANNEL_STATUS_LOCKED, anyLockKnown ? OnOffType.from(allLocked) : UnDefType.UNDEF);
            // the lock command channel mirrors the car, so a Switch item shows the real state
            updateState(CHANNEL_CONTROL_LOCK, anyLockKnown ? OnOffType.from(allLocked) : UnDefType.UNDEF);
            updateState(CHANNEL_STATUS_DOOR_OPEN, anyOpen ? OpenClosedType.OPEN : OpenClosedType.CLOSED);
            updateState(CHANNEL_STATUS_TRUNK_OPEN, openClosed(nested(object(doors, "rearBack"), "openStatus", "status")));
            String trunkLock = nested(object(doors, "rearBack"), "lockStatus", "status");
            if (getThing().getChannel(CHANNEL_CONTROL_TRUNK_LOCK) != null) {
                updateState(CHANNEL_CONTROL_TRUNK_LOCK, trunkLock == null ? UnDefType.UNDEF : OnOffType.from("locked".equalsIgnoreCase(trunkLock)));
            }
            updateState(CHANNEL_STATUS_HOOD_OPEN, openClosed(nested(object(doors, "hood"), "openStatus", "status")));
        }

        // per-door detail, as the app's status page shows it
        for (String d : DOORS) {
            JsonObject door = object(doors, d);
            String lock = nested(door, "lockStatus", "status");
            String open = nested(door, "openStatus", "status");
            updateState(GROUP_DOORS + d + "Locked", lock == null ? UnDefType.UNDEF : OnOffType.from("locked".equalsIgnoreCase(lock)));
            updateState(GROUP_DOORS + d + "Open", openClosed(open));
        }
        updateState(CHANNEL_DOORS_HOOD, openClosed(nested(object(doors, "hood"), "openStatus", "status")));
        JsonObject seat = object(p, "rearSeatReminder");
        if (seat != null) {
            JsonElement w = seat.get("warning");
            String reason = string(seat, "reason");
            updateState(CHANNEL_DOORS_REAR_SEAT, w != null && w.isJsonPrimitive() && w.getAsBoolean()
                    ? new StringType("warning" + (reason == null ? "" : ": " + reason))
                    : new StringType(reason == null ? "ok" : reason));
        }

        JsonObject windows = object(p, "windows");
        if (windows != null) {
            for (String wn : WINDOWS) {
                String st = string(object(windows, wn), "status");
                updateState(GROUP_WINDOWS + wn, st == null ? UnDefType.UNDEF : new StringType(st));
            }
            boolean anyOpen = false;
            for (Map.Entry<String, JsonElement> e : windows.entrySet()) {
                if (e.getValue().isJsonObject()) {
                    anyOpen |= isOpen(string(e.getValue().getAsJsonObject(), "status"));
                }
            }
            updateState(CHANNEL_STATUS_WINDOW_OPEN, anyOpen ? OpenClosedType.OPEN : OpenClosedType.CLOSED);
        }

        JsonObject lights = object(p, "lights");
        if (lights != null) {
            for (String ln : LIGHTS) {
                String st = nested(lights, ln, "status");
                updateState(GROUP_LIGHTS + ln, st == null ? UnDefType.UNDEF : OnOffType.from("on".equalsIgnoreCase(st)));
            }
            String hazard = nested(lights, "hazard", "status");
            State hazardState = hazard == null ? UnDefType.UNDEF : OnOffType.from("on".equalsIgnoreCase(hazard));
            updateState(CHANNEL_STATUS_HAZARD, hazardState);
            updateState(CHANNEL_CONTROL_HAZARD, hazardState);
        }
    }

    /**
     * The climate-status payload, all of it.
     *
     * Off, the car answers with nothing but {@code {"status":"stopped"}}; the rest of the
     * fields appear only while it is starting or running. There is no countdown in the
     * payload - the app's "3:10 left" is arithmetic on {@code startedAt} and
     * {@code duration}, and that is what the remaining channel carries.
     */
    private void updateClimate(JsonObject resp) {
        JsonObject p = payload(resp);
        String status = string(p, "status");
        updateState(CHANNEL_CLIMATE_STATUS, status == null ? UnDefType.UNDEF : new StringType(status));
        // the climate command channel mirrors the car: ON while starting or running
        boolean on = status != null && !"stopped".equalsIgnoreCase(status) && !"off".equalsIgnoreCase(status);
        updateState(CHANNEL_CONTROL_CLIMATE, status == null ? UnDefType.UNDEF : OnOffType.from(on));

        Instant startedAt = null;
        String started = string(p, "startedAt");
        if (started != null) {
            try {
                startedAt = Instant.parse(started);
            } catch (DateTimeParseException e) {
                logger.debug("Climate startedAt not an instant: {}", started);
            }
        }
        // Stopped, the payload is {"status":"stopped"} and nothing else. The details of the last run
        // are worth more than UNDEF on a page looked at after the preheat (owner, 2026-10-12): the
        // start, the cabin and target temperature keep their last values, and the remaining time
        // goes to 0 min. Only a payload that carries the field replaces it.
        if (startedAt != null) {
            updateState(CHANNEL_CLIMATE_STARTED, new DateTimeType(ZonedDateTime.ofInstant(startedAt, ZoneId.systemDefault())));
        }

        Double duration = number(p == null ? null : p.get("duration"));
        if (on && startedAt != null && duration != null && duration > 0) {
            long ranMin = java.time.Duration.between(startedAt, Instant.now()).toMinutes();
            long left = Math.max(0, Math.round(duration) - ranMin);
            updateState(CHANNEL_CLIMATE_REMAINING, new QuantityType<>(left, Units.MINUTE));
        } else {
            updateState(CHANNEL_CLIMATE_REMAINING, new QuantityType<>(0, Units.MINUTE));
        }

        State cabin = temperatureOf(object(p, "currentTemperature"));
        if (cabin != UnDefType.UNDEF) {
            updateState(CHANNEL_CLIMATE_CABIN_TEMP, cabin);
        }
        State target = temperatureOf(object(p, "targetTemperature"));
        if (target != UnDefType.UNDEF) {
            updateState(CHANNEL_CLIMATE_TARGET_TEMP, target);
        }
    }

    /** A {value, unit} block as a temperature; Fahrenheit is honoured if the car ever sends it. */
    private static State temperatureOf(@Nullable JsonObject o) {
        if (o == null) {
            return UnDefType.UNDEF;
        }
        String unit = string(o, "unit");
        return quantity(o.get("value"), "F".equalsIgnoreCase(unit) ? ImperialUnits.FAHRENHEIT : SIUnits.CELSIUS);
    }

    /** One-shot command channels rest at OFF so their Switch items never show NULL. */
    private void restOneShotChannels() {
        for (String ch : new String[] { CHANNEL_CONTROL_REFRESH, CHANNEL_CONTROL_HORN, CHANNEL_CONTROL_FIND,
                CHANNEL_CONTROL_CHARGE_NOW, CHANNEL_CONTROL_BUZZER, CHANNEL_CONTROL_WINDOWS_OPEN,
                CHANNEL_CONTROL_WINDOWS_CLOSE, CHANNEL_CONTROL_VENTILATION }) {
            if (getThing().getChannel(ch) != null) {
                updateState(ch, OnOffType.OFF);
            }
        }
    }

    /**
     * The app's own messages ("Your car is unlocked", "a keyfob was detected", "Climate Start requires at
     * least 31% battery"): newest first, with an unread flag. The car's name or VIN prefix is stripped so the
     * text reads the same in openHAB as in the app and the VIN stays out of item states and logs.
     */
    private String lastNotificationId = "";

    /** The last command the cloud accepted, while the car's refusal may still come (CarRefusal.WINDOW). */
    private record PendingCommand(String label, Instant sentAt) {
    }

    private volatile @Nullable PendingCommand pendingCommand;

    void commandAccepted(String label, Instant sentAt) {
        pendingCommand = new PendingCommand(label, sentAt);
    }

    void updateNotifications(JsonObject resp) {
        JsonElement pl = resp.get("payload");
        JsonObject first = null;
        if (pl != null && pl.isJsonArray() && !pl.getAsJsonArray().isEmpty() && pl.getAsJsonArray().get(0).isJsonObject()) {
            first = pl.getAsJsonArray().get(0).getAsJsonObject();
        } else if (pl != null && pl.isJsonObject()) {
            first = pl.getAsJsonObject();
        }
        JsonElement listEl = first == null ? null : first.get("notifications");
        if (listEl == null || !listEl.isJsonArray()) {
            return;
        }
        JsonArray list = listEl.getAsJsonArray();
        int unread = 0;
        StringBuilder recent = new StringBuilder();
        int shown = 0;
        for (JsonElement el : list) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject n = el.getAsJsonObject();
            JsonElement read = n.get("isRead");
            if (read != null && read.isJsonPrimitive() && !read.getAsBoolean()) {
                unread++;
            }
            if (shown < 5) {
                String when = string(n, "notificationDate");
                String stamp = "";
                if (when != null) {
                    try {
                        stamp = Instant.parse(when).atZone(ZoneId.systemDefault())
                                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm")) + " ";
                    } catch (DateTimeParseException e) {
                        stamp = "";
                    }
                }
                recent.append(shown > 0 ? "\n" : "").append(stamp).append(cleanMessage(string(n, "message")));
                shown++;
            }
        }
        reportRefusal(list);
        updateState(CHANNEL_NOTIFY_UNREAD, new DecimalType(unread));
        updateState(CHANNEL_NOTIFY_RECENT, recent.length() == 0 ? UnDefType.UNDEF : new StringType(recent.toString()));
        if (list.isEmpty() || !list.get(0).isJsonObject()) {
            return;
        }
        JsonObject latest = list.get(0).getAsJsonObject();
        String id = string(latest, "messageId");
        if (id != null && id.equals(lastNotificationId)) {
            return;
        }
        lastNotificationId = id == null ? "" : id;
        String message = cleanMessage(string(latest, "message"));
        updateState(CHANNEL_NOTIFY_LATEST, message.isEmpty() ? UnDefType.UNDEF : new StringType(message));
        updateState(CHANNEL_NOTIFY_LATEST_TIME, dateTime(string(latest, "notificationDate")));
        String category = string(latest, "category");
        updateState(CHANNEL_NOTIFY_LATEST_CATEGORY, category == null ? UnDefType.UNDEF : new StringType(category));
        logger.info("Notification for {}: {}", shortVin(), message);
    }

    /**
     * "000000" or no return code means the cloud took the command, not that the car did it. When the car cannot
     * (no charging plan for Charge Now, a key inside, driving, ...), its only answer is a notification minutes
     * later; lastCommandResult then says so instead of keeping "Success" (forum thread 170453 #15-16).
     */
    private void reportRefusal(JsonArray list) {
        PendingCommand pending = pendingCommand;
        if (pending == null) {
            return;
        }
        List<CarRefusal.Notice> notices = new ArrayList<>();
        for (JsonElement el : list) {
            if (!el.isJsonObject()) {
                continue;
            }
            String when = string(el.getAsJsonObject(), "notificationDate");
            if (when == null) {
                continue;
            }
            try {
                notices.add(new CarRefusal.Notice(Instant.parse(when), cleanMessage(string(el.getAsJsonObject(), "message"))));
            } catch (DateTimeParseException e) {
                // a notification without a readable time cannot be matched to a command
            }
        }
        String refusal = CarRefusal.find(pending.sentAt(), notices);
        if (refusal != null) {
            pendingCommand = null;
            String result = pending.label() + ": refused by the car (" + refusal + ")";
            logger.info("Remote command on {}: {}", shortVin(), result);
            updateState(CHANNEL_CONTROL_LAST_RESULT, new StringType(result));
        } else if (Instant.now().isAfter(pending.sentAt().plus(CarRefusal.WINDOW))) {
            pendingCommand = null;   // no refusal came: the command stands
        }
    }

    /** "Dream Catcher II : text", "Dream Catcher II: text" or "<VIN>: text" become "text". */
    private String cleanMessage(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        int colon = text.indexOf(':');
        if (colon > 0 && colon < 40) {
            String prefix = text.substring(0, colon).trim();
            if (prefix.equalsIgnoreCase(vin) || prefix.equalsIgnoreCase(getThing().getProperties().getOrDefault(PROPERTY_NICKNAME, "\u0000"))
                    || !prefix.contains(" ") && prefix.length() == 17) {
                text = text.substring(colon + 1).trim();
            } else if (prefix.matches("[A-Za-z0-9 '\\-]{2,30}") && text.length() > colon + 2) {
                // an unknown name-like prefix: strip it too, the app does not repeat it
                text = text.substring(colon + 1).trim();
            }
        }
        return vin.isEmpty() ? text : text.replace(vin, "the car");   // an empty VIN would match between every letter
    }

    /**
     * The warnings behind the count on the status page, in words: /v1/vehiclehealth/status lists each active
     * warning with a code (TIRW), a description ("Tire Pressure Warning System"), a severity and when it began.
     * Nothing active gives "none".
     */
    private void updateHealth(JsonObject resp) {
        JsonObject p = payload(resp);
        JsonElement list = p.get("warning");
        StringBuilder text = new StringBuilder();
        StringBuilder codes = new StringBuilder();
        int worst = 0;
        if (list != null && list.isJsonArray()) {
            for (JsonElement el : list.getAsJsonArray()) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject w = el.getAsJsonObject();
                String desc = string(w, "wngdesc");
                String code = string(w, "wngcode");
                Double sev = number(w.get("severity"));
                String since = string(w, "wngdcmtime");
                String sinceText = "";
                if (since != null) {
                    try {
                        sinceText = " since " + Instant.parse(since).atZone(ZoneId.systemDefault())
                                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"));
                    } catch (DateTimeParseException e) {
                        sinceText = "";
                    }
                }
                if (text.length() > 0) {
                    text.append("; ");
                    codes.append(", ");
                }
                text.append(desc == null ? (code == null ? "unknown" : code) : desc)
                        .append(sev == null ? "" : " (severity " + sev.intValue() + ")").append(sinceText);
                codes.append(code == null ? "?" : code);
                if (sev != null && sev.intValue() > worst) {
                    worst = sev.intValue();
                }
            }
        }
        updateState(CHANNEL_HEALTH_WARNINGS, new StringType(text.length() == 0 ? "none" : text.toString()));
        updateState(CHANNEL_HEALTH_WARNING_CODES, new StringType(codes.length() == 0 ? "" : codes.toString()));
        updateState(CHANNEL_HEALTH_SEVERITY, new DecimalType(worst));
        updateState(CHANNEL_HEALTH_TIMESTAMP, dateTime(string(p, "wnglastUpdTime")));
    }

    /**
     * Trips from the cloud: the newest trip in detail, today's and this month's totals from the summary the
     * same call returns. Units as Toyota sends them: metres, seconds, km/h, millilitres of fuel (null on an
     * EV), plus the EV distance from the "hdc" block and the driving score. Built from pytoyoda's model;
     * confirmed field by field on the first real trip.
     */
    private void updateTrips(MyToyotaApiClient client) {
        ZonedDateTime now = ZonedDateTime.now();
        String from = now.minusDays(30).toLocalDate().toString();
        String to = now.toLocalDate().toString();
        JsonObject resp;
        try {
            resp = client.get(String.format(MyToyotaApiClient.ENDPOINT_TRIPS, from, to, 1), vin);
        } catch (MyToyotaApiException e) {
            logger.debug("Trips for {} failed: {}", shortVin(), e.getMessage());
            return;
        }
        JsonObject p = payload(resp);
        JsonElement tripsEl = p.get("trips");
        JsonObject meta = object(object(p, "_metadata"), "pagination");
        Double total = meta == null ? null : number(meta.get("totalCount"));
        updateState(CHANNEL_TRIPS_COUNT_30D, total == null ? UnDefType.UNDEF : new DecimalType(total.intValue()));
        if (tripsEl != null && tripsEl.isJsonArray() && !tripsEl.getAsJsonArray().isEmpty()
                && tripsEl.getAsJsonArray().get(0).isJsonObject()) {
            JsonObject trip = tripsEl.getAsJsonArray().get(0).getAsJsonObject();
            JsonObject sum = object(trip, "summary");
            updateState(CHANNEL_TRIPS_LATEST_START, dateTime(string(sum, "startTs")));
            updateState(CHANNEL_TRIPS_LATEST_END, dateTime(string(sum, "endTs")));
            updateState(CHANNEL_TRIPS_LATEST_DISTANCE, metres(sum == null ? null : sum.get("length")));
            updateState(CHANNEL_TRIPS_LATEST_DURATION, seconds(sum == null ? null : sum.get("duration")));
            updateState(CHANNEL_TRIPS_LATEST_SPEED, quantity(sum == null ? null : sum.get("averageSpeed"), SIUnits.KILOMETRE_PER_HOUR));
            updateState(CHANNEL_TRIPS_LATEST_FUEL, millilitres(sum == null ? null : sum.get("fuelConsumption")));
            updateState(CHANNEL_TRIPS_LATEST_FUEL_ECONOMY, fuelEconomy(sum));
            JsonObject hdc = object(trip, "hdc");
            updateState(CHANNEL_TRIPS_LATEST_EV_DISTANCE, metres(hdc == null ? null : hdc.get("evDistance")));
            updateState(CHANNEL_TRIPS_LATEST_EV_DURATION, seconds(hdc == null ? null : hdc.get("evTime")));
            JsonObject scores = object(trip, "scores");
            updateState(CHANNEL_TRIPS_LATEST_SCORE, score(scores, "global"));
            updateState(CHANNEL_TRIPS_LATEST_SCORE_ACCELERATION, score(scores, "acceleration"));
            updateState(CHANNEL_TRIPS_LATEST_SCORE_BRAKING, score(scores, "braking"));
            updateState(CHANNEL_TRIPS_LATEST_SCORE_ADVICE, score(scores, "advice"));
            updateState(CHANNEL_TRIPS_LATEST_SCORE_CONSTANT_SPEED, score(scores, "constantSpeed"));
            updateState(CHANNEL_TRIPS_LATEST_START_POS, point(sum, "startLat", "startLon"));
            updateState(CHANNEL_TRIPS_LATEST_END_POS, point(sum, "endLat", "endLon"));
            String tripId = string(trip, "id");
            updateState(CHANNEL_TRIPS_LATEST_ID, tripId == null ? UnDefType.UNDEF : new StringType(tripId));
            updateState(CHANNEL_TRIPS_LATEST_ROUTE, latestRoute(client, trip, tripId));
        }
        updateRecentTrips(client, from, to);
        // month and day summaries
        JsonElement sumsEl = p.get("summary");
        State monthDist = UnDefType.UNDEF, monthDur = UnDefType.UNDEF, monthFuel = UnDefType.UNDEF, todayDist = UnDefType.UNDEF;
        State monthEconomy = UnDefType.UNDEF, monthEv = UnDefType.UNDEF, todayFuel = UnDefType.UNDEF;
        State monthScore = UnDefType.UNDEF, monthAccel = UnDefType.UNDEF, monthBraking = UnDefType.UNDEF;
        State monthConstant = UnDefType.UNDEF;
        if (sumsEl != null && sumsEl.isJsonArray()) {
            for (JsonElement el : sumsEl.getAsJsonArray()) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject m = el.getAsJsonObject();
                Double y = number(m.get("year"));
                Double mo = number(m.get("month"));
                if (y == null || mo == null || y.intValue() != now.getYear() || mo.intValue() != now.getMonthValue()) {
                    continue;
                }
                JsonObject ms = object(m, "summary");
                monthDist = metres(ms == null ? null : ms.get("length"));
                monthDur = seconds(ms == null ? null : ms.get("duration"));
                monthFuel = millilitres(ms == null ? null : ms.get("fuelConsumption"));
                monthEconomy = fuelEconomy(ms);
                JsonObject mh = object(m, "hdc") != null ? object(m, "hdc") : object(ms, "hdc");
                monthEv = metres(mh == null ? null : mh.get("evDistance"));
                // the cloud's own score for the month; pytoyoda (5.2.6, hybrid_score) reads the same
                // field, and averages the days only for a week, which has no figure of its own
                monthScore = score(object(m, "scores"), "global");
                JsonObject msc = object(m, "scores");
                logger.debug("Month score fields for {}: {}", shortVin(),
                        msc == null ? "no scores" : String.join(",", new java.util.TreeSet<>(msc.keySet())));
                // the month carries parts a single trip may not: a bZ4X gets constantSpeed for the
                // month only, never per trip, not even on a 20 km country-road trip (2026-10-13)
                monthAccel = score(msc, "acceleration");
                monthBraking = score(msc, "braking");
                monthConstant = score(msc, "constantSpeed");
                JsonElement hist = m.get("histograms");
                if (hist != null && hist.isJsonArray()) {
                    for (JsonElement h : hist.getAsJsonArray()) {
                        if (!h.isJsonObject()) {
                            continue;
                        }
                        Double d = number(h.getAsJsonObject().get("day"));
                        if (d != null && d.intValue() == now.getDayOfMonth()) {
                            JsonObject ds = object(h.getAsJsonObject(), "summary");
                            todayDist = metres(ds == null ? null : ds.get("length"));
                            todayFuel = millilitres(ds == null ? null : ds.get("fuelConsumption"));
                        }
                    }
                }
            }
        }
        updateState(CHANNEL_TRIPS_MONTH_DISTANCE, monthDist);
        updateState(CHANNEL_TRIPS_MONTH_DURATION, monthDur);
        updateState(CHANNEL_TRIPS_MONTH_FUEL, monthFuel);
        updateState(CHANNEL_TRIPS_TODAY_DISTANCE, todayDist);
        updateState(CHANNEL_TRIPS_MONTH_FUEL_ECONOMY, monthEconomy);
        updateState(CHANNEL_TRIPS_MONTH_EV_DISTANCE, monthEv);
        updateState(CHANNEL_TRIPS_TODAY_FUEL, todayFuel);
        updateState(CHANNEL_TRIPS_MONTH_SCORE, monthScore);
        updateState(CHANNEL_TRIPS_MONTH_SCORE_ACCELERATION, monthAccel);
        updateState(CHANNEL_TRIPS_MONTH_SCORE_BRAKING, monthBraking);
        updateState(CHANNEL_TRIPS_MONTH_SCORE_CONSTANT_SPEED, monthConstant);
        updateState(CHANNEL_TRIPS_TIMESTAMP, new DateTimeType(now));
    }

    /**
     * The newest trip's route. Fetched from the trip's own endpoint once per new trip and kept; a route
     * that comes back empty is not kept, so a trip the cloud has not finished processing is asked for
     * again on the next poll. Should the list ever carry routes again, that one is used and no call made.
     */
    private State latestRoute(MyToyotaApiClient client, JsonObject trip, @Nullable String tripId) {
        State inList = route(trip.get("route"));
        if (inList != UnDefType.UNDEF || tripId == null) {
            return inList;
        }
        if (tripId.equals(latestRouteTripId)) {
            return latestRoute;
        }
        JsonObject detail = tripDetail(client, tripId);
        State r = detail == null ? UnDefType.UNDEF : route(detail.get("route"));
        if (r != UnDefType.UNDEF) {
            latestRouteTripId = tripId;
            latestRoute = r;
        }
        return r;
    }

    /**
     * One trip from /v1/trips/{id}: the same fields as in the list plus "route". Since about 2026-09-30
     * this is the only place Toyota serves a trip's GPS points (pytoyoda #322, fixed there in #328 the
     * same way). The id goes into the path, so anything but a UUID's characters is refused.
     */
    private @Nullable JsonObject tripDetail(MyToyotaApiClient client, String tripId) {
        if (!tripId.matches("[0-9A-Fa-f-]{8,64}")) {
            logger.debug("Trip id {} of {} is not a UUID, not asked for", tripId, shortVin());
            return null;
        }
        try {
            JsonObject p = payload(client.get(String.format(MyToyotaApiClient.ENDPOINT_TRIP_DETAIL, tripId), vin));
            return p.size() == 0 ? null : p;
        } catch (MyToyotaApiException e) {
            logger.debug("Route of trip {} for {} failed: {}", tripId, shortVin(), e.getMessage());
            return null;
        }
    }

    /**
     * The last RECENT_TRIPS trips as a list the sitemap can show, and as the options of trips#select,
     * so a Selection lists them by date, distance and score. Read without routes; the route of one
     * trip is fetched when it is picked.
     */
    private void updateRecentTrips(MyToyotaApiClient client, String from, String to) {
        JsonObject resp;
        try {
            resp = client.get(String.format(MyToyotaApiClient.ENDPOINT_TRIPS_LIST, from, to, RECENT_TRIPS), vin);
        } catch (MyToyotaApiException e) {
            logger.debug("Trip list for {} failed: {}", shortVin(), e.getMessage());
            return;
        }
        JsonElement tripsEl = payload(resp).get("trips");
        if (tripsEl == null || !tripsEl.isJsonArray()) {
            return;
        }
        recentTrips.clear();
        StringBuilder text = new StringBuilder();
        StringBuilder scoreKeys = new StringBuilder();
        List<StateOption> options = new ArrayList<>();
        for (JsonElement el : tripsEl.getAsJsonArray()) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject trip = el.getAsJsonObject();
            String id = string(trip, "id");
            if (id == null) {
                continue;
            }
            recentTrips.put(id, trip);
            String line = tripLine(trip);
            JsonObject sc = object(trip, "scores");
            scoreKeys.append("\n  ").append(line).append(" -> ")
                    .append(sc == null ? "no scores" : String.join(",", new java.util.TreeSet<>(sc.keySet())));
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(line);
            options.add(new StateOption(id, line));
        }
        // Which score fields each trip carries. The cloud leaves out a field it could not judge
        // (constantSpeed on a short town trip) and appears to have stopped sending "advice" in
        // Europe; this shows which, per trip, without anyone having to capture a raw response.
        logger.debug("Trip score fields for {}:{}", shortVin(), scoreKeys);
        updateState(CHANNEL_TRIPS_RECENT, text.length() == 0 ? UnDefType.UNDEF : new StringType(text.toString()));
        stateOptions.setStateOptions(new ChannelUID(getThing().getUID(), "trips", "select"), options);
    }

    /** "28/09 07:00 · 34.0 km · 41 min · 86", plus " · 1.9 l · 5.6 l/100km" on a car that burns fuel. */
    private static String tripLine(JsonObject trip) {
        JsonObject sum = object(trip, "summary");
        String when = "?";
        String startTs = string(sum, "startTs");
        if (startTs != null) {
            try {
                when = Instant.parse(startTs).atZone(ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"));
            } catch (DateTimeParseException e) {
                // stays "?"
            }
        }
        Double len = number(sum == null ? null : sum.get("length"));
        Double dur = number(sum == null ? null : sum.get("duration"));
        Double fuel = number(sum == null ? null : sum.get("fuelConsumption"));
        JsonObject scores = object(trip, "scores");
        Double score = scores == null ? null : number(scores.get("global"));
        StringBuilder sb = new StringBuilder(when);
        if (len != null) {
            sb.append(String.format(java.util.Locale.ROOT, " · %.1f km", len / 1000.0));
        }
        if (dur != null) {
            sb.append(String.format(java.util.Locale.ROOT, " · %d min", Math.round(dur / 60.0)));
        }
        if (score != null) {
            sb.append(" · ").append(score.intValue());
        }
        if (fuel != null && fuel > 0) {
            sb.append(String.format(java.util.Locale.ROOT, " · %.1f l", fuel / 1000.0));
            if (len != null && len >= 100) {
                sb.append(String.format(java.util.Locale.ROOT, " · %.1f l/100km", fuel / len * 100));
            }
        }
        return sb.toString();
    }

    /**
     * One trip from the recent list, with its route, from the trip's own endpoint (until 1.9.6 its day
     * was listed again with route=true, which has returned no routes since about 2026-09-30). Published
     * on the trips#selected* channels, which the map page reads with ?prefix=... .
     */
    private void selectTrip(String id) {
        MyToyotaAccountHandler account = getAccount();
        MyToyotaApiClient client = account == null ? null : account.getClient();
        JsonObject known = recentTrips.get(id);
        if (client == null || known == null) {
            logger.debug("Trip {} is not in the recent list of {}", id, shortVin());
            return;
        }
        JsonObject detail = tripDetail(client, id);
        JsonObject found = detail != null && object(detail, "summary") != null ? detail : known;
        if (detail != null && found == known) {
            found = known.deepCopy();
            JsonElement r = detail.get("route");
            if (r != null) {
                found.add("route", r);
            }
        }
        JsonObject fs = object(found, "summary");
        JsonObject hdc = object(found, "hdc");
        JsonObject scores = object(found, "scores");
        updateState(CHANNEL_TRIPS_SELECTED_ID, new StringType(id));
        updateState(CHANNEL_TRIPS_SELECTED_START, dateTime(string(fs, "startTs")));
        updateState(CHANNEL_TRIPS_SELECTED_END, dateTime(string(fs, "endTs")));
        updateState(CHANNEL_TRIPS_SELECTED_DISTANCE, metres(fs == null ? null : fs.get("length")));
        updateState(CHANNEL_TRIPS_SELECTED_DURATION, seconds(fs == null ? null : fs.get("duration")));
        updateState(CHANNEL_TRIPS_SELECTED_SPEED, quantity(fs == null ? null : fs.get("averageSpeed"), SIUnits.KILOMETRE_PER_HOUR));
        updateState(CHANNEL_TRIPS_SELECTED_FUEL, millilitres(fs == null ? null : fs.get("fuelConsumption")));
        updateState(CHANNEL_TRIPS_SELECTED_FUEL_ECONOMY, fuelEconomy(fs));
        updateState(CHANNEL_TRIPS_SELECTED_EV_DISTANCE, metres(hdc == null ? null : hdc.get("evDistance")));
        updateState(CHANNEL_TRIPS_SELECTED_SCORE, score(scores, "global"));
        updateState(CHANNEL_TRIPS_SELECTED_START_POS, point(fs, "startLat", "startLon"));
        updateState(CHANNEL_TRIPS_SELECTED_END_POS, point(fs, "endLat", "endLon"));
        updateState(CHANNEL_TRIPS_SELECTED_ROUTE, route(found.get("route")));
    }

    /** Service history: how many records and the newest one. */
    private void updateService(JsonObject resp) {
        JsonElement list = payload(resp).get("serviceHistories");
        if (list == null || !list.isJsonArray()) {
            return;
        }
        JsonArray arr = list.getAsJsonArray();
        updateState(CHANNEL_SERVICE_COUNT, new DecimalType(arr.size()));
        JsonObject newest = null;
        String newestDate = "";
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) {
                continue;
            }
            String d = string(el.getAsJsonObject(), "serviceDate");
            if (d != null && d.compareTo(newestDate) > 0) {
                newestDate = d;
                newest = el.getAsJsonObject();
            }
        }
        if (newest == null) {
            updateState(CHANNEL_SERVICE_LAST_DATE, UnDefType.UNDEF);
            updateState(CHANNEL_SERVICE_LAST_CATEGORY, new StringType("none"));
            updateState(CHANNEL_SERVICE_LAST_PROVIDER, UnDefType.UNDEF);
            updateState(CHANNEL_SERVICE_LAST_MILEAGE, UnDefType.UNDEF);
            updateState(CHANNEL_SERVICE_LAST_NOTES, UnDefType.UNDEF);
            updateState(CHANNEL_SERVICE_LAST_OPERATIONS, UnDefType.UNDEF);
            updateState(CHANNEL_SERVICE_LAST_DEALER, UnDefType.UNDEF);
            return;
        }
        try {
            updateState(CHANNEL_SERVICE_LAST_DATE, new DateTimeType(java.time.LocalDate.parse(newestDate).atStartOfDay(ZoneId.systemDefault())));
        } catch (DateTimeParseException e) {
            updateState(CHANNEL_SERVICE_LAST_DATE, UnDefType.UNDEF);
        }
        String cat = string(newest, "serviceCategory");
        updateState(CHANNEL_SERVICE_LAST_CATEGORY, cat == null ? UnDefType.UNDEF : new StringType(cat));
        String prov = string(newest, "serviceProvider");
        updateState(CHANNEL_SERVICE_LAST_PROVIDER, prov == null ? UnDefType.UNDEF : new StringType(prov));
        String notes = string(newest, "notes");
        updateState(CHANNEL_SERVICE_LAST_NOTES, notes == null || notes.isBlank() ? UnDefType.UNDEF : new StringType(notes));
        String dealer = string(newest, "servicingDealer");
        updateState(CHANNEL_SERVICE_LAST_DEALER, dealer == null || dealer.isBlank() ? UnDefType.UNDEF : new StringType(dealer));
        updateState(CHANNEL_SERVICE_LAST_OPERATIONS, joined(newest.get("operationsPerformed")));
        Double km = number(newest.get("mileage"));
        String unit = string(newest, "unit");
        updateState(CHANNEL_SERVICE_LAST_MILEAGE, km == null ? UnDefType.UNDEF
                : new QuantityType<>(km, "mi".equalsIgnoreCase(unit) ? ImperialUnits.MILE : MetricPrefix.KILO(SIUnits.METRE)));
    }

    private static State point(@Nullable JsonObject o, String latKey, String lonKey) {
        if (o == null) {
            return UnDefType.UNDEF;
        }
        Double lat = number(o.get(latKey));
        Double lon = number(o.get(lonKey));
        return lat == null || lon == null ? UnDefType.UNDEF : new PointType(new DecimalType(lat), new DecimalType(lon));
    }

    /**
     * The trip's route as one compact string: "lat,lon,flags;lat,lon,flags;…" with five decimals (about a
     * metre) and flags e = driven electrically, h = highway, o = over the speed limit. A 30 minute trip is
     * a few hundred points, well within a String item. Consumers (a map) split on ";" and ",".
     */
    private static State route(@Nullable JsonElement e) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().isEmpty()) {
            return UnDefType.UNDEF;
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement pEl : e.getAsJsonArray()) {
            if (!pEl.isJsonObject()) {
                continue;
            }
            JsonObject pt = pEl.getAsJsonObject();
            Double lat = number(pt.get("lat"));
            Double lon = number(pt.get("lon"));
            if (lat == null || lon == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(String.format(java.util.Locale.ROOT, "%.5f,%.5f,", lat, lon));
            if (flag(pt, "isEv")) {
                sb.append('e');
            }
            if (flag(pt, "highway")) {
                sb.append('h');
            }
            if (flag(pt, "overspeed")) {
                sb.append('o');
            }
        }
        return sb.length() == 0 ? UnDefType.UNDEF : new StringType(sb.toString());
    }

    private static State metres(@Nullable JsonElement e) {
        Double v = number(e);
        return v == null ? UnDefType.UNDEF : new QuantityType<>(v / 1000.0, MetricPrefix.KILO(SIUnits.METRE));
    }

    private static State seconds(@Nullable JsonElement e) {
        Double v = number(e);
        return v == null ? UnDefType.UNDEF : new QuantityType<>(v / 60.0, Units.MINUTE);
    }

    private static State millilitres(@Nullable JsonElement e) {
        Double v = number(e);
        return v == null ? UnDefType.UNDEF : new QuantityType<>(v / 1000.0, Units.LITRE);
    }

    /**
     * Litres per 100 km from a trip or period summary: fuelConsumption is in millilitres and length in
     * metres, so their ratio is l/km, times a hundred. The figure a combustion or hybrid owner reads
     * first; pytoyoda calls it average_fuel_consumed. No openHAB unit exists for it, so a plain
     * number with two decimals. UNDEF without fuel data or under 100 m of driving.
     */
    private static State fuelEconomy(@Nullable JsonObject summary) {
        Double fuel = summary == null ? null : number(summary.get("fuelConsumption"));
        Double length = summary == null ? null : number(summary.get("length"));
        if (fuel == null || length == null || length < 100) {
            return UnDefType.UNDEF;
        }
        return new DecimalType(Math.round(fuel / length * 100 * 100) / 100.0);
    }

    /** One of Toyota's driving scores, 0-100, or UNDEF when the trip did not carry it. */
    private static State score(@Nullable JsonObject scores, String key) {
        Double v = scores == null ? null : number(scores.get(key));
        return v == null ? UnDefType.UNDEF : new DecimalType(v.intValue());
    }

    /** A JSON array of strings (a service record's operations) as one line, or UNDEF. */
    private static State joined(@Nullable JsonElement e) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().isEmpty()) {
            return UnDefType.UNDEF;
        }
        List<String> parts = new ArrayList<>();
        for (JsonElement el : e.getAsJsonArray()) {
            if (el.isJsonPrimitive()) {
                parts.add(el.getAsString());
            } else if (el.isJsonObject()) {
                String name = string(el.getAsJsonObject(), "name");
                parts.add(name == null ? el.toString() : name);
            }
        }
        return parts.isEmpty() ? UnDefType.UNDEF : new StringType(String.join("; ", parts));
    }

    /** {"value":123,"unit":"km"} as kilometres, or null. */
    private static @Nullable Double kilometres(@Nullable JsonElement e) {
        if (e == null || !e.isJsonObject()) {
            return null;
        }
        Double v = number(e.getAsJsonObject().get("value"));
        if (v == null) {
            return null;
        }
        return "mi".equalsIgnoreCase(string(e.getAsJsonObject(), "unit")) ? v * 1.609344 : v;
    }

    /**
     * Fuel range plus EV range with A/C, the way pytoyoda's Dashboard.range adds them for a plug-in
     * hybrid. UNDEF unless the payload carries a fuel range, so an EV and a combustion car show
     * nothing here rather than a number that means something else.
     */
    private static State totalRange(JsonObject electric) {
        Double fuel = kilometres(electric.get("fuelRange"));
        if (fuel == null) {
            return UnDefType.UNDEF;
        }
        Double ev = kilometres(electric.get("evRangeWithAc"));
        return new QuantityType<>(fuel + (ev == null ? 0 : ev), MetricPrefix.KILO(SIUnits.METRE));
    }

    private void putOption(JsonObject target, String apiKey, String channelId) {
        String v = climateOptions.get(channelId);
        if (v != null) {
            target.addProperty(apiKey, v);
        }
    }

    /** Same for a seat, in the cloud's words: "heater" for on, "off" for off (see climateCommand). */
    private void putSeatOption(JsonObject target, String apiKey, String channelId) {
        String v = climateOptions.get(channelId);
        if (v != null) {
            target.addProperty(apiKey, "on".equalsIgnoreCase(v) ? "heater" : "off");
        }
    }

    /** ON on a one-shot channel runs the command once; the channel returns to OFF. */
    private void oneShot(String channelId, Command command, String remote) {
        if (command == OnOffType.ON) {
            remoteCommand(remote);
            updateState(channelId, OnOffType.OFF);
        }
    }

    /**
     * Creates the optional command channels this car can use, from the extendedCapabilities in the
     * account's vehicle list (and a few remoteServiceCapabilities flags), and drops those it cannot.
     * A bZ4X gets trunk lock, buzzer and the climate options; a hybrid also gets engine start.
     */
    private void provisionOptionalChannels(JsonObject vehicle) {
        JsonObject ext = object(vehicle, "extendedCapabilities");
        JsonObject rsc = object(vehicle, "remoteServiceCapabilities");
        ThingBuilder builder = editThing();
        List<Channel> channels = new ArrayList<>(getThing().getChannels());
        boolean changed = false;
        List<String> added = new ArrayList<>();
        for (String[] def : OPTIONAL_CHANNELS) {
            String id = def[0];
            boolean capable = false;
            for (int i = 3; i < def.length; i++) {
                capable |= flag(ext, def[i]) || flag(rsc, def[i]);
            }
            ChannelUID uid = new ChannelUID(getThing().getUID(), id.replace('#', ':').split(":")[0], id.substring(id.indexOf('#') + 1));
            boolean present = getThing().getChannel(uid) != null;
            if (capable && !present) {
                channels.add(ChannelBuilder.create(uid, def[2]).withType(new ChannelTypeUID(BINDING_ID, def[1])).build());
                added.add(id);
                changed = true;
            } else if (!capable && present) {
                channels.removeIf(c -> c.getUID().equals(uid));
                changed = true;
            }
        }
        if (changed) {
            updateThing(builder.withChannels(channels).build());
            logger.info("Optional channels for {}: {}", shortVin(), added.isEmpty() ? "none added" : String.join(", ", added));
        }
        channelsProvisioned = true;
        restOneShotChannels();
    }

    private static boolean flag(@Nullable JsonObject o, String key) {
        if (o == null) {
            return false;
        }
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }

    /** The car's saved climate settings become the initial setpoints of the climate channels. */
    /**
     * Reads the car's own climate temperature and duration once and publishes them.
     *
     * The seeding is marked done only when the car actually answered with a temperature or a
     * duration. It used to be marked done whichever way it went, and that is a trap with a
     * one-shot: on 2026-09-22 the call landed while the handler was already disposed - the
     * framework logged "tried updating the thing status although the handler was already
     * disposed" twice - so every updateState here went nowhere, the flag was set, and the
     * two channels never sent a value again. Two days later the climate temperature and
     * duration items were still NULL, and the preheat rule was starting the car on the
     * binding's fallback of 21 degrees while the car itself was set to 25.
     */
    private void seedClimateSettings(JsonObject resp) {
        JsonObject p = payload(resp);
        JsonObject temperature = object(p, "temperature");
        Double t = temperature == null ? null : number(temperature.get("value"));
        Double d = number(p.get("duration"));
        if (t == null && (d == null || d < 1)) {
            logger.debug("Climate settings carried neither temperature nor duration; will try again");
            return;   // leaves climateSeeded false, so the next poll asks again
        }
        if (t != null) {
            climateTemperature = t;
        }
        if (d != null && d >= 1) {
            climateDuration = d.intValue();
        }
        updateState(CHANNEL_CONTROL_CLIMATE_TEMPERATURE, new QuantityType<>(climateTemperature, SIUnits.CELSIUS));
        updateState(CHANNEL_CONTROL_CLIMATE_DURATION, new QuantityType<>(climateDuration, Units.MINUTE));
        JsonObject heating = object(p, "heatingOptions");
        JsonObject seats = object(p, "seatOptions");
        // the raw words, so the next change of vocabulary (on -> heater/off, 2026-10-22) shows in a DEBUG log
        logger.debug("Climate settings: temperature {}, duration {}, heatingOptions {}, seatOptions {}", t, d, heating,
                seats);
        seedOption(heating, "frontDefroster", CHANNEL_CONTROL_DEFROST_FRONT);
        seedOption(heating, "rearDefogger", CHANNEL_CONTROL_DEFROST_REAR);
        seedOption(heating, "steeringHeater", CHANNEL_CONTROL_STEERING_HEATER);
        seedOption(heating, "mirrorHeater", CHANNEL_CONTROL_MIRROR_HEATER);
        seedOption(seats, "driverSeat", CHANNEL_CONTROL_SEAT_DRIVER);
        seedOption(seats, "passengerSeat", CHANNEL_CONTROL_SEAT_PASSENGER);
        seedOption(seats, "rearDriverSeat", CHANNEL_CONTROL_SEAT_REAR_LEFT);
        seedOption(seats, "rearPassengerSeat", CHANNEL_CONTROL_SEAT_REAR_RIGHT);
        climateSeeded = true;
    }

    // ----------------------------------------------------------------- helpers

    /** A saved on/off option becomes the channel's state and the value sent with the next start. */
    private void seedOption(@Nullable JsonObject o, String apiKey, String channelId) {
        String v = string(o, apiKey);
        if (v == null || getThing().getChannel(channelId) == null) {
            return;
        }
        // "heater"/"ventilation" are what the cloud says for a seat since 2026-10-22; "on"/"high"/"low" before
        boolean on = "on".equalsIgnoreCase(v) || "high".equalsIgnoreCase(v) || "low".equalsIgnoreCase(v)
                || "medium".equalsIgnoreCase(v) || "heater".equalsIgnoreCase(v) || "ventilation".equalsIgnoreCase(v);
        climateOptions.put(channelId, on ? "on" : "off");
        updateState(channelId, OnOffType.from(on));
    }

    private static JsonObject payload(JsonObject resp) {
        JsonObject p = object(resp, "payload");
        return p == null ? new JsonObject() : p;
    }

    private static @Nullable JsonObject object(@Nullable JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static @Nullable String string(@Nullable JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || e.isJsonObject() || e.isJsonArray() ? null : e.getAsString();
    }

    private static @Nullable String nested(@Nullable JsonObject o, String key, String subKey) {
        return string(object(o, key), subKey);
    }

    private static @Nullable Double number(@Nullable JsonElement e) {
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
            return null;
        }
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static State quantity(@Nullable JsonElement e, javax.measure.Unit<?> unit) {
        Double v = number(e);
        return v == null ? UnDefType.UNDEF : new QuantityType<>(v, unit);
    }

    /** {"unit":"km","value":85.5} or {"value":6,"unit":"km"} */
    private static State distance(@Nullable JsonElement e) {
        if (e == null || !e.isJsonObject()) {
            return UnDefType.UNDEF;
        }
        JsonObject o = e.getAsJsonObject();
        Double v = number(o.get("value"));
        if (v == null) {
            return UnDefType.UNDEF;
        }
        String unit = string(o, "unit");
        return new QuantityType<>(v, "mi".equalsIgnoreCase(unit) ? ImperialUnits.MILE : MetricPrefix.KILO(SIUnits.METRE));
    }

    private static State dateTime(@Nullable String iso) {
        if (iso == null || iso.isEmpty()) {
            return UnDefType.UNDEF;
        }
        try {
            return new DateTimeType(Instant.parse(iso).atZone(ZoneId.systemDefault()));
        } catch (DateTimeParseException e) {
            return UnDefType.UNDEF;
        }
    }

    /**
     * Open, or open a little: the cloud reports a window that is not quite shut as "partialOpen" (pytoyoda #356),
     * which until 1.9.14 counted as closed here.
     */
    static boolean isOpen(@Nullable String status) {
        return "open".equalsIgnoreCase(status) || "partialOpen".equalsIgnoreCase(status);
    }

    private static State openClosed(@Nullable String status) {
        return status == null ? UnDefType.UNDEF : isOpen(status) ? OpenClosedType.OPEN : OpenClosedType.CLOSED;
    }

    private String shortVin() {
        return vin.length() == 17 ? vin.substring(0, 3) + "…" + vin.substring(13) : vin;
    }
}
