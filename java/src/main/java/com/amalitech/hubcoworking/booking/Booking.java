package com.amalitech.hubcoworking.booking;

import java.time.OffsetDateTime;

/** A booking of one room or desk for the whole-hour range [startsAt, endsAt). */
public record Booking(
        int id, int memberId, int resourceId, OffsetDateTime startsAt, OffsetDateTime endsAt) {

    /** The same booking moved to a new time range. */
    public Booking movedTo(OffsetDateTime newStartsAt, OffsetDateTime newEndsAt) {
        return new Booking(id, memberId, resourceId, newStartsAt, newEndsAt);
    }
}
