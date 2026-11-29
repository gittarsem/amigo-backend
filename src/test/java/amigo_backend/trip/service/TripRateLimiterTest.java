package amigo_backend.trip.service;

import amigo_backend.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class TripRateLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T10:00:00Z"));

    @Test
    void newTripsAreLimitedPerUserPerHour() {

        TripRateLimiter limiter = limiter(2, 10, 100, 10, 1_000, 2);

        limiter.checkTripCreation(7);
        limiter.checkTripCreation(7);
        assertTooMany(() -> limiter.checkTripCreation(7));

        // Other users are not affected, and the next hour starts afresh.
        assertThatCode(() -> limiter.checkTripCreation(8)).doesNotThrowAnyException();
        clock.advance(Duration.ofHours(1));
        assertThatCode(() -> limiter.checkTripCreation(7)).doesNotThrowAnyException();
    }

    @Test
    void newTripsAreLimitedPerUserPerDay() {

        TripRateLimiter limiter = limiter(10, 2, 100, 10, 1_000, 2);

        limiter.checkTripCreation(7);
        clock.advance(Duration.ofHours(1));
        limiter.checkTripCreation(7);
        clock.advance(Duration.ofHours(1));

        assertTooMany(() -> limiter.checkTripCreation(7));
    }

    @Test
    void allUsersShareAnHourlyBudgetAndARefusalCountsNothing() {

        TripRateLimiter limiter = limiter(1, 10, 2, 10, 1_000, 2);

        limiter.checkTripCreation(1);
        limiter.checkTripCreation(2);
        assertTooMany(() -> limiter.checkTripCreation(3));

        // User 3 was refused by the global budget, so their own allowance is untouched.
        limiter.refundTripCreation(1);
        assertThatCode(() -> limiter.checkTripCreation(3)).doesNotThrowAnyException();
    }

    @Test
    void voiceNotesAreLimitedByCountAndBytes() {

        TripRateLimiter limiter = limiter(10, 10, 100, 2, 1_000, 5);

        limiter.startVoiceNote(7, 400).close();
        limiter.startVoiceNote(7, 400).close();
        assertTooMany(() -> limiter.startVoiceNote(7, 1));

        TripRateLimiter bytes = limiter(10, 10, 100, 10, 1_000, 5);
        bytes.startVoiceNote(8, 900).close();
        assertTooMany(() -> bytes.startVoiceNote(8, 200));
        assertThatCode(() -> bytes.startVoiceNote(8, 100).close()).doesNotThrowAnyException();
    }

    @Test
    void onlyAFewVoiceNotesAreProcessedAtOnce() {

        TripRateLimiter limiter = limiter(10, 10, 100, 10, 1_000, 1);

        TripRateLimiter.VoicePermit first = limiter.startVoiceNote(7, 10);
        assertTooMany(() -> limiter.startVoiceNote(8, 10));

        first.close();
        first.close(); // closing twice does not free a second slot

        TripRateLimiter.VoicePermit second = limiter.startVoiceNote(8, 10);
        assertTooMany(() -> limiter.startVoiceNote(9, 10));
        second.close();
    }

    private TripRateLimiter limiter(
            long perUserPerHour,
            long perUserPerDay,
            long perHour,
            long voiceNotesPerHour,
            long voiceBytesPerHour,
            int voiceConcurrent
    ) {
        return new TripRateLimiter(clock, perUserPerHour, perUserPerDay, perHour, voiceNotesPerHour,
                voiceBytesPerHour, voiceConcurrent);
    }

    private static void assertTooMany(Runnable action) {
        ApiException error = catchThrowableOfType(ApiException.class, action::run);
        assertThat(error).isNotNull();
        assertThat(error.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
