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
package org.openhab.binding.mytoyota.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.net.http.HttpRequest;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * What the gateway demands of every request since 2026-12-16 about 17:00 CET: the header x-osname, and an app
 * version it still allows. Without them every read and every remote command answers 403 (pytoyoda #378, #379).
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
public class GatewayHeadersTest {

    private static HttpRequest request(String method) throws MyToyotaApiException {
        return new MyToyotaApiClient("user", "password", "T").buildApiRequest(method,
                MyToyotaApiClient.ENDPOINT_VEHICLES, "VIN", "POST".equals(method) ? new JsonObject() : null, "token",
                "uuid");
    }

    private static String header(HttpRequest request, String name) {
        Optional<String> value = request.headers().firstValue(name);
        return value.isPresent() ? value.get() : "missing";
    }

    @Test
    public void readsAndCommandsSayWhichSystemTheAppRunsOn() throws MyToyotaApiException {
        assertEquals("Android", header(request("GET"), "x-osname"));
        assertEquals("Android", header(request("POST"), "x-osname"));
    }

    @Test
    public void theAppVersionIsOneTheGatewayAllows() throws MyToyotaApiException {
        String[] v = header(request("GET"), "x-appversion").split("\\.");
        int version = Integer.parseInt(v[0]) * 10000 + Integer.parseInt(v[1]) * 100 + Integer.parseInt(v[2]);
        assertTrue(version >= 22601, "2.26.0 and older are refused");
    }
}
