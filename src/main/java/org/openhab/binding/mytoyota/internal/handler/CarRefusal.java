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

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Finds the car's refusal of a remote command among its notifications. The cloud accepts a command ("000000", or
 * no return code at all) before the car has tried it; when the car then cannot do it, the only word of that is a
 * notification minutes later: "There was an error while processing your request", "could not be completed because
 * a keyfob was detected", "cannot be completed while vehicle is being driven", ... Confirmations ("The vehicle is
 * now locked") and status messages ("Your driver's door is open") are not refusals.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
final class CarRefusal {

    /** How long after a command a refusal still belongs to it (the bZ4X took 4 min on 2026-11-21). */
    static final Duration WINDOW = Duration.ofMinutes(15);

    /** Allowance for the car's and the server's clocks: a refusal stamped a little before the send. */
    private static final Duration SKEW = Duration.ofSeconds(30);

    private static final Pattern REFUSAL = Pattern.compile(
            "error while processing|could not be completed|cannot be completed|couldn.t start|preconditions"
                    + "|you can only start",
            Pattern.CASE_INSENSITIVE);

    /** One notification: when the car sent it, and its text. */
    record Notice(Instant when, String message) {
    }

    private CarRefusal() {
    }

    /** The text of the earliest refusal sent within {@link #WINDOW} after {@code sentAt}, or null. */
    static @Nullable String find(Instant sentAt, Iterable<Notice> notices) {
        Notice best = null;
        for (Notice n : notices) {
            if (n.when().isBefore(sentAt.minus(SKEW)) || n.when().isAfter(sentAt.plus(WINDOW))
                    || !REFUSAL.matcher(n.message()).find()) {
                continue;
            }
            if (best == null || n.when().isBefore(best.when())) {
                best = n;
            }
        }
        return best == null ? null : best.message();
    }
}
