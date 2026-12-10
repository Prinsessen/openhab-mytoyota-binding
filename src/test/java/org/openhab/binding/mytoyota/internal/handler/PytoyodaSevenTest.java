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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mytoyota.internal.MyToyotaStateDescriptionProvider;
import org.openhab.binding.mytoyota.internal.api.MyToyotaApiClient;
import org.openhab.binding.mytoyota.internal.api.MyToyotaApiException;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.State;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * What pytoyoda 6.1.0-7.0.3 corrected and the binding had the same way (2026-12-10): the wake on the app's route,
 * a window open a little, the words of a charge reservation, and "ReturnCode" with a capital R.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class PytoyodaSevenTest {

    private static final String V2 = "/v2/remote/electric/realtime-status";
    private static final String V1 = "/v1/global/remote/electric/realtime-status";

    private final Map<String, String> states = new HashMap<>();
    private MyToyotaVehicleHandler handler = newHandler();

    private MyToyotaVehicleHandler newHandler() {
        ThingTypeUID type = new ThingTypeUID("mytoyota", "vehicle");
        ThingUID uid = new ThingUID(type, "car");
        ThingBuilder thing = ThingBuilder.create(type, uid);
        for (String id : new String[] { "status#anyWindowOpen", "status#anyDoorOpen", "status#trunkOpen",
                "windows#driver", "doors#driverOpen" }) {
            thing.withChannel(ChannelBuilder.create(new ChannelUID(uid, id), "Contact").build());
        }
        return new MyToyotaVehicleHandler(thing.build(), mock(MyToyotaStateDescriptionProvider.class));
    }

    @BeforeEach
    void setUp() {
        states.clear();
        handler = newHandler();
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        doAnswer(inv -> {
            ChannelUID uid = inv.getArgument(0);
            State state = inv.getArgument(1);
            states.put(uid.getId(), state.toString());
            return null;
        }).when(callback).stateUpdated(any(), any());
        handler.setCallback(callback);
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static JsonObject status(String window, String door, String trunk) {
        return json("{\"payload\":{\"windows\":{\"driver\":{\"status\":\"" + window
                + "\"},\"passenger\":{\"status\":\"close\"}},\"doors\":{\"driver\":{\"openStatus\":{\"status\":\"" + door
                + "\"}},\"rearBack\":{\"openStatus\":{\"status\":\"" + trunk + "\"}}}}}");
    }

    @Test
    void aWindowOpenALittleIsOpen() {
        handler.updateVehicleStatus(status("partialOpen", "close", "close"));
        assertEquals("OPEN", states.get("status#anyWindowOpen"));
        assertEquals("partialOpen", states.get("windows#driver"));
        assertEquals("CLOSED", states.get("status#anyDoorOpen"));
    }

    @Test
    void aDoorOrTrunkOpenALittleIsOpen() {
        handler.updateVehicleStatus(status("close", "partialOpen", "partialOpen"));
        assertEquals("CLOSED", states.get("status#anyWindowOpen"));
        assertEquals("OPEN", states.get("status#anyDoorOpen"));
        assertEquals("OPEN", states.get("doors#driverOpen"));
        assertEquals("OPEN", states.get("status#trunkOpen"));
    }

    @Test
    void openAndClosedAsBefore() {
        handler.updateVehicleStatus(status("open", "close", "close"));
        assertEquals("OPEN", states.get("status#anyWindowOpen"));
        handler.updateVehicleStatus(status("close", "open", "close"));
        assertEquals("CLOSED", states.get("status#anyWindowOpen"));
        assertEquals("OPEN", states.get("status#anyDoorOpen"));
        assertEquals("CLOSED", states.get("status#trunkOpen"));
    }

    @Test
    void theWakeUsesTheAppsRoute() throws MyToyotaApiException {
        MyToyotaApiClient client = mock(MyToyotaApiClient.class);
        when(client.post(any(), any())).thenReturn(new JsonObject());
        handler.postRealtime(client);
        verify(client).post(eq(V2), any());
        verify(client, never()).post(eq(V1), any());
    }

    @Test
    void theOldRouteTakesOverWhenTheNewOneIsRefused() throws MyToyotaApiException {
        MyToyotaApiClient client = mock(MyToyotaApiClient.class);
        when(client.post(eq(V2), any())).thenThrow(new MyToyotaApiException("APIGW-403", 403));
        when(client.post(eq(V1), any())).thenReturn(new JsonObject());
        handler.postRealtime(client);
        handler.postRealtime(client);
        verify(client, times(1)).post(eq(V2), any());
        verify(client, times(2)).post(eq(V1), any());
    }

    @Test
    void aBusyCloudDoesNotChangeTheRoute() throws MyToyotaApiException {
        MyToyotaApiClient client = mock(MyToyotaApiClient.class);
        when(client.post(eq(V2), any())).thenThrow(new MyToyotaApiException("429", 429));
        assertThrows(MyToyotaApiException.class, () -> handler.postRealtime(client));
        assertThrows(MyToyotaApiException.class, () -> handler.postRealtime(client));
        verify(client, never()).post(eq(V1), any());
    }

    @Test
    void theReturnCodeInEitherSpelling() {
        assertEquals("000000", MyToyotaVehicleHandler.returnCode(json("{\"payload\":{\"returnCode\":\"000000\"}}")));
        assertEquals("000000", MyToyotaVehicleHandler.returnCode(json("{\"payload\":{\"ReturnCode\":\"000000\"}}")));
        assertNull(MyToyotaVehicleHandler.returnCode(json("{\"payload\":{}}")));
        assertNull(MyToyotaVehicleHandler.returnCode(json("{}")));
    }

    @Test
    void aReservationIsAStartOrAnEnd() {
        JsonObject start = json("{\"command\":\"RESERVE_CHARGE\",\"reservationCharge\":{\"chargeType\":"
                + "\"SET_CHARGING_START_TIME\",\"day\":\"SUNDAY\",\"startTime\":{\"hour\":3,\"minute\":0}}}");
        assertEquals(start, MyToyotaVehicleHandler.chargeReservation("SUNDAY 03:00"));
        assertEquals(start, MyToyotaVehicleHandler.chargeReservation("sun start 3:00"));
        assertEquals(json("{\"command\":\"RESERVE_CHARGE\",\"reservationCharge\":{\"chargeType\":"
                + "\"SET_CHARGING_END_TIME\",\"day\":\"MONDAY\",\"endTime\":{\"hour\":7,\"minute\":30}}}"),
                MyToyotaVehicleHandler.chargeReservation("Monday end 07:30"));
    }

    @Test
    void whatIsNotAReservationIsNotSent() {
        for (String text : new String[] { "SUNDAY 03:00-07:00", "SUNDAY", "03:00", "SOMEDAY 03:00", "SUNDAY 24:00",
                "SUNDAY 03:60", "" }) {
            assertNull(MyToyotaVehicleHandler.chargeReservation(text), text);
        }
    }
}
