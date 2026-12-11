package com.amalitech.hubcoworking.db;

import java.util.Map;
import java.util.Objects;

/** Where and how to connect. The password always comes from outside the source code. */
public record ConnectionSettings(String url, String user, String password) {

    static final String URL_VARIABLE = "HUB_DB_URL";
    static final String USER_VARIABLE = "HUB_DB_USER";
    static final String PASSWORD_VARIABLE = "HUB_DB_PASSWORD";

    private static final String DEFAULT_URL = "jdbc:postgresql://localhost:5432/hub";
    // The limited login created by sql/roles.sql, not the postgres superuser.
    private static final String DEFAULT_USER = "hub_app";
    private static final String HIDDEN_PASSWORD = "****";

    public ConnectionSettings {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(user, "user");
        Objects.requireNonNull(password, "password");
    }

    /**
     * Reads HUB_DB_URL, HUB_DB_USER and HUB_DB_PASSWORD. URL and user have local
     * defaults; the password never does.
     *
     * @throws IllegalStateException if HUB_DB_PASSWORD is missing or blank
     */
    public static ConnectionSettings fromEnvironment(Map<String, String> environment) {
        String password = valueOrNull(environment, PASSWORD_VARIABLE);
        if (password == null) {
            throw new IllegalStateException("Set " + PASSWORD_VARIABLE
                    + " (and optionally " + URL_VARIABLE + " and " + USER_VARIABLE + ")");
        }
        return new ConnectionSettings(
                valueOrDefault(environment, URL_VARIABLE, DEFAULT_URL),
                valueOrDefault(environment, USER_VARIABLE, DEFAULT_USER),
                password);
    }

    /** Never shows the password, so logging these settings cannot leak it. */
    @Override
    public String toString() {
        return "ConnectionSettings[url=" + url + ", user=" + user
                + ", password=" + HIDDEN_PASSWORD + "]";
    }

    private static String valueOrDefault(
            Map<String, String> environment, String name, String fallback) {
        String value = valueOrNull(environment, name);
        return value == null ? fallback : value;
    }

    private static String valueOrNull(Map<String, String> environment, String name) {
        String value = environment.get(name);
        return value == null || value.isBlank() ? null : value;
    }
}
