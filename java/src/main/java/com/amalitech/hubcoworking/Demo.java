package com.amalitech.hubcoworking;

import com.amalitech.hubcoworking.audit.AuditEntry;
import com.amalitech.hubcoworking.audit.AuditLogDao;
import com.amalitech.hubcoworking.booking.Booking;
import com.amalitech.hubcoworking.booking.BookingDao;
import com.amalitech.hubcoworking.booking.DoubleBookingException;
import com.amalitech.hubcoworking.booking.NewBooking;
import com.amalitech.hubcoworking.db.ConnectionSettings;
import com.amalitech.hubcoworking.db.DataAccessException;
import com.amalitech.hubcoworking.db.Database;
import com.amalitech.hubcoworking.member.Member;
import com.amalitech.hubcoworking.member.MemberDao;
import com.amalitech.hubcoworking.member.NewMember;
import com.amalitech.hubcoworking.resource.ResourceDao;
import java.io.PrintStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

/**
 * Runnable demo: full create, read, update and delete for members and bookings, the
 * database refusing a double-booking, and the audit trail it leaves.
 *
 * <p>Needs sql/schema.sql and sql/seed.sql loaded, and checks for the seed rows it uses
 * before it creates anything. It removes what it creates, even when a step fails, so it
 * can be run repeatedly.
 */
public final class Demo {

    static final int EXIT_OK = 0;
    static final int EXIT_FAILED = 1;

    private static final String STAFF_USER = "demo.front-desk";
    private static final String DEMO_ROOM = "Room A";
    private static final String CLASHING_MEMBER_EMAIL = "bright@voltalabs.com";
    // Africa/Accra is UTC+0 all year, so UTC is the business's local time.
    private static final OffsetDateTime DEMO_START =
            OffsetDateTime.of(2025, 3, 3, 10, 0, 0, 0, ZoneOffset.UTC);

    private final MemberDao members;
    private final BookingDao bookings;
    private final ResourceDao resources;
    private final AuditLogDao auditLog;
    private final PrintStream out;

    public Demo(Database database, PrintStream out) {
        Database staffDatabase = database.actingAs(STAFF_USER);
        this.members = new MemberDao(staffDatabase);
        this.bookings = new BookingDao(staffDatabase);
        this.resources = new ResourceDao(staffDatabase);
        this.auditLog = new AuditLogDao(staffDatabase);
        this.out = out;
    }

    /** Runs the demo against the database named in the environment; returns an exit code. */
    public static int launch(Map<String, String> environment, PrintStream out, PrintStream err) {
        try {
            new Demo(new Database(ConnectionSettings.fromEnvironment(environment)), out).run();
            return EXIT_OK;
        } catch (IllegalStateException | DataAccessException e) {
            err.println("Demo failed: " + e.getMessage());
            return EXIT_FAILED;
        }
    }

    public void run() {
        SeedRows seedRows = findSeedRows();
        Member member = createMember();
        runThenCleanUp(() -> {
            readAndUpdateMember(member);
            exerciseBooking(member, seedRows);
        }, () -> deleteMember(member));
    }

    /**
     * Runs the steps, then the clean-up, even when a step fails. If the clean-up fails
     * too, the step's failure is still the one reported, with the other attached to it.
     */
    private static void runThenCleanUp(Runnable steps, Runnable cleanUp) {
        try {
            steps.run();
        } catch (RuntimeException failure) {
            try {
                cleanUp.run();
            } catch (RuntimeException cleanUpFailure) {
                failure.addSuppressed(cleanUpFailure);
            }
            throw failure;
        }
        cleanUp.run();
    }

    /** The seeded room and second member the demo uses, found before anything is created. */
    private record SeedRows(int roomId, int otherMemberId) {
    }

    private SeedRows findSeedRows() {
        int roomId = required(resources.findByName(DEMO_ROOM), DEMO_ROOM).id();
        Member otherMember = required(members.findByEmail(CLASHING_MEMBER_EMAIL), "member Bright");
        return new SeedRows(roomId, otherMember.id());
    }

    private void exerciseBooking(Member member, SeedRows seedRows) {
        Booking booking = createBooking(member, seedRows.roomId());
        runThenCleanUp(() -> {
            tryClashingBooking(seedRows);
            moveBooking(booking);
        }, () -> deleteBooking(booking));
        printAuditTrail(booking.id());
    }

    private Member createMember() {
        step("MEMBER: create (email typed with capitals and spaces, stored in canonical form)");
        Member created = members.create(
                new NewMember("Abena Mensah", " Abena.Mensah@Example.com ", null));
        show(created);
        return created;
    }

    private void readAndUpdateMember(Member created) {
        step("MEMBER: read by id and by email");
        show(required(members.findById(created.id()), "the new member"));
        show(required(members.findByEmail("ABENA.MENSAH@example.com"), "the new member"));
        out.println("  members in total: " + members.findAll().size());
        step("MEMBER: update the name, then read it back");
        Member renamed = new Member(created.id(), "Abena Mensah-Owusu", created.email(), null);
        out.println("  updated: " + members.update(renamed));
        show(required(members.findById(created.id()), "the renamed member"));
    }

    private Booking createBooking(Member member, int roomId) {
        step("BOOKING: create " + DEMO_ROOM + " 10:00-12:00 on " + DEMO_START.toLocalDate());
        Booking booking = bookings.create(
                new NewBooking(member.id(), roomId, DEMO_START, DEMO_START.plusHours(2)));
        show(booking);
        return booking;
    }

    private void tryClashingBooking(SeedRows seedRows) {
        step("BOOKING: another member tries the same room at 11:00 (overlaps one hour)");
        NewBooking clash = new NewBooking(seedRows.otherMemberId(), seedRows.roomId(),
                DEMO_START.plusHours(1), DEMO_START.plusHours(2));
        try {
            Booking accepted = bookings.create(clash);
            bookings.delete(accepted.id());
            throw new IllegalStateException(
                    "The database accepted a double-booking: the rule is not enforced");
        } catch (DoubleBookingException e) {
            out.println("  refused by the database: " + e.getMessage());
        }
    }

    private void moveBooking(Booking booking) {
        step("BOOKING: update (move it to 13:00-14:00), then read it back");
        Booking moved = booking.movedTo(DEMO_START.plusHours(3), DEMO_START.plusHours(4));
        out.println("  updated: " + bookings.update(moved));
        show(required(bookings.findById(booking.id()), "the moved booking"));
        int bookingCount = bookings.findByMember(booking.memberId()).size();
        out.println("  bookings for this member: " + bookingCount);
    }

    private void deleteBooking(Booking booking) {
        step("BOOKING: delete, then confirm it is gone");
        out.println("  deleted: " + bookings.delete(booking.id()));
        out.println("  still there: " + bookings.findById(booking.id()).isPresent());
    }

    private void deleteMember(Member member) {
        step("MEMBER: delete, then confirm it is gone");
        out.println("  deleted: " + members.delete(member.id()));
        out.println("  still there: " + members.findById(member.id()).isPresent());
    }

    private void printAuditTrail(int bookingId) {
        step("AUDIT: who changed the demo booking, and when");
        for (AuditEntry entry : auditLog.findBookingChanges(bookingId)) {
            out.printf("  %-6s by %s at %s%n",
                    entry.action(), entry.changedBy(), entry.changedAt());
        }
    }

    private static <T> T required(Optional<T> value, String description) {
        return value.orElseThrow(() -> new IllegalStateException(
                "Could not find " + description + "; load sql/seed.sql first"));
    }

    private void step(String title) {
        out.println();
        out.println("== " + title);
    }

    private void show(Object row) {
        out.println("  " + row);
    }
}
