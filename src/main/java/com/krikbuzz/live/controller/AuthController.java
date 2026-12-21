package com.krikbuzz.live.controller;

import com.krikbuzz.live.dto.ApiDtos.AuthResponse;
import com.krikbuzz.live.dto.ApiDtos.LoginRequest;
import com.krikbuzz.live.dto.ApiDtos.SignupRequest;
import com.krikbuzz.live.dto.ApiDtos.UserView;
import com.krikbuzz.live.security.AuthContext;
import com.krikbuzz.live.security.AuthUser;
import com.krikbuzz.live.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/signup")
    public ResponseEntity<AuthResponse> signup(@Valid @RequestBody SignupRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.signup(request));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/me")
    public UserView me(HttpServletRequest request) {
        AuthUser user = AuthContext.requireUser(request);
        return authService.toUserView(user);
    }
}
