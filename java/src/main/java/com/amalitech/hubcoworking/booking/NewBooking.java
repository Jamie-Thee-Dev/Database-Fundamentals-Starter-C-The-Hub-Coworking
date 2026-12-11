package com.amalitech.hubcoworking.booking;

import java.time.OffsetDateTime;
import java.util.Objects;

/** The details of a booking to be created: who, which room or desk, and which hours. */
public record NewBooking(
        int memberId, int resourceId, OffsetDateTime startsAt, OffsetDateTime endsAt) {

    public NewBooking {
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(endsAt, "endsAt");
    }
}
