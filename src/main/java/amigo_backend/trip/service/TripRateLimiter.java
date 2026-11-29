package amigo_backend.trip.service;

import amigo_backend.common.exception.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Limits on trip planner work that costs the ML service real money or
 * capacity, which it does not limit itself:
 * <ul>
 *     <li>new trips: each one queues an LLM draft on the ML service's shared
 *     job queue, so per user (hour and day) and in total (hour);</li>
 *     <li>voice notes: speech-to-text is billed per second of audio, so per
 *     user (count and bytes per hour), and only a few at a time because each
 *     upload is held in memory while it is forwarded.</li>
 * </ul>
 * Chat messages are not limited here: the ML service caps them (20 per member
 * per trip, 60 per user per day). Counts are kept in memory, per instance, in
 * fixed windows.
 */
@Component
public class TripRateLimiter {

    private static final String GLOBAL = "*";
    private static final int EVICT_ABOVE = 10_000;

    private final Clock clock;
    private final long tripsPerUserPerHour;
    private final long tripsPerUserPerDay;
    private final long tripsPerHour;
    private final long voiceNotesPerUserPerHour;
    private final long voiceBytesPerUserPerHour;
    private final Semaphore voiceSlots;

    private final Window tripsHourly = new Window(Duration.ofHours(1));
    private final Window tripsDaily = new Window(Duration.ofDays(1));
    private final Window voiceNotesHourly = new Window(Duration.ofHours(1));
    private final Window voiceBytesHourly = new Window(Duration.ofHours(1));

    @Autowired
    public TripRateLimiter(
            @Value("${ml.trips.limits.trips-per-user-per-hour:5}") long tripsPerUserPerHour,
            @Value("${ml.trips.limits.trips-per-user-per-day:20}") long tripsPerUserPerDay,
            @Value("${ml.trips.limits.trips-per-hour:100}") long tripsPerHour,
            @Value("${ml.trips.limits.voice-notes-per-user-per-hour:20}") long voiceNotesPerUserPerHour,
            @Value("${ml.trips.limits.voice-per-user-per-hour:20MB}") DataSize voicePerUserPerHour,
            @Value("${ml.trips.limits.voice-concurrent:2}") int voiceConcurrent
    ) {
        this(Clock.systemUTC(), tripsPerUserPerHour, tripsPerUserPerDay, tripsPerHour, voiceNotesPerUserPerHour,
                voicePerUserPerHour.toBytes(), voiceConcurrent);
    }

    TripRateLimiter(
            Clock clock,
            long tripsPerUserPerHour,
            long tripsPerUserPerDay,
            long tripsPerHour,
            long voiceNotesPerUserPerHour,
            long voiceBytesPerUserPerHour,
            int voiceConcurrent
    ) {
        this.clock = clock;
        this.tripsPerUserPerHour = tripsPerUserPerHour;
        this.tripsPerUserPerDay = tripsPerUserPerDay;
        this.tripsPerHour = tripsPerHour;
        this.voiceNotesPerUserPerHour = voiceNotesPerUserPerHour;
        this.voiceBytesPerUserPerHour = voiceBytesPerUserPerHour;
        this.voiceSlots = new Semaphore(Math.max(1, voiceConcurrent));
    }

    /** Counts one new trip for the user, or 429 when a limit is reached (nothing is counted then). */
    public void checkTripCreation(long userId) {

        long now = clock.millis();
        String user = Long.toString(userId);

        if (!tripsHourly.tryConsume(user, 1, tripsPerUserPerHour, now)) {
            throw tooMany("You have planned a lot of trips in the last hour. Try again later");
        }

        if (!tripsDaily.tryConsume(user, 1, tripsPerUserPerDay, now)) {
            tripsHourly.refund(user, 1, now);
            throw tooMany("You have reached today's limit for new trips. Try again tomorrow");
        }

        if (!tripsHourly.tryConsume(GLOBAL, 1, tripsPerHour, now)) {
            tripsHourly.refund(user, 1, now);
            tripsDaily.refund(user, 1, now);
            throw tooMany("Trip planning is very busy right now. Try again in a little while");
        }
    }

    /** Gives back a trip counted by {@link #checkTripCreation} when the ML service did not create it. */
    public void refundTripCreation(long userId) {

        long now = clock.millis();
        String user = Long.toString(userId);

        tripsHourly.refund(user, 1, now);
        tripsDaily.refund(user, 1, now);
        tripsHourly.refund(GLOBAL, 1, now);
    }

    /**
     * Counts one voice note of {@code bytes} for the user and takes one of the
     * few transcription slots; close the returned permit when done. 429 when a
     * limit is reached or every slot is busy (nothing is counted then).
     */
    public VoicePermit startVoiceNote(long userId, long bytes) {

        long now = clock.millis();
        String user = Long.toString(userId);

        if (!voiceNotesHourly.tryConsume(user, 1, voiceNotesPerUserPerHour, now)) {
            throw tooMany("You have sent a lot of voice notes in the last hour. Type your message instead");
        }

        if (!voiceBytesHourly.tryConsume(user, bytes, voiceBytesPerUserPerHour, now)) {
            voiceNotesHourly.refund(user, 1, now);
            throw tooMany("You have sent a lot of audio in the last hour. Type your message instead");
        }

        if (!voiceSlots.tryAcquire()) {
            voiceNotesHourly.refund(user, 1, now);
            voiceBytesHourly.refund(user, bytes, now);
            throw tooMany("Voice transcription is busy. Try again in a moment");
        }

        return new VoicePermit(voiceSlots);
    }

    private static ApiException tooMany(String message) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, message);
    }

    /** One voice transcription slot; closing it twice is harmless. */
    public static final class VoicePermit implements AutoCloseable {

        private final Semaphore slots;
        private final AtomicBoolean closed = new AtomicBoolean();

        private VoicePermit(Semaphore slots) {
            this.slots = slots;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                slots.release();
            }
        }
    }

    /** Usage per key in fixed windows of one length. */
    private static final class Window {

        private record Usage(long windowStart, long used) {
        }

        private final long lengthMs;
        private final ConcurrentHashMap<String, Usage> usage = new ConcurrentHashMap<>();

        private Window(Duration length) {
            this.lengthMs = length.toMillis();
        }

        boolean tryConsume(String key, long amount, long limit, long now) {

            evictIfLarge(now);

            long windowStart = now - Math.floorMod(now, lengthMs);
            AtomicBoolean allowed = new AtomicBoolean();

            usage.compute(key, (ignored, current) -> {
                long used = current == null || current.windowStart() != windowStart ? 0 : current.used();
                if (used + amount > limit) {
                    return current;
                }
                allowed.set(true);
                return new Usage(windowStart, used + amount);
            });

            return allowed.get();
        }

        void refund(String key, long amount, long now) {

            long windowStart = now - Math.floorMod(now, lengthMs);

            usage.computeIfPresent(key, (ignored, current) -> current.windowStart() == windowStart
                    ? new Usage(windowStart, Math.max(0, current.used() - amount))
                    : current);
        }

        private void evictIfLarge(long now) {
            if (usage.size() > EVICT_ABOVE) {
                usage.values().removeIf(entry -> now - entry.windowStart() >= lengthMs);
            }
        }
    }
}
