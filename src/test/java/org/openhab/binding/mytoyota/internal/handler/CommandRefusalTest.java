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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mytoyota.internal.MyToyotaStateDescriptionProvider;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.State;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * lastCommandResult after the car refused a command the cloud had accepted. Charge Now without a charging plan,
 * 2026-11-14: the cloud answered with no return code ("Success"), the car's notification "There was an error while
 * processing your request" came minutes later, and lastCommandResult kept saying "Success".
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class CommandRefusalTest {

    private static final String ERROR = "There was an error while processing your request. Please try again. [209]";

    private final List<String> results = new ArrayList<>();
    private MyToyotaVehicleHandler handler = newHandler();

    private MyToyotaVehicleHandler newHandler() {
        ThingUID uid = new ThingUID(new ThingTypeUID("mytoyota", "vehicle"), "car");
        // the real thing has the channel; the core forwards a state only for a channel the thing has
        Thing thing = ThingBuilder.create(new ThingTypeUID("mytoyota", "vehicle"), uid)
                .withChannel(ChannelBuilder.create(new ChannelUID(uid, "control#lastCommandResult"), "String").build())
                .build();
        return new MyToyotaVehicleHandler(thing, mock(MyToyotaStateDescriptionProvider.class));
    }

    @BeforeEach
    void setUp() {
        handler = newHandler();
        results.clear();
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        doAnswer(inv -> {
            ChannelUID uid = inv.getArgument(0);
            State state = inv.getArgument(1);
            if ("control#lastCommandResult".equals(uid.getId())) {
                results.add(state.toString());
            }
            return null;
        }).when(callback).stateUpdated(any(), any());
        handler.setCallback(callback);
    }

    /** The cloud's notifications answer, newest first, as the bZ4X's look. */
    private static JsonObject notifications(String... timeAndMessage) {
        JsonArray list = new JsonArray();
        for (int i = 0; i < timeAndMessage.length; i += 2) {
            JsonObject n = new JsonObject();
            n.addProperty("messageId", "m" + i);
            n.addProperty("notificationDate", timeAndMessage[i]);
            n.addProperty("message", "Dream Catcher II : " + timeAndMessage[i + 1]);
            n.addProperty("isRead", false);
            list.add(n);
        }
        JsonObject first = new JsonObject();
        first.add("notifications", list);
        JsonArray payload = new JsonArray();
        payload.add(first);
        JsonObject resp = new JsonObject();
        resp.add("payload", payload);
        return resp;
    }

    @Test
    void theCarsRefusalReplacesSuccess() {
        Instant sent = Instant.now().minusSeconds(4 * 60);
        handler.commandAccepted("charge-now", sent);
        handler.updateNotifications(notifications(sent.plusSeconds(200).toString(), ERROR));

        assertEquals(List.of("charge-now: refused by the car (" + ERROR + ")"), results);
    }

    @Test
    void itIsReportedOnceNotAtEveryPoll() {
        Instant sent = Instant.now().minusSeconds(4 * 60);
        handler.commandAccepted("charge-now", sent);
        JsonObject resp = notifications(sent.plusSeconds(200).toString(), ERROR);
        handler.updateNotifications(resp);
        handler.updateNotifications(resp);

        assertEquals(1, results.size());
    }

    @Test
    void aConfirmationLeavesTheResultAlone() {
        Instant sent = Instant.now().minusSeconds(60);
        handler.commandAccepted("door-lock", sent);
        handler.updateNotifications(notifications(sent.plusSeconds(30).toString(), "The vehicle is now locked."));

        assertTrue(results.isEmpty());
    }

    @Test
    void anOldErrorIsNotTheAnswerToANewCommand() {
        Instant sent = Instant.now().minusSeconds(60);
        handler.commandAccepted("charge-now", sent);
        handler.updateNotifications(notifications(sent.minusSeconds(3600).toString(), ERROR));

        assertTrue(results.isEmpty());
    }

    @Test
    void withoutACommandAnErrorIsJustANotification() {
        handler.updateNotifications(notifications(Instant.now().toString(), ERROR));

        assertTrue(results.isEmpty());
    }
}
