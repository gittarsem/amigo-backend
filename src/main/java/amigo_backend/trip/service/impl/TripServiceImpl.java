package amigo_backend.trip.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.Event;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.repository.ConnectionRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.EventService;
import amigo_backend.trip.client.MlTripClient;
import amigo_backend.trip.dto.AddTripItemRequestDTO;
import amigo_backend.trip.dto.AddTripMemberRequestDTO;
import amigo_backend.trip.dto.CreateTripRequestDTO;
import amigo_backend.trip.dto.OpenTripDecisionRequestDTO;
import amigo_backend.trip.dto.SendTripMessageRequestDTO;
import amigo_backend.trip.dto.TripMemberRequestDTO;
import amigo_backend.trip.dto.TripPreferencesDTO;
import amigo_backend.trip.dto.UndoTripRequestDTO;
import amigo_backend.trip.dto.UpdateTripItemRequestDTO;
import amigo_backend.trip.dto.UpdateTripOriginRequestDTO;
import amigo_backend.trip.dto.VoteTripDecisionRequestDTO;
import amigo_backend.trip.dto.VoteTripItemRequestDTO;
import amigo_backend.trip.service.TripInputRules;
import amigo_backend.trip.service.TripLinkRewriter;
import amigo_backend.trip.service.TripRateLimiter;
import amigo_backend.trip.service.TripService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Spring's side of the trip planner contract: it authenticates the user,
 * decides who may be added to a trip, validates what it forwards, and passes
 * the signed-in user's id on every call so the ML service can check trip
 * membership. User ids never come from the request body.
 */
@Slf4j
@Service
public class TripServiceImpl implements TripService {

    /** The ML service's limit (API reference 7.6). */
    static final long MAX_AUDIO_BYTES = 10L * 1024 * 1024;

    /** Audio types the ML service accepts, with the file extension its speech model expects. */
    private static final Map<String, String> AUDIO_EXTENSIONS = Map.ofEntries(
            Map.entry("audio/webm", "webm"),
            Map.entry("video/webm", "webm"),
            Map.entry("audio/ogg", "ogg"),
            Map.entry("audio/mpeg", "mp3"),
            Map.entry("audio/mp4", "mp4"),
            Map.entry("audio/m4a", "m4a"),
            Map.entry("audio/x-m4a", "m4a"),
            Map.entry("audio/wav", "wav"),
            Map.entry("audio/x-wav", "wav"),
            Map.entry("audio/wave", "wav"),
            Map.entry("audio/flac", "flac")
    );

    private static final String MISSING_ORIGIN_CITY =
            "Tell us which city you are travelling from (originCity), or add a city to your profile";

    /** Preferences a group decision may set back to "automatic" (null). */
    private static final Map<String, String> RESETTABLE_PREFERENCES = Map.of(
            "hotelMinStars", "hotel_min_stars",
            "rooms", "rooms"
    );

    private final MlTripClient mlTripClient;
    private final TripLinkRewriter linkRewriter;
    private final TripRateLimiter rateLimiter;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final ConnectionRepository connectionRepository;
    private final EventService eventService;
    private final int maxMembers;

    public TripServiceImpl(
            MlTripClient mlTripClient,
            TripLinkRewriter linkRewriter,
            TripRateLimiter rateLimiter,
            UserRepository userRepository,
            UserProfileRepository userProfileRepository,
            ConnectionRepository connectionRepository,
            EventService eventService,
            @Value("${ml.trips.max-members:10}") int maxMembers
    ) {
        this.mlTripClient = mlTripClient;
        this.linkRewriter = linkRewriter;
        this.rateLimiter = rateLimiter;
        this.userRepository = userRepository;
        this.userProfileRepository = userProfileRepository;
        this.connectionRepository = connectionRepository;
        this.eventService = eventService;
        this.maxMembers = Math.max(1, maxMembers);
    }

    // ---- trips -----------------------------------------------------------------------------------

    @Override
    public JsonNode createTrip(String email, CreateTripRequestDTO request) {

        User viewer = currentUser(email);

        // Only approved, upcoming events: the same events users can look for buddies at.
        Event event = eventService.getRecommendableEvent(request.eventId());

        String originCity = originCityOf(viewer, request.originCity());
        List<Map<String, Object>> members = newMembers(viewer, request.members());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event_id", event.getId());
        body.put("user_id", viewer.getId());
        body.put("origin_city", originCity);
        body.put("first_name", TripInputRules.safeFirstName(viewer.getFirstName()));

        if (!members.isEmpty()) {
            body.put("members", members);
        }

        Map<String, Object> prefs = preferences(request.prefs());

        if (!prefs.isEmpty()) {
            body.put("prefs", prefs);
        }

        // Every new trip queues an LLM draft on the ML service, which does not limit them itself.
        rateLimiter.checkTripCreation(viewer.getId());

        JsonNode response;

        try {
            response = mlTripClient.createTrip(body);
        } catch (RuntimeException exception) {
            rateLimiter.refundTripCreation(viewer.getId());
            throw exception;
        }

        log.info("Trip created tripId={} jobId={} userId={} eventId={} members={}",
                response.path("trip_id").asString(""),
                response.path("job_id").asString(""),
                viewer.getId(),
                event.getId(),
                members.size() + 1);

        return linkRewriter.rewriteTripResponse(response, viewer.getId());
    }

    @Override
    public JsonNode getMyTrips(String email) {
        return mlTripClient.getUserTrips(currentUserId(email));
    }

    @Override
    public JsonNode getTrip(String email, String tripId) {

        TripInputRules.requireId(tripId, "trip id");
        long userId = currentUserId(email);

        return linkRewriter.rewriteTripView(mlTripClient.getTrip(tripId, userId), userId);
    }

    @Override
    public JsonNode getTripVersion(String email, String tripId, int version) {

        TripInputRules.requireId(tripId, "trip id");

        if (version < 0) {
            throw ApiException.badRequest("version must be 0 or more");
        }

        long userId = currentUserId(email);

        return linkRewriter.rewriteVersion(mlTripClient.getTripVersion(tripId, version, userId));
    }

    // ---- chat ------------------------------------------------------------------------------------

    @Override
    public JsonNode sendMessage(String email, String tripId, SendTripMessageRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");

        return mlTripClient.sendMessage(tripId, currentUserId(email), request.text());
    }

    @Override
    public JsonNode getMessages(String email, String tripId, int after) {

        TripInputRules.requireId(tripId, "trip id");

        if (after < 0) {
            throw ApiException.badRequest("after must be 0 or more");
        }

        return mlTripClient.getMessages(tripId, currentUserId(email), after);
    }

    @Override
    public JsonNode transcribeVoice(String email, String tripId, MultipartFile audio) {

        TripInputRules.requireId(tripId, "trip id");

        if (audio == null || audio.isEmpty()) {
            throw ApiException.badRequest("Attach a voice recording as \"audio\"");
        }

        if (audio.getSize() > MAX_AUDIO_BYTES) {
            throw new ApiException(HttpStatus.valueOf(413), "The recording can be at most 10 MB");
        }

        // Browsers send e.g. "audio/webm;codecs=opus"; the ML service matches the bare type.
        MediaType type = audioType(audio.getContentType());
        String extension = AUDIO_EXTENSIONS.get(type.toString());

        long userId = currentUserId(email);

        // Per-user quota, and only a few uploads in memory at once.
        try (TripRateLimiter.VoicePermit ignored = rateLimiter.startVoiceNote(userId, audio.getSize())) {

            byte[] bytes;

            try {
                bytes = audio.getBytes();
            } catch (IOException exception) {
                throw ApiException.badRequest("Could not read the recording");
            }

            // A fixed file name: only its extension matters to the speech model.
            return mlTripClient.transcribe(tripId, userId, bytes, "voice." + extension, type);
        }
    }

    // ---- card actions ----------------------------------------------------------------------------

    @Override
    public JsonNode addItem(String email, String tripId, AddTripItemRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        long userId = currentUserId(email);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", userId);
        body.put("if_version", request.ifVersion());
        body.put("slot", request.slot());
        body.put("place_id", request.placeId());
        putIfSet(body, "day", request.day());
        putIfSet(body, "note", request.note());

        return linkRewriter.rewriteTripResponse(mlTripClient.addItem(tripId, body), userId);
    }

    @Override
    public JsonNode updateItem(String email, String tripId, String itemId, UpdateTripItemRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        TripInputRules.requireId(itemId, "item id");

        if (!request.hasChange()) {
            throw ApiException.badRequest("Send a new slot, day or start time");
        }

        long userId = currentUserId(email);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", userId);
        body.put("if_version", request.ifVersion());
        putIfSet(body, "slot", request.slot());
        putIfSet(body, "day", request.day());
        putIfSet(body, "start", request.start());

        return linkRewriter.rewriteTripResponse(mlTripClient.updateItem(tripId, itemId, body), userId);
    }

    @Override
    public JsonNode removeItem(String email, String tripId, String itemId, int ifVersion) {

        TripInputRules.requireId(tripId, "trip id");
        TripInputRules.requireId(itemId, "item id");

        if (ifVersion < 0) {
            throw ApiException.badRequest("ifVersion must be 0 or more");
        }

        long userId = currentUserId(email);

        return linkRewriter.rewriteTripResponse(mlTripClient.removeItem(tripId, itemId, userId, ifVersion), userId);
    }

    @Override
    public JsonNode undo(String email, String tripId, UndoTripRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        long userId = currentUserId(email);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", userId);
        putIfSet(body, "if_version", request == null ? null : request.ifVersion());

        return linkRewriter.rewriteTripResponse(mlTripClient.undo(tripId, body), userId);
    }

    @Override
    public JsonNode getCosts(String email, String tripId) {

        TripInputRules.requireId(tripId, "trip id");

        return mlTripClient.getCosts(tripId, currentUserId(email));
    }

    @Override
    public JsonNode getTimelineEvents(String email, String tripId) {

        TripInputRules.requireId(tripId, "trip id");

        return mlTripClient.getTimelineEvents(tripId, currentUserId(email));
    }

    // ---- members ---------------------------------------------------------------------------------

    @Override
    public JsonNode addMember(String email, String tripId, AddTripMemberRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        User viewer = currentUser(email);

        if (request.userId().equals(viewer.getId())) {
            throw ApiException.badRequest("You are already a member of this trip");
        }

        User member = userRepository.findById(request.userId())
                .orElseThrow(() -> ApiException.notFound("User not found"));

        requireConnected(viewer, member.getId());

        String originCity = originCityOf(member, request.originCity());

        // Also checks that the viewer is a member of the trip (403 otherwise).
        JsonNode trip = mlTripClient.getTrip(tripId, viewer.getId());

        if (trip.path("members").size() >= maxMembers) {
            throw ApiException.conflict("A trip can have at most " + maxMembers + " members");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", viewer.getId());
        body.put("member", memberPayload(member, originCity));

        JsonNode response = mlTripClient.addMember(tripId, body);

        log.info("Trip member added tripId={} byUserId={} memberId={}", tripId, viewer.getId(), member.getId());

        return linkRewriter.rewriteTripResponse(response, viewer.getId());
    }

    @Override
    public JsonNode updateMyOrigin(String email, String tripId, UpdateTripOriginRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        String originCity = TripInputRules.cityOrNull(request.originCity(), "originCity");

        if (originCity == null) {
            throw ApiException.badRequest("originCity is required");
        }

        long userId = currentUserId(email);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", userId);
        body.put("origin_city", originCity);

        // The ML service only lets members change their own origin, so the member is always the viewer.
        return linkRewriter.rewriteTripResponse(mlTripClient.updateMember(tripId, userId, body), userId);
    }

    @Override
    public JsonNode removeMember(String email, String tripId, long memberId) {

        TripInputRules.requireId(tripId, "trip id");

        if (memberId <= 0) {
            throw ApiException.badRequest("Invalid member id");
        }

        long userId = currentUserId(email);
        JsonNode response = mlTripClient.removeMember(tripId, memberId, userId);

        log.info("Trip member removed tripId={} byUserId={} memberId={}", tripId, userId, memberId);

        return linkRewriter.rewriteTripResponse(response, userId);
    }

    @Override
    public JsonNode leaveTrip(String email, String tripId) {

        TripInputRules.requireId(tripId, "trip id");
        long userId = currentUserId(email);

        JsonNode response = mlTripClient.removeMember(tripId, userId, userId);

        log.info("Trip member left tripId={} userId={}", tripId, userId);

        return linkRewriter.rewriteTripResponse(response, userId);
    }

    // ---- votes and group decisions ---------------------------------------------------------------

    @Override
    public JsonNode voteItem(String email, String tripId, String itemId, VoteTripItemRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        TripInputRules.requireId(itemId, "item id");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", currentUserId(email));
        body.put("value", request.value());

        return mlTripClient.voteItem(tripId, itemId, body);
    }

    @Override
    public JsonNode openDecision(String email, String tripId, OpenTripDecisionRequestDTO request) {

        TripInputRules.requireId(tripId, "trip id");
        Map<String, Object> payload = decisionPayload(request);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", currentUserId(email));
        body.put("kind", request.kind());
        body.put("payload", payload);

        return mlTripClient.openDecision(tripId, body);
    }

    @Override
    public JsonNode voteDecision(
            String email,
            String tripId,
            String decisionId,
            VoteTripDecisionRequestDTO request
    ) {
        TripInputRules.requireId(tripId, "trip id");
        TripInputRules.requireId(decisionId, "decision id");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", currentUserId(email));
        body.put("option", request.option().strip());

        return mlTripClient.voteDecision(tripId, decisionId, body);
    }

    @Override
    public JsonNode listDecisions(String email, String tripId) {

        TripInputRules.requireId(tripId, "trip id");

        return mlTripClient.listDecisions(tripId, currentUserId(email));
    }

    // ---- erasure ---------------------------------------------------------------------------------

    @Override
    public JsonNode eraseMyTripData(String email) {

        long userId = currentUserId(email);
        JsonNode result = mlTripClient.eraseUser(userId);

        log.info("Trip data erased userId={} messagesDeleted={} membershipsRemoved={}",
                userId,
                result.path("messages_deleted").asString(""),
                result.path("memberships_removed").asString(""));

        return result;
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private User currentUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private long currentUserId(String email) {
        return currentUser(email).getId();
    }

    /**
     * The other members of a new trip: existing users the creator is
     * connected with, each with a city they travel from.
     */
    private List<Map<String, Object>> newMembers(User creator, List<TripMemberRequestDTO> requested) {

        if (requested == null || requested.isEmpty()) {
            return List.of();
        }

        Map<Long, TripMemberRequestDTO> byUserId = new LinkedHashMap<>();

        for (TripMemberRequestDTO member : requested) {

            if (member == null || member.userId() == null) {
                throw ApiException.badRequest("Each member needs a userId");
            }

            if (member.userId().equals(creator.getId())) {
                continue; // the creator is always the first member
            }

            if (byUserId.putIfAbsent(member.userId(), member) != null) {
                throw ApiException.badRequest("Each member can only be added once");
            }
        }

        if (byUserId.size() + 1 > maxMembers) {
            throw ApiException.badRequest("A trip can have at most " + maxMembers + " members");
        }

        if (byUserId.isEmpty()) {
            return List.of();
        }

        Map<Long, User> users = userRepository.findAllById(byUserId.keySet())
                .stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        List<Map<String, Object>> members = new ArrayList<>();

        for (TripMemberRequestDTO request : byUserId.values()) {

            User member = users.get(request.userId());

            if (member == null) {
                throw ApiException.notFound("User not found: " + request.userId());
            }

            requireConnected(creator, member.getId());
            members.add(memberPayload(member, originCityOf(member, request.originCity())));
        }

        return members;
    }

    /** The clan rule Spring owns: you can only plan with people you are connected with. */
    private void requireConnected(User viewer, Long otherUserId) {
        if (!connectionRepository.existsBetween(viewer.getId(), otherUserId)) {
            throw ApiException.forbidden("You can only add people you are connected with");
        }
    }

    private static Map<String, Object> memberPayload(User member, String originCity) {

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("user_id", member.getId());
        payload.put("origin_city", originCity);
        payload.put("first_name", TripInputRules.safeFirstName(member.getFirstName()));

        return payload;
    }

    /** The city given in the request, else the one on the user's profile. */
    private String originCityOf(User user, String requested) {

        String city = TripInputRules.cityOrNull(requested, "originCity");

        if (city != null) {
            return city;
        }

        return userProfileRepository.findByUserId(user.getId())
                .map(UserProfile::getCity)
                .flatMap(TripInputRules::validCity)
                .orElseThrow(() -> ApiException.badRequest(MISSING_ORIGIN_CITY));
    }

    private static Map<String, Object> preferences(TripPreferencesDTO prefs) {
        return prefs == null ? Map.of() : prefs.toMlPreferences();
    }

    private static Map<String, Object> decisionPayload(OpenTripDecisionRequestDTO request) {

        Map<String, Object> payload = new LinkedHashMap<>();

        switch (request.kind()) {
            case "variant" -> {
                // Chooses between the trip's budget / balanced / premium variants.
            }
            case "swap" -> {
                if (request.itemId() == null || request.placeId() == null) {
                    throw ApiException.badRequest("A swap needs itemId and placeId");
                }
                payload.put("item_id", request.itemId());
                payload.put("place_id", request.placeId());
            }
            case "lock", "unlock" -> {
                if (request.slot() == null) {
                    throw ApiException.badRequest("A " + request.kind() + " needs a slot");
                }
                payload.put("slot", request.slot());
            }
            case "pref" -> {
                Map<String, Object> changes = new LinkedHashMap<>(preferences(request.changes()));
                // JSON null cannot be told apart from "not sent", so resets to automatic are listed by name.
                for (String name : request.reset() == null ? List.<String>of() : request.reset()) {
                    String key = RESETTABLE_PREFERENCES.get(name);
                    if (key == null) {
                        throw ApiException.badRequest("Only hotelMinStars and rooms can be reset");
                    }
                    if (changes.containsKey(key)) {
                        throw ApiException.badRequest(name + " cannot be both changed and reset");
                    }
                    changes.put(key, null);
                }
                if (changes.isEmpty()) {
                    throw ApiException.badRequest("A preference decision needs at least one change");
                }
                payload.put("changes", changes);
            }
            default -> throw ApiException.badRequest("Unknown decision kind");
        }

        return payload;
    }

    private static MediaType audioType(String contentType) {

        if (contentType == null || contentType.isBlank()) {
            throw ApiException.badRequest("Unsupported audio type");
        }

        try {
            MediaType parsed = MediaType.parseMediaType(contentType);
            MediaType bare = new MediaType(
                    parsed.getType().toLowerCase(Locale.ROOT),
                    parsed.getSubtype().toLowerCase(Locale.ROOT)
            );

            if (!AUDIO_EXTENSIONS.containsKey(bare.toString())) {
                throw ApiException.badRequest("Unsupported audio type " + bare);
            }

            return bare;

        } catch (InvalidMediaTypeException exception) {
            throw ApiException.badRequest("Unsupported audio type");
        }
    }

    private static void putIfSet(Map<String, Object> body, String key, Object value) {
        if (value != null) {
            body.put(key, value);
        }
    }
}
