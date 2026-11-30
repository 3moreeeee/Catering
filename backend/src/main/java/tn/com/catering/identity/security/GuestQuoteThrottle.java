package tn.com.catering.identity.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Keeps the open "demande de devis" form from being used as a spam cannon.
 *
 * <p>A real buyer sends a handful of requests a day. Each address may send
 * {@value #PER_ADDRESS} in an hour and the whole site {@value #OVERALL} in an
 * hour; beyond that the request is refused until the window moves on. The
 * counts live in memory: a restart forgets them, which is acceptable for a
 * limit whose only purpose is to stop a flood.
 */
@Component
public class GuestQuoteThrottle {

    static final int PER_ADDRESS = 5;
    static final int OVERALL = 200;
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final String EVERYONE = "*";

    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();
    private final Clock clock;

    public GuestQuoteThrottle() {
        this(Clock.systemUTC());
    }

    GuestQuoteThrottle(Clock clock) {
        this.clock = clock;
    }

    /** Records the attempt and answers whether it may go ahead. */
    public synchronized boolean tryAcquire(String address) {
        Instant now = clock.instant();
        if (hits.size() > 10_000) hits.entrySet().removeIf(e -> e.getValue().isEmpty());
        Deque<Instant> mine = window(address == null ? "unknown" : address, now);
        Deque<Instant> all = window(EVERYONE, now);
        if (mine.size() >= PER_ADDRESS || all.size() >= OVERALL) return false;
        mine.addLast(now);
        all.addLast(now);
        return true;
    }

    private Deque<Instant> window(String key, Instant now) {
        Deque<Instant> times = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        Instant cutoff = now.minus(WINDOW);
        while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) times.pollFirst();
        return times;
    }
}
