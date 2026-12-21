package com.krikbuzz.live.security;

import com.krikbuzz.live.model.Role;

public record AuthUser(Long userId, String email, String name, Role role) {
    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
