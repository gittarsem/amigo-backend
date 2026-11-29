package amigo_backend.trip.service;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.User;
import amigo_backend.repository.UserRepository;
import amigo_backend.trip.client.MlTripClient;
import amigo_backend.trip.client.TripEventStream;
import amigo_backend.trip.client.TripPlannerException;
import amigo_backend.trip.service.TripStreamService.SseEventParser;
import amigo_backend.trip.service.TripStreamService.SseEventParser.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripStreamServiceTest {

    private static final String TRIP_ID = "21aa3e2ba229";

    @Mock
    private MlTripClient mlTripClient;

    @Mock
    private UserRepository userRepository;

    private final List<TripStreamService> services = new ArrayList<>();

    @AfterEach
    void tearDown() {
        services.forEach(TripStreamService::destroy);
    }

    // ---- parser ----------------------------------------------------------------------------------

    @Test
    void parserReturnsWholeEvents() throws IOException {

        SseEventParser parser = new SseEventParser();

        assertThat(parser.accept("id: 7")).isNull();
        assertThat(parser.accept("event: tool")).isNull();
        assertThat(parser.accept("data: {\"name\": \"update_preferences\"}")).isNull();
        Message message = parser.accept("");

        assertThat(message).isEqualTo(new Message("7", "tool", List.of("{\"name\": \"update_preferences\"}"), null));
        assertThat(parser.accept("")).as("a stray blank line is not an event").isNull();
    }

    @Test
    void parserKeepsMultiLineDataAndCommentsAndDropsOtherFields() throws IOException {

        SseEventParser parser = new SseEventParser();

        assertThat(parser.accept(": keepalive")).isEqualTo(new Message(null, null, List.of(), "keepalive"));
        parser.accept("retry: 1000");
        parser.accept("data:first");
        parser.accept("data:  second");
        parser.accept("unknown: field");

        assertThat(parser.accept("")).isEqualTo(new Message(null, null, List.of("first", " second"), null));
    }

    @Test
    void parserRefusesOversizedEvents() throws IOException {

        SseEventParser parser = new SseEventParser();
        parser.accept("data: " + "x".repeat(SseEventParser.MAX_EVENT_CHARS / 2));

        assertThat(catchThrowableOfType(IOException.class,
                () -> parser.accept("data: " + "x".repeat(SseEventParser.MAX_EVENT_CHARS / 2 + 1)))).isNotNull();
    }

    @Test
    void parserIgnoresIdsWithNullCharacters() throws IOException {

        SseEventParser parser = new SseEventParser();
        parser.accept("id: 1\0");
        parser.accept("data: x");

        assertThat(parser.accept("").id()).isNull();
    }

    // ---- opening streams -------------------------------------------------------------------------

    @Test
    void eachUserHasALimitedNumberOfOpenStreams() {

        TripStreamService service = service(Duration.ofMinutes(1), 2, 10);
        signedIn("riya@example.com", 7L);
        signedIn("arjun@example.com", 8L);
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenAnswer(invocation -> new TripEventStream(new BlockingInputStream()));

        service.open("riya@example.com", "trip1", null, null, null);
        service.open("riya@example.com", "trip2", null, null, null);

        ApiException third = catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", "trip3", null, null, null));

        assertThat(third.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        service.open("arjun@example.com", "trip1", null, null, null);
        assertThat(service.openStreams()).isEqualTo(3);

        service.destroy();
        assertThat(service.openStreams()).isZero();
    }

    @Test
    void aReconnectToTheSameTripReplacesTheOldestStreamInsteadOfFailing() {

        TripStreamService service = service(Duration.ofMinutes(1), 1, 10);
        signedIn("riya@example.com", 7L);
        BlockingInputStream first = new BlockingInputStream();
        BlockingInputStream second = new BlockingInputStream();
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenReturn(new TripEventStream(first), new TripEventStream(second));

        service.open("riya@example.com", TRIP_ID, null, null, null);
        // e.g. the screen was reloaded before the old connection was noticed as closed
        service.open("riya@example.com", TRIP_ID, null, null, null);

        assertThat(first.closed).isTrue();
        assertThat(second.closed).isFalse();
        assertThat(service.openStreams()).isEqualTo(1);

        ApiException otherTrip = catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", "anothertrip", null, null, null));
        assertThat(otherTrip.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void aMemberWhoIsRemovedStopsReceivingTheTripsEvents() {

        TripStreamService service = service(Duration.ofMinutes(1), 2, 10);
        signedIn("sam@example.com", 9L);
        BlockingInputStream rest = new BlockingInputStream();
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenReturn(new TripEventStream(new SequenceInputStream(
                        new ByteArrayInputStream("id: 3\nevent: trip_updated\ndata: {\"version\": 4, \"by\": 7}\n\n"
                                .getBytes(StandardCharsets.UTF_8)),
                        rest)));
        when(mlTripClient.getMessages(TRIP_ID, 9L, Integer.MAX_VALUE))
                .thenThrow(new TripPlannerException(HttpStatus.FORBIDDEN, "ML_HTTP_403",
                        "You are not a member of this trip"));

        service.open("sam@example.com", TRIP_ID, null, null, null);

        await().atMost(Duration.ofSeconds(5)).until(() -> service.openStreams() == 0);
        assertThat(rest.closed).isTrue();
    }

    @Test
    void aMemberWhoIsStillInTheTripKeepsTheStream() throws InterruptedException {

        TripStreamService service = service(Duration.ofMinutes(1), 2, 10);
        signedIn("riya@example.com", 7L);
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenReturn(new TripEventStream(new SequenceInputStream(
                        new ByteArrayInputStream("event: trip_updated\ndata: {\"version\": 4}\n\n"
                                .getBytes(StandardCharsets.UTF_8)),
                        new BlockingInputStream())));
        when(mlTripClient.getMessages(TRIP_ID, 7L, Integer.MAX_VALUE))
                .thenReturn(JsonMapper.shared().readTree("{\"messages\": []}"));

        service.open("riya@example.com", TRIP_ID, null, null, null);

        verify(mlTripClient, timeout(5_000)).getMessages(TRIP_ID, 7L, Integer.MAX_VALUE);
        Thread.sleep(200);
        assertThat(service.openStreams()).isEqualTo(1);
    }

    @Test
    void streamsCanBeClosedPerUserOrPerTrip() {

        TripStreamService service = service(Duration.ofMinutes(1), 3, 10);
        signedIn("riya@example.com", 7L);
        signedIn("arjun@example.com", 8L);
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenAnswer(invocation -> new TripEventStream(new BlockingInputStream()));

        service.open("riya@example.com", "trip1", null, null, null);
        service.open("riya@example.com", "trip2", null, null, null);
        service.open("arjun@example.com", "trip1", null, null, null);

        service.closeStreams("riya@example.com", "trip1");
        assertThat(service.openStreams()).isEqualTo(2);

        service.closeStreams("riya@example.com");
        assertThat(service.openStreams()).isEqualTo(1);
    }

    @Test
    void theTotalNumberOfStreamsIsCapped() {

        TripStreamService service = service(Duration.ofMinutes(1), 5, 1);
        signedIn("riya@example.com", 7L);
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenAnswer(invocation -> new TripEventStream(new BlockingInputStream()));

        service.open("riya@example.com", TRIP_ID, null, null, null);

        ApiException second = catchThrowableOfType(ApiException.class,
                () -> service.open("arjun@example.com", TRIP_ID, null, null, null));

        assertThat(second.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void aQuietUpstreamIsClosed() {

        TripStreamService service = service(Duration.ofMillis(300), 3, 10);
        signedIn("riya@example.com", 7L);
        BlockingInputStream upstream = new BlockingInputStream();
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenReturn(new TripEventStream(upstream));

        service.open("riya@example.com", TRIP_ID, null, null, null);
        assertThat(service.openStreams()).isEqualTo(1);

        await().atMost(Duration.ofSeconds(5)).until(() -> service.openStreams() == 0);
        assertThat(upstream.closed).isTrue();
    }

    @Test
    void plannerErrorsAreThrownBeforeStreamingAndFreeTheSlot() {

        TripStreamService service = service(Duration.ofMinutes(1), 1, 10);
        signedIn("riya@example.com", 7L);
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenThrow(new TripPlannerException(HttpStatus.FORBIDDEN, "ML_HTTP_403",
                        "You are not a member of this trip"));

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", TRIP_ID, null, null, null));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(service.openStreams()).isZero();

        // The slot was released: the same user can try again.
        ApiException again = catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", TRIP_ID, null, null, null));
        assertThat(again.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void aStreamThatCannotStartDuringShutdownFreesItsSlotOnce() {

        TripStreamService service = service(Duration.ofMinutes(1), 3, 10);
        signedIn("riya@example.com", 7L);
        BlockingInputStream upstream = new BlockingInputStream();
        // The service shuts down after the ML stream opened but before the relay thread starts.
        when(mlTripClient.openStream(anyString(), anyLong(), anyInt(), isNull(), isNull()))
                .thenAnswer(invocation -> {
                    service.destroy();
                    return new TripEventStream(upstream);
                });

        assertThat(catchThrowableOfType(RuntimeException.class,
                () -> service.open("riya@example.com", TRIP_ID, null, null, null))).isNotNull();

        assertThat(service.openStreams()).isZero();
        assertThat(upstream.closed).isTrue();
    }

    @Test
    void anUnknownUserIsNotFound() {

        TripStreamService service = service(Duration.ofMinutes(1), 1, 10);
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.open("ghost@example.com", TRIP_ID, null, null, null));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        verifyNoInteractions(mlTripClient);
        assertThat(service.openStreams()).isZero();
    }

    @Test
    void malformedParametersAreRejectedWithoutOpeningAnything() {

        TripStreamService service = service(Duration.ofMinutes(1), 1, 10);

        assertThat(catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", "../x", null, null, null)).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", TRIP_ID, null, "job/../1", null)).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", TRIP_ID, null, null, "abc")).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(catchThrowableOfType(ApiException.class,
                () -> service.open("riya@example.com", TRIP_ID, -1, null, null)).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        verifyNoInteractions(mlTripClient, userRepository);
        assertThat(service.openStreams()).isZero();
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private TripStreamService service(Duration idleTimeout, int maxPerUser, int maxTotal) {
        TripStreamService service = new TripStreamService(mlTripClient, userRepository, Duration.ofMinutes(5),
                Duration.ofMinutes(2), idleTimeout, Duration.ofSeconds(2), maxPerUser, maxTotal);
        services.add(service);
        return service;
    }

    private void signedIn(String email, long id) {
        lenient().when(userRepository.findByEmail(email))
                .thenReturn(Optional.of(User.builder().id(id).email(email).build()));
    }

    /** An upstream that never sends anything until it is closed or its reader is interrupted. */
    private static final class BlockingInputStream extends InputStream {

        private final CountDownLatch closedLatch = new CountDownLatch(1);
        private volatile boolean closed;

        @Override
        public int read() throws IOException {
            try {
                closedLatch.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("interrupted");
            }
            throw new IOException("closed");
        }

        @Override
        public void close() {
            closed = true;
            closedLatch.countDown();
        }
    }
}
