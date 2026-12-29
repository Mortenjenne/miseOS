package app.utils;

import app.exceptions.TooManyAttemptsException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Limits failed password attempts per account and per IP address.
 * An attempt is counted before the password is checked and removed again if the password was correct.
 * That way, many requests at the same time cannot get past the limit.
 * The attempts are kept in memory, so they are cleared when the server restarts.
 */
public class AttemptLimiter
{
    private static final int FREE_ACCOUNT_ATTEMPTS = 5;
    private static final Duration ACCOUNT_WINDOW = Duration.ofMinutes(15);
    private static final Duration FIRST_DELAY = Duration.ofSeconds(30);
    private static final Duration MAX_DELAY = Duration.ofMinutes(5);
    private static final int MAX_IP_ATTEMPTS = 10;
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private final Map<String, AccountAttempts> accounts = new HashMap<>();
    private final Map<String, Deque<Instant>> ips = new HashMap<>();

    public AttemptLimiter(Clock clock)
    {
        this.clock = clock;
    }

    public synchronized void registerAccountAttempt(String account)
    {
        Instant now = clock.instant();
        accounts.values().removeIf(a -> !a.lastAttempt.plus(ACCOUNT_WINDOW).isAfter(now));

        AccountAttempts attempts = accounts.computeIfAbsent(account, key -> new AccountAttempts());
        requirePassed(attempts.blockedUntil, now);

        attempts.count++;
        attempts.lastAttempt = now;
        attempts.blockedUntil = now.plus(delayAfter(attempts.count));
    }

    public synchronized void registerIpAttempt(String ip)
    {
        Instant now = clock.instant();
        ips.values().forEach(times -> times.removeIf(time -> !time.plus(IP_WINDOW).isAfter(now)));
        ips.values().removeIf(Deque::isEmpty);

        Deque<Instant> times = ips.computeIfAbsent(ip, key -> new ArrayDeque<>());
        if (times.size() >= MAX_IP_ATTEMPTS)
        {
            requirePassed(times.peekFirst().plus(IP_WINDOW), now);
        }
        times.addLast(now);
    }

    public synchronized void accountSucceeded(String account)
    {
        accounts.remove(account);
    }

    // Only the correct attempt is removed, so an attacker cannot clear the limit with their own login
    public synchronized void ipSucceeded(String ip)
    {
        Deque<Instant> times = ips.get(ip);
        if (times != null)
        {
            times.pollLast();
        }
    }

    // 30 seconds after the 5th attempt, then 1, 2 and 4 minutes, and never more than 5 minutes
    private Duration delayAfter(int count)
    {
        if (count < FREE_ACCOUNT_ATTEMPTS)
        {
            return Duration.ZERO;
        }

        int doublings = Math.min(count - FREE_ACCOUNT_ATTEMPTS, 10);
        Duration delay = FIRST_DELAY.multipliedBy(1L << doublings);
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }

    private void requirePassed(Instant blockedUntil, Instant now)
    {
        if (now.isBefore(blockedUntil))
        {
            throw new TooManyAttemptsException(Duration.between(now, blockedUntil).plusMillis(999).toSeconds());
        }
    }

    private static class AccountAttempts
    {
        private int count = 0;
        private Instant lastAttempt;
        private Instant blockedUntil = Instant.MIN;
    }
}
