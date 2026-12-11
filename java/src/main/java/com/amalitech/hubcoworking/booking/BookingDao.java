package com.amalitech.hubcoworking.booking;

import com.amalitech.hubcoworking.db.DataAccessException;
import com.amalitech.hubcoworking.db.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Create, read, update and delete for {@code booking}. Every statement is parameterized.
 *
 * <p>The no-double-booking rule lives in the schema (an exclusion constraint), not here:
 * this class only turns the database's refusal into a {@link DoubleBookingException}.
 */
public final class BookingDao {

    /** PostgreSQL SQLSTATE for exclusion_violation. */
    private static final String EXCLUSION_VIOLATION = "23P01";

    private static final String COLUMNS = "booking_id, member_id, resource_id, starts_at, ends_at";
    private static final String INSERT = "INSERT INTO booking"
            + " (member_id, resource_id, starts_at, ends_at) VALUES (?, ?, ?, ?)"
            + " RETURNING " + COLUMNS;
    private static final String SELECT_BY_ID =
            "SELECT " + COLUMNS + " FROM booking WHERE booking_id = ?";
    private static final String SELECT_BY_MEMBER =
            "SELECT " + COLUMNS + " FROM booking WHERE member_id = ? ORDER BY starts_at";
    private static final String UPDATE = "UPDATE booking"
            + " SET member_id = ?, resource_id = ?, starts_at = ?, ends_at = ?"
            + " WHERE booking_id = ?";
    private static final String DELETE = "DELETE FROM booking WHERE booking_id = ?";

    private final Database database;

    /** @param database used for reads, and for writes recorded under its acting staff member */
    public BookingDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    /** @throws DoubleBookingException if the resource is already booked for an overlapping hour */
    public Booking create(NewBooking newBooking) {
        Objects.requireNonNull(newBooking, "newBooking");
        return refusingDoubleBookings(newBooking.resourceId(), () ->
                database.inTransaction("create booking", connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                        statement.setInt(1, newBooking.memberId());
                        statement.setInt(2, newBooking.resourceId());
                        statement.setObject(3, newBooking.startsAt());
                        statement.setObject(4, newBooking.endsAt());
                        try (ResultSet row = statement.executeQuery()) {
                            return returnedBooking(row);
                        }
                    }
                }));
    }

    public Optional<Booking> findById(int bookingId) {
        return database.read("find booking " + bookingId, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_ID)) {
                statement.setInt(1, bookingId);
                try (ResultSet row = statement.executeQuery()) {
                    return row.next() ? Optional.of(toBooking(row)) : Optional.empty();
                }
            }
        });
    }

    public List<Booking> findByMember(int memberId) {
        return database.read("list bookings of member " + memberId, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_MEMBER)) {
                statement.setInt(1, memberId);
                try (ResultSet rows = statement.executeQuery()) {
                    List<Booking> bookings = new ArrayList<>();
                    while (rows.next()) {
                        bookings.add(toBooking(rows));
                    }
                    return bookings;
                }
            }
        });
    }

    /**
     * Changes a booking, for example to move it to another hour. The audit log keeps the
     * old values.
     *
     * @return true if the booking existed and was updated
     * @throws DoubleBookingException if the new hours clash with another booking
     */
    public boolean update(Booking booking) {
        Objects.requireNonNull(booking, "booking");
        return refusingDoubleBookings(booking.resourceId(), () ->
                database.inTransaction("update booking " + booking.id(), connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(UPDATE)) {
                        statement.setInt(1, booking.memberId());
                        statement.setInt(2, booking.resourceId());
                        statement.setObject(3, booking.startsAt());
                        statement.setObject(4, booking.endsAt());
                        statement.setInt(5, booking.id());
                        return statement.executeUpdate() == 1;
                    }
                }));
    }

    /** @return true if the booking existed and was deleted */
    public boolean delete(int bookingId) {
        return database.inTransaction("delete booking " + bookingId, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(DELETE)) {
                statement.setInt(1, bookingId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private static <T> T refusingDoubleBookings(int resourceId, Supplier<T> write) {
        try {
            return write.get();
        } catch (DataAccessException e) {
            if (EXCLUSION_VIOLATION.equals(e.sqlState())) {
                throw new DoubleBookingException(resourceId, e);
            }
            throw e;
        }
    }

    /** INSERT ... RETURNING gives one row unless something, such as a trigger, skipped it. */
    private static Booking returnedBooking(ResultSet row) throws SQLException {
        if (!row.next()) {
            throw new IllegalStateException("The database did not return the new booking");
        }
        return toBooking(row);
    }

    private static Booking toBooking(ResultSet row) throws SQLException {
        return new Booking(
                row.getInt("booking_id"),
                row.getInt("member_id"),
                row.getInt("resource_id"),
                row.getObject("starts_at", OffsetDateTime.class),
                row.getObject("ends_at", OffsetDateTime.class));
    }
}
