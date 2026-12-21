package com.krikbuzz.live.security;

import com.krikbuzz.live.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

import java.util.Optional;

public final class AuthContext {

    public static final String REQUEST_ATTR = "KRIKBUZZ_AUTH_USER";

    private AuthContext() {
    }

    public static Optional<AuthUser> currentUser(HttpServletRequest request) {
        Object value = request.getAttribute(REQUEST_ATTR);
        if (value instanceof AuthUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    public static AuthUser requireUser(HttpServletRequest request) {
        return currentUser(request)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required. Please log in."));
    }

    public static AuthUser requireAdmin(HttpServletRequest request) {
        AuthUser user = requireUser(request);
        if (!user.isAdmin()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Admin role required for this action.");
        }
        return user;
    }
}
