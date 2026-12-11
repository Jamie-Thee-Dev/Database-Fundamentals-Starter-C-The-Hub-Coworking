package com.amalitech.hubcoworking.member;

import com.amalitech.hubcoworking.db.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Create, read, update and delete for {@code member}. Every statement is parameterized. */
public final class MemberDao {

    private static final String COLUMNS = "member_id, full_name, email, company_id";
    private static final String INSERT = "INSERT INTO member (full_name, email, company_id)"
            + " VALUES (?, ?, ?) RETURNING " + COLUMNS;
    private static final String SELECT_BY_ID =
            "SELECT " + COLUMNS + " FROM member WHERE member_id = ?";
    private static final String SELECT_BY_EMAIL =
            "SELECT " + COLUMNS + " FROM member WHERE email = ?";
    private static final String SELECT_ALL =
            "SELECT " + COLUMNS + " FROM member ORDER BY full_name, member_id";
    private static final String UPDATE =
            "UPDATE member SET full_name = ?, email = ?, company_id = ? WHERE member_id = ?";
    private static final String DELETE = "DELETE FROM member WHERE member_id = ?";

    private final Database database;

    /** @param database used for reads, and for writes recorded under its acting staff member */
    public MemberDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    public Member create(NewMember newMember) {
        Objects.requireNonNull(newMember, "newMember");
        return database.inTransaction("create member", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                bindDetails(statement, newMember);
                try (ResultSet row = statement.executeQuery()) {
                    return returnedMember(row);
                }
            }
        });
    }

    public Optional<Member> findById(int memberId) {
        return database.read("find member " + memberId, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_ID)) {
                statement.setInt(1, memberId);
                return firstMember(statement);
            }
        });
    }

    public Optional<Member> findByEmail(String email) {
        String canonical = NewMember.canonicalEmail(email);
        return database.read("find member by email", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_EMAIL)) {
                statement.setString(1, canonical);
                return firstMember(statement);
            }
        });
    }

    public List<Member> findAll() {
        return database.read("list members", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_ALL);
                    ResultSet rows = statement.executeQuery()) {
                List<Member> members = new ArrayList<>();
                while (rows.next()) {
                    members.add(toMember(rows));
                }
                return members;
            }
        });
    }

    /** @return true if the member existed and was updated */
    public boolean update(Member member) {
        Objects.requireNonNull(member, "member");
        NewMember details = new NewMember(member.fullName(), member.email(), member.companyId());
        return database.inTransaction("update member " + member.id(), connection -> {
            try (PreparedStatement statement = connection.prepareStatement(UPDATE)) {
                bindDetails(statement, details);
                statement.setInt(4, member.id());
                return statement.executeUpdate() == 1;
            }
        });
    }

    /**
     * Deletes a member who has no history. A member with bookings, memberships or invoices
     * cannot be deleted (ON DELETE RESTRICT): that raises a DataAccessException with
     * SQLSTATE 23001 on PostgreSQL 18 (23503 on PostgreSQL 17 and earlier).
     *
     * @return true if the member existed and was deleted
     */
    public boolean delete(int memberId) {
        return database.inTransaction("delete member " + memberId, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(DELETE)) {
                statement.setInt(1, memberId);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private static void bindDetails(PreparedStatement statement, NewMember details)
            throws SQLException {
        statement.setString(1, details.fullName());
        statement.setString(2, details.email());
        if (details.companyId() == null) {
            statement.setNull(3, Types.INTEGER);
        } else {
            statement.setInt(3, details.companyId());
        }
    }

    /** INSERT ... RETURNING gives one row unless something, such as a trigger, skipped it. */
    private static Member returnedMember(ResultSet row) throws SQLException {
        if (!row.next()) {
            throw new IllegalStateException("The database did not return the new member");
        }
        return toMember(row);
    }

    private static Optional<Member> firstMember(PreparedStatement statement) throws SQLException {
        try (ResultSet row = statement.executeQuery()) {
            return row.next() ? Optional.of(toMember(row)) : Optional.empty();
        }
    }

    private static Member toMember(ResultSet row) throws SQLException {
        return new Member(
                row.getInt("member_id"),
                row.getString("full_name"),
                row.getString("email"),
                row.getObject("company_id", Integer.class));
    }
}
