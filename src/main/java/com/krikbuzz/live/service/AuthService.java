package com.krikbuzz.live.service;

import com.krikbuzz.live.dto.ApiDtos.AuthResponse;
import com.krikbuzz.live.dto.ApiDtos.LoginRequest;
import com.krikbuzz.live.dto.ApiDtos.SignupRequest;
import com.krikbuzz.live.dto.ApiDtos.UserView;
import com.krikbuzz.live.exception.ApiException;
import com.krikbuzz.live.model.Role;
import com.krikbuzz.live.model.UserEntity;
import com.krikbuzz.live.repository.UserRepository;
import com.krikbuzz.live.security.AuthUser;
import com.krikbuzz.live.security.JwtService;
import com.krikbuzz.live.security.PasswordService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository, PasswordService passwordService, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse signup(SignupRequest request) {
        String email = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }
        String hash = passwordService.hash(request.password());
        // Public signup always assigns FAN role; ADMIN cannot be self-assigned.
        UserEntity user = userRepository.save(new UserEntity(email, request.name().trim(), hash, Role.FAN));
        return toAuthResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim().toLowerCase();
        UserEntity user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password."));
        if (!passwordService.verify(request.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        }
        return toAuthResponse(user);
    }

    public UserView toUserView(AuthUser user) {
        return new UserView(user.userId(), user.email(), user.name(), user.role().toApiValue());
    }

    private AuthResponse toAuthResponse(UserEntity user) {
        AuthUser authUser = new AuthUser(user.getId(), user.getEmail(), user.getName(), user.getRole());
        String token = jwtService.generateToken(authUser);
        return new AuthResponse(token, toUserView(authUser));
    }
}
