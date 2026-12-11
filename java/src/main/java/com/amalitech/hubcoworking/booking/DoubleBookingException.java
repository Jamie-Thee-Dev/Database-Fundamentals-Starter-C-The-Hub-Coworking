package com.amalitech.hubcoworking.booking;

import com.amalitech.hubcoworking.db.DataAccessException;
import java.io.Serial;

/** The database refused a booking: the room or desk is already booked for an overlapping hour. */
public class DoubleBookingException extends DataAccessException {

    @Serial
    private static final long serialVersionUID = 1L;

    public DoubleBookingException(int resourceId, DataAccessException cause) {
        super("Resource " + resourceId + " is already booked for an overlapping hour", cause);
    }
}
