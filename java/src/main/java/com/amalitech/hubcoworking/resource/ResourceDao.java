package com.amalitech.hubcoworking.resource;

import com.amalitech.hubcoworking.db.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Objects;
import java.util.Optional;

/** Looks up rooms and desks. Every statement is parameterized. */
public final class ResourceDao {

    private static final String SELECT_BY_NAME =
            "SELECT resource_id, name, resource_type FROM resource WHERE name = ?";

    private final Database database;

    public ResourceDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    public Optional<Resource> findByName(String name) {
        Objects.requireNonNull(name, "name");
        return database.read("find resource " + name, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_NAME)) {
                statement.setString(1, name);
                try (ResultSet row = statement.executeQuery()) {
                    return row.next()
                            ? Optional.of(new Resource(row.getInt("resource_id"),
                                    row.getString("name"), row.getString("resource_type")))
                            : Optional.empty();
                }
            }
        });
    }
}
