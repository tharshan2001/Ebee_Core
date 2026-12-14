package com.ebee.auth.service;

import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.EmailRequest;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An emailed code works for what it was sent for, and a password reset works once. */
@Transactional
class CodeAndResetTest extends RealDatabaseTest {

    @Autowired private AuthService authService;
    @MockBean private OtpService otpService;

    @Test
    void aResetLinkWorksOnlyOnce() {
        String email = agent().getUser().getEmail();
        when(otpService.verifyOtp(email, "123456")).thenReturn(true);
        String token = authService.verifyOtp(email, "123456");

        authService.resetPassword(token, "First-password-1");

        assertThatThrownBy(() -> authService.resetPassword(token, "Second-password-2"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid or expired reset link");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBackupCodeCannotResetAPassword() {
        Map<String, String> redisValues = new HashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        org.mockito.Mockito.doAnswer(call -> redisValues.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), org.mockito.ArgumentMatchers.anyLong(), any());
        when(values.get(any())).thenAnswer(call -> redisValues.get((String) call.getArgument(0)));
        NotificationPort mail = mock(NotificationPort.class);
        OtpService codes = new OtpService(redis, mail, mock(UserRepository.class));

        codes.generateAndSendOtp("owner@ebee.test", "backup operation");
        ArgumentCaptor<EmailRequest> sent = ArgumentCaptor.forClass(EmailRequest.class);
        verify(mail).sendEmail(sent.capture());
        Matcher code = Pattern.compile("\\d{6}").matcher(sent.getValue().getBody());
        assertThat(code.find()).isTrue();

        assertThat(codes.verifyOtp("owner@ebee.test", code.group())).isFalse();
    }
}
