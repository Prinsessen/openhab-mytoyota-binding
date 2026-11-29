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

import java.time.Instant;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mytoyota.internal.handler.CarRefusal.Notice;

/**
 * The cloud answers a remote command "000000" or with no return code at all (shown as "Success") before the car
 * has tried it; the car's refusal comes minutes later as a notification. Until 1.9.12 lastCommandResult kept
 * saying "Success" (Charge Now without a charging plan, forum thread 170453 #15-16). The texts are the ones the
 * bZ4X sent between 2026-09 and 2026-11.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class CarRefusalTest {

    private static final Instant SENT = Instant.parse("2026-11-21T22:00:05Z");

    private static Notice at(String isoTime, String message) {
        return new Notice(Instant.parse(isoTime), message);
    }

    @Test
    void theCarsErrorAfterACommandIsItsRefusal() {
        String error = "There was an error while processing your request. Please try again. If you receive this error"
                + " repeatedly, please contact your dealer for assistance. [209]";
        assertEquals(error, CarRefusal.find(SENT, List.of(at("2026-11-21T22:04:07Z", error))));
    }

    @Test
    void everyRefusalTheCarHasSentIsRecognised() {
        for (String text : List.of(
                "Your request could not be completed because a keyfob was detected in your vehicle. [70]",
                "Your request could not be completed due to a communication error. Please try again later. [C2]",
                "This request cannot be completed while vehicle is being driven. Please park your vehicle and try again. [40]",
                "Please make sure all preconditions are met, then try again. [60]",
                "Climate Control couldn‘t start. Please check that all doors are locked, windows are closed and"
                        + " there is no key inside the car.",
                "You can only start climate for a total of 20 minutes between 2 ignition starts. To reset and use this"
                        + " feature again please go to the car and start and then stop the engine. [D3]")) {
            assertEquals(text, CarRefusal.find(SENT, List.of(at("2026-11-21T22:01:00Z", text))), text);
        }
    }

    @Test
    void confirmationsAndStatusMessagesAreNotRefusals() {
        List<Notice> notices = List.of(at("2026-11-21T22:01:00Z", "The vehicle is now locked."),
                at("2026-11-21T22:01:30Z", "The charging of your car was interrupted."),
                at("2026-11-21T22:02:00Z", "Your driver’s door is open."),
                at("2026-11-21T22:02:30Z", "Your hazard lights have been turned on successfully and will turn off automatically."));
        assertNull(CarRefusal.find(SENT, notices));
    }

    @Test
    void anErrorFromBeforeTheCommandOrLongAfterItIsNotItsAnswer() {
        String error = "There was an error while processing your request. Please try again. [02]";
        assertNull(CarRefusal.find(SENT, List.of(at("2026-11-21T21:58:00Z", error))), "before the command");
        assertNull(CarRefusal.find(SENT, List.of(at("2026-11-21T22:20:06Z", error))), "more than 15 min after");
    }

    @Test
    void theFirstRefusalAfterTheCommandCountsWhateverTheListOrder() {
        // the cloud lists the newest first
        String keyfob = "Your request could not be completed because a keyfob was detected in your vehicle. [70]";
        String later = "There was an error while processing your request. Please try again. [02]";
        assertEquals(keyfob, CarRefusal.find(SENT,
                List.of(at("2026-11-21T22:09:00Z", later), at("2026-11-21T22:03:00Z", keyfob),
                        at("2026-11-21T21:50:00Z", later))));
    }
}
