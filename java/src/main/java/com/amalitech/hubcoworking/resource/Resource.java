package com.amalitech.hubcoworking.resource;

/** A bookable room or desk. {@code resourceType} is ROOM or DESK. */
public record Resource(int id, String name, String resourceType) {
}
