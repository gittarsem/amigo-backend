package amigo_backend.trip.service;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.User;
import amigo_backend.repository.UserRepository;
import amigo_backend.trip.client.MlTripClient;
import amigo_backend.trip.client.TripEventStream;
import amigo_backend.trip.client.TripPlannerException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Relays the trip planner's progress stream (API reference 7.7) to the app as
 * server-sent events, event by event: {@code id}, {@code event} and
 * {@code data} are passed on unchanged, so the app can resume with
 * {@code Last-Event-ID}. Keepalive comments are passed on too.
 *
 * <p>Each open stream holds one connection to the ML service, and the ML
 * service spends one worker thread on it, so streams are kept few and short:
 * <ul>
 *     <li>capped per user and in total; when a user is at their cap, a new
 *     stream for a trip replaces their oldest stream for that same trip
 *     (a reload or reconnect of the same screen);</li>
 *     <li>ended after {@code ml.trips.stream.max-duration} when following a
 *     job ({@code untilJob}), or {@code ml.trips.stream.open-ended-max-duration}
 *     otherwise; the app reconnects with {@code Last-Event-ID} and loses nothing;</li>
 *     <li>closed when the ML side goes quiet for {@code ml.trips.stream.idle-timeout}
 *     (it sends a keepalive every 15 s), and pinged every few seconds so a closed
 *     app connection is noticed within seconds, not at the next ML event.</li>
 * </ul>
 *
 * <p>Membership is checked when the stream opens, and again (as the user)
 * whenever the trip changes, so a member who is removed or leaves stops
 * receiving the trip's events.
 *
 * <p>The user lookup runs on the stream's own thread, never on the request
 * thread: with open-in-view, a query on the request thread would keep its
 * database connection for as long as the stream stays open.
 */
@Slf4j
@Service
public class TripStreamService implements DisposableBean {

    private static final MediaType UTF8_TEXT = new MediaType("text", "plain", StandardCharsets.UTF_8);
    private static final Duration OPEN_MARGIN = Duration.ofSeconds(5);
    private static final Duration PING_EVERY = Duration.ofSeconds(5);
    private static final String TRIP_UPDATED = "trip_updated";

    private final MlTripClient mlTripClient;
    private final UserRepository userRepository;
    private final Duration maxDuration;
    private final Duration openEndedMaxDuration;
    private final Duration idleTimeout;
    private final Duration openTimeout;
    private final int maxPerUser;
    private final int maxTotal;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService watchdog;
    private final Set<Relay> relays = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Integer> openPerUser = new ConcurrentHashMap<>();
    private final AtomicInteger openTotal = new AtomicInteger();

    public TripStreamService(
            MlTripClient mlTripClient,
            UserRepository userRepository,
            @Value("${ml.trips.stream.max-duration:5m}") Duration maxDuration,
            @Value("${ml.trips.stream.open-ended-max-duration:2m}") Duration openEndedMaxDuration,
            @Value("${ml.trips.stream.idle-timeout:45s}") Duration idleTimeout,
            @Value("${ml.trips.timeout:10s}") Duration requestTimeout,
            @Value("${ml.trips.stream.max-per-user:2}") int maxPerUser,
            @Value("${ml.trips.stream.max-total:20}") int maxTotal
    ) {
        this.mlTripClient = mlTripClient;
        this.userRepository = userRepository;
        this.maxDuration = maxDuration;
        this.openEndedMaxDuration = openEndedMaxDuration;
        this.idleTimeout = idleTimeout;
        this.openTimeout = requestTimeout.plus(OPEN_MARGIN);
        this.maxPerUser = Math.max(1, maxPerUser);
        this.maxTotal = Math.max(1, maxTotal);

        this.watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "trip-stream-watchdog");
            thread.setDaemon(true);
            return thread;
        });

        long checkEveryMs = Math.max(100, Math.min(1_000, idleTimeout.toMillis() / 3));
        this.watchdog.scheduleWithFixedDelay(this::checkRelays, checkEveryMs, checkEveryMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Opens the stream for the signed-in user. Errors that the ML service
     * reports before streaming (not a member, unknown trip, unavailable) are
     * thrown here, so they reach the app as normal HTTP errors.
     *
     * @param principal   the authenticated user's email
     * @param after       only events with a greater id
     * @param untilJob    close the stream after this job's {@code done}
     * @param lastEventId the {@code Last-Event-ID} header, when reconnecting
     */
    public SseEmitter open(String principal, String tripId, Integer after, String untilJob, String lastEventId) {

        TripInputRules.requireId(tripId, "trip id");
        String job = TripInputRules.optionalId(untilJob, "untilJob");
        Long resumeAfter = parseLastEventId(lastEventId);

        if (after != null && after < 0) {
            throw ApiException.badRequest("after must be 0 or more");
        }

        int afterId = after == null ? 0 : after;

        acquireOrReplace(principal, tripId);

        Opened opened = null;
        Relay relay = null;

        try {
            opened = openUpstream(principal, tripId, afterId, job, resumeAfter);

            Duration lifetime = job != null ? maxDuration : openEndedMaxDuration;
            SseEmitter emitter = new SseEmitter(lifetime.toMillis());

            // From here on the relay owns the permit and the upstream, and frees them exactly once.
            relay = new Relay(principal, opened.userId(), tripId, opened.stream(), emitter);

            Relay owner = relay;
            emitter.onTimeout(() -> {
                owner.stop();
                // Complete here, on the container thread, so Spring never turns the timeout into an error.
                completeQuietly(emitter);
            });
            emitter.onError(error -> owner.stop());
            emitter.onCompletion(owner::stop);

            relays.add(relay);
            relay.start();

            return emitter;

        } catch (RuntimeException exception) {
            if (relay != null) {
                relay.stop();
            } else {
                if (opened != null) {
                    opened.stream().close();
                }
                release(principal);
            }
            throw exception;
        }
    }

    /** Ends every open stream of this user (e.g. after they erased their trip data). */
    public void closeStreams(String principal) {
        relays.stream()
                .filter(relay -> relay.principal.equals(principal))
                .forEach(Relay::stop);
    }

    /** Ends this user's open streams for one trip (e.g. after they left it). */
    public void closeStreams(String principal, String tripId) {
        relays.stream()
                .filter(relay -> relay.principal.equals(principal) && relay.tripId.equals(tripId))
                .forEach(Relay::stop);
    }

    /** Number of open streams; for monitoring and tests. */
    public int openStreams() {
        return openTotal.get();
    }

    @Override
    public void destroy() {
        relays.forEach(Relay::stop);
        watchdog.shutdownNow();
        executor.shutdownNow();
    }

    private record Opened(long userId, TripEventStream stream) {
    }

    private Opened openUpstream(String principal, String tripId, int after, String untilJob, Long lastEventId) {

        AtomicBoolean abandoned = new AtomicBoolean();

        CompletableFuture<Opened> opening = CompletableFuture.supplyAsync(() -> {
            long userId = userId(principal);
            return new Opened(userId, mlTripClient.openStream(tripId, userId, after, untilJob, lastEventId));
        }, executor);

        // If we stop waiting, whatever opens late is closed straight away.
        opening.whenComplete((opened, error) -> {
            if (opened != null && abandoned.get()) {
                opened.stream().close();
            }
        });

        try {
            return opening.get(openTimeout.toMillis(), TimeUnit.MILLISECONDS);

        } catch (TimeoutException exception) {
            abandon(opening, abandoned);
            throw new TripPlannerException(HttpStatus.GATEWAY_TIMEOUT, "ML_TIMEOUT",
                    "The trip planner did not answer in time. Try again");

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            abandon(opening, abandoned);
            throw new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, "ML_INTERRUPTED",
                    "The trip planner is not available right now");

        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, "ML_UNAVAILABLE",
                    "The trip planner is not available right now");
        }
    }

    private static void abandon(CompletableFuture<Opened> opening, AtomicBoolean abandoned) {

        abandoned.set(true);

        // It may have completed between the timeout and the flag being set.
        if (opening.isDone() && !opening.isCompletedExceptionally() && !opening.isCancelled()) {
            Opened opened = opening.getNow(null);
            if (opened != null) {
                opened.stream().close();
            }
        }
    }

    private long userId(String principal) {
        return userRepository.findByEmail(principal)
                .map(User::getId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static Long parseLastEventId(String header) {

        if (header == null || header.isBlank()) {
            return null;
        }

        String value = header.strip();

        if (!value.matches("^[0-9]{1,18}$")) {
            throw ApiException.badRequest("Invalid Last-Event-ID");
        }

        return Long.parseLong(value);
    }

    /**
     * Takes a stream slot. At the per-user cap, the user's oldest stream for
     * the same trip makes room (it is most likely a screen that was reloaded
     * or a connection that died); otherwise 429.
     */
    private void acquireOrReplace(String principal, String tripId) {

        if (acquire(principal)) {
            return;
        }

        relays.stream()
                .filter(relay -> relay.principal.equals(principal) && relay.tripId.equals(tripId))
                .min(Comparator.comparingLong(relay -> relay.openedAt))
                .ifPresent(Relay::stop);

        if (!acquire(principal)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many open trip streams. Close another trip screen and try again");
        }
    }

    private boolean acquire(String principal) {

        if (openTotal.incrementAndGet() > maxTotal) {
            openTotal.decrementAndGet();
            return false;
        }

        AtomicBoolean admitted = new AtomicBoolean();

        openPerUser.compute(principal, (key, open) -> {
            int count = open == null ? 0 : open;
            if (count >= maxPerUser) {
                return open;
            }
            admitted.set(true);
            return count + 1;
        });

        if (!admitted.get()) {
            openTotal.decrementAndGet();
        }

        return admitted.get();
    }

    private void release(String principal) {
        openTotal.decrementAndGet();
        openPerUser.computeIfPresent(principal, (key, open) -> open <= 1 ? null : open - 1);
    }

    /** Runs on the watchdog thread: never blocks, hands pings to virtual threads. */
    private void checkRelays() {

        long now = System.nanoTime();

        for (Relay relay : relays) {

            if (now - relay.lastUpstreamActivity > idleTimeout.toNanos()) {
                log.debug("Closing idle trip stream tripId={}", relay.tripId);
                relay.stop();
                continue;
            }

            if (now - relay.lastWrite > PING_EVERY.toNanos()) {
                relay.pingAsync();
            }
        }
    }

    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // Already completed or the app has gone.
        }
    }

    /** One app connection and its ML connection. */
    private final class Relay {

        private final String principal;
        private final long userId;
        private final String tripId;
        private final TripEventStream upstream;
        private final SseEmitter emitter;
        private final long openedAt = System.nanoTime();
        private final AtomicBoolean stopped = new AtomicBoolean();
        private final AtomicBoolean released = new AtomicBoolean();
        private final AtomicBoolean pinging = new AtomicBoolean();
        private final AtomicBoolean checkingMembership = new AtomicBoolean();
        private volatile long lastUpstreamActivity = openedAt;
        private volatile long lastWrite = openedAt;
        private volatile Future<?> task;

        private Relay(String principal, long userId, String tripId, TripEventStream upstream, SseEmitter emitter) {
            this.principal = principal;
            this.userId = userId;
            this.tripId = tripId;
            this.upstream = upstream;
            this.emitter = emitter;
        }

        /** @throws java.util.concurrent.RejectedExecutionException after shutdown; the caller then stops the relay */
        private void start() {
            task = executor.submit(this::run);
        }

        private void run() {

            SseEventParser parser = new SseEventParser();

            try {
                send(SseEmitter.event().comment("connected"));

                String line;

                while (!stopped.get() && (line = upstream.readLine()) != null) {

                    lastUpstreamActivity = System.nanoTime();
                    SseEventParser.Message message = parser.accept(line);

                    if (message == null) {
                        continue;
                    }

                    send(toSseEvent(message));

                    // A removal or a leave always changes the trip: check we may still see it.
                    if (TRIP_UPDATED.equals(message.event())) {
                        recheckMembershipAsync();
                    }
                }

            } catch (IOException | IllegalStateException exception) {
                // The app went away, the ML stream dropped, or we stopped it.
                if (!stopped.get()) {
                    log.debug("Trip stream ended tripId={} reason={}", tripId, exception.getMessage());
                }
            } catch (RuntimeException exception) {
                log.warn("Trip stream failed tripId={}", tripId, exception);
            } finally {
                finish();
            }
        }

        private void send(SseEmitter.SseEventBuilder event) throws IOException {
            emitter.send(event);
            lastWrite = System.nanoTime();
        }

        /** A comment the app ignores; a failed write is how a closed app connection shows up. */
        private void pingAsync() {

            if (stopped.get() || !pinging.compareAndSet(false, true)) {
                return;
            }

            try {
                executor.execute(() -> {
                    try {
                        send(SseEmitter.event().comment("ping"));
                    } catch (IOException | IllegalStateException exception) {
                        stop();
                    } finally {
                        pinging.set(false);
                    }
                });
            } catch (RuntimeException rejected) {
                pinging.set(false);
            }
        }

        private void recheckMembershipAsync() {

            if (stopped.get() || !checkingMembership.compareAndSet(false, true)) {
                return;
            }

            try {
                executor.execute(() -> {
                    try {
                        // Cheap and membership-checked: no messages have a sequence number this high.
                        mlTripClient.getMessages(tripId, userId, Integer.MAX_VALUE);
                    } catch (TripPlannerException exception) {
                        int status = exception.getStatus().value();
                        if (status == 403 || status == 404) {
                            log.debug("Closing trip stream: no longer a member tripId={}", tripId);
                            stop();
                        }
                    } catch (RuntimeException exception) {
                        log.debug("Could not re-check trip membership tripId={}", tripId, exception);
                    } finally {
                        checkingMembership.set(false);
                    }
                });
            } catch (RuntimeException rejected) {
                checkingMembership.set(false);
            }
        }

        /** Stops relaying: closes the ML connection and ends the app's stream. Safe to call more than once. */
        private void stop() {

            if (!stopped.compareAndSet(false, true)) {
                return;
            }

            upstream.close();

            Future<?> running = task;
            if (running != null) {
                running.cancel(true);
            }

            finish();
        }

        private void finish() {

            if (!released.compareAndSet(false, true)) {
                return;
            }

            stopped.set(true);
            upstream.close();
            relays.remove(this);
            release(principal);
            completeQuietly(emitter);
        }
    }

    private static SseEmitter.SseEventBuilder toSseEvent(SseEventParser.Message message) {

        SseEmitter.SseEventBuilder event = SseEmitter.event();

        if (message.comment() != null) {
            return event.comment(message.comment());
        }

        if (message.id() != null) {
            event.id(message.id());
        }

        if (message.event() != null) {
            event.name(message.event());
        }

        for (String data : message.data()) {
            event.data(data, UTF8_TEXT);
        }

        return event;
    }

    /**
     * Minimal server-sent-events parser (WHATWG HTML, "event stream
     * interpretation"): collects {@code id}, {@code event} and {@code data}
     * fields until a blank line, and reports comments. Other fields
     * ({@code retry}, unknown) are dropped. One event may hold at most
     * {@link #MAX_EVENT_CHARS} characters of data (the ML sends one JSON line).
     */
    static final class SseEventParser {

        static final int MAX_DATA_LINES = 64;
        static final int MAX_EVENT_CHARS = 256 * 1024;

        record Message(String id, String event, List<String> data, String comment) {
        }

        private String id;
        private String event;
        private final List<String> data = new ArrayList<>();
        private int dataChars;

        /** A finished event or comment, or null while an event is still being read. */
        Message accept(String line) throws IOException {

            if (line.isEmpty()) {

                if (id == null && event == null && data.isEmpty()) {
                    return null;
                }

                Message message = new Message(id, event, List.copyOf(data), null);
                id = null;
                event = null;
                data.clear();
                dataChars = 0;

                return message;
            }

            if (line.charAt(0) == ':') {
                return new Message(null, null, List.of(), line.substring(1).strip());
            }

            int colon = line.indexOf(':');
            String field = colon < 0 ? line : line.substring(0, colon);
            String value = colon < 0 ? "" : line.substring(colon + 1);

            if (value.startsWith(" ")) {
                value = value.substring(1);
            }

            switch (field) {
                case "id" -> {
                    if (value.indexOf('\0') < 0) {
                        id = value;
                    }
                }
                case "event" -> event = value;
                case "data" -> {
                    dataChars += value.length();
                    if (data.size() >= MAX_DATA_LINES || dataChars > MAX_EVENT_CHARS) {
                        throw new IOException("Trip planner event is too large");
                    }
                    data.add(value);
                }
                default -> {
                    // "retry" and unknown fields are not passed on.
                }
            }

            return null;
        }
    }
}
