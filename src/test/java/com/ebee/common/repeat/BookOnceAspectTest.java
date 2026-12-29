package com.ebee.common.repeat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookOnceAspectTest {

    static class Money {
        int saved;

        @BookOnce
        public int pay(BigDecimal amount) {
            if (amount.signum() < 0) throw new IllegalArgumentException("Below zero");
            return ++saved;
        }
    }

    private final Set<String> keys = new HashSet<>();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final Money target = new Money();
    private Money money;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(i -> keys.add(i.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> keys.remove(i.<String>getArgument(0)));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(new BookOnceAspect(redis, new ObjectMapper()));
        money = factory.getProxy();
        from("anna@ebee.test");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void from(String user) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/pay");
        request.setUserPrincipal(() -> user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void theSameRequestAgain_isRefusedAndNotSaved() {
        money.pay(BigDecimal.TEN);

        assertThatThrownBy(() -> money.pay(BigDecimal.TEN))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("not saved twice");
        assertThat(target.saved).isEqualTo(1);
    }

    @Test
    void anotherAmountOrAnotherPerson_isSaved() {
        money.pay(BigDecimal.TEN);
        money.pay(BigDecimal.ONE);
        from("ravi@ebee.test");
        money.pay(BigDecimal.TEN);

        assertThat(target.saved).isEqualTo(3);
    }

    @Test
    void aRefusedRequest_mayBeSentAgain() {
        BigDecimal wrong = BigDecimal.TEN.negate();
        assertThatThrownBy(() -> money.pay(wrong)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> money.pay(wrong)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withoutRedis_everythingIsSaved() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        money.pay(BigDecimal.TEN);
        money.pay(BigDecimal.TEN);

        assertThat(target.saved).isEqualTo(2);
    }
}
