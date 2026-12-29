package app.utils;

import app.exceptions.TooManyAttemptsException;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AttemptLimiterTest
{
    private Instant now;
    private AttemptLimiter limiter;

    @BeforeEach
    void setup()
    {
        now = Instant.parse("2026-12-23T10:00:00Z");
        limiter = new AttemptLimiter(new Clock()
        {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        });
    }

    private long waitTime()
    {
        return assertThrows(TooManyAttemptsException.class, () -> limiter.registerAccountAttempt("claire")).getRetryAfterSeconds();
    }

    private void attempts(int count)
    {
        for (int i = 0; i < count; i++) limiter.registerAccountAttempt("claire");
    }

    @Test
    @DisplayName("The delay doubles from 30 seconds and stops at 5 minutes")
    void delayGrows()
    {
        attempts(5);
        for (long expected : new long[]{30, 60, 120, 240, 300, 300})
        {
            assertEquals(expected, waitTime());
            now = now.plusSeconds(expected);
            limiter.registerAccountAttempt("claire");
        }
    }

    @Test
    @DisplayName("Attempts are forgotten after 15 minutes")
    void attemptsExpire()
    {
        attempts(5);
        now = now.plus(Duration.ofMinutes(15));
        assertDoesNotThrow(() -> attempts(5));
        assertEquals(30, waitTime());
    }

    @Test
    @DisplayName("A correct password clears the account, and other accounts are not affected")
    void successClearsAccount()
    {
        attempts(5);
        assertDoesNotThrow(() -> limiter.registerAccountAttempt("rene"));
        limiter.accountSucceeded("claire");
        assertDoesNotThrow(() -> attempts(5));
    }

    @Test
    @DisplayName("An IP address gets 10 attempts per minute, and its own correct login does not clear them")
    void ipLimit()
    {
        for (int i = 0; i < 9; i++) limiter.registerIpAttempt("10.0.0.1");
        limiter.registerIpAttempt("10.0.0.1");
        limiter.ipSucceeded("10.0.0.1");
        limiter.registerIpAttempt("10.0.0.1");

        assertThrows(TooManyAttemptsException.class, () -> limiter.registerIpAttempt("10.0.0.1"));
        assertDoesNotThrow(() -> limiter.registerIpAttempt("10.0.0.2"));

        now = now.plusSeconds(60);
        assertDoesNotThrow(() -> limiter.registerIpAttempt("10.0.0.1"));
    }

    @Test
    @DisplayName("Many attempts at the same time do not get past the limit")
    void parallelAttempts() throws InterruptedException
    {
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        for (int i = 0; i < 200; i++)
        {
            pool.submit(() ->
            {
                limiter.registerAccountAttempt("claire");
                allowed.incrementAndGet();
            });
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        assertEquals(5, allowed.get());
    }

    @Test
    @DisplayName("X-Forwarded-For is only used behind the proxy, and only the last address")
    void clientIp()
    {
        assertEquals("172.18.0.2", RequestUtil.clientIp("172.18.0.2", "1.2.3.4", false));
        assertEquals("1.2.3.4", RequestUtil.clientIp("172.18.0.2", "1.2.3.4", true));
        assertEquals("1.2.3.4", RequestUtil.clientIp("172.18.0.2", "9.9.9.9, 1.2.3.4", true));
        assertEquals("172.18.0.2", RequestUtil.clientIp("172.18.0.2", null, true));
    }
}
