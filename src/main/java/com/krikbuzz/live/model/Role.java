package com.krikbuzz.live.model;

public enum Role {
    FAN,
    ADMIN;

    public String toApiValue() {
        return name().toLowerCase();
    }
}
