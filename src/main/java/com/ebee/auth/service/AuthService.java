package com.ebee.auth.service;

import com.ebee.auth.dto.AuthResponse;
import com.ebee.auth.dto.LoginRequest;
import com.ebee.auth.dto.RegisterRequest;
import com.ebee.user.dto.UserResponse;

import java.util.UUID;

public interface AuthService {

    AuthResponse login(LoginRequest request, String clientIp);

    /** The same, told which browser or app (and, from the Ebee apps, which install) is signing in. */
    default AuthResponse login(LoginRequest request, String clientIp, String userAgent, String deviceId) {
        return login(request, clientIp);
    }

    UserResponse register(RegisterRequest request);

    AuthResponse refreshToken(String refreshToken);

    /** Signs out the device the session belongs to, or every device when the session isn't known. */
    void logout(String email, UUID sessionId);

    /** A fresh session for someone who has just proved their password, on the device they proved it on. */
    AuthResponse startSession(String email);

    void changePassword(String email, String currentPassword, String newPassword);

    void forgotPassword(String email, String clientIp);

    String verifyOtp(String email, String otp);

    void resetPassword(String resetToken, String newPassword);
}
