package amigo_backend.trip.controller;

import amigo_backend.trip.dto.AddTripItemRequestDTO;
import amigo_backend.trip.dto.AddTripMemberRequestDTO;
import amigo_backend.trip.dto.CreateTripRequestDTO;
import amigo_backend.trip.dto.OpenTripDecisionRequestDTO;
import amigo_backend.trip.dto.SendTripMessageRequestDTO;
import amigo_backend.trip.dto.UndoTripRequestDTO;
import amigo_backend.trip.dto.UpdateTripItemRequestDTO;
import amigo_backend.trip.dto.UpdateTripOriginRequestDTO;
import amigo_backend.trip.dto.VoteTripDecisionRequestDTO;
import amigo_backend.trip.dto.VoteTripItemRequestDTO;
import amigo_backend.trip.service.TripService;
import amigo_backend.trip.service.TripStreamService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;

/**
 * Trip itineraries around an event, planned by the ML trip planner. All
 * endpoints need a signed-in user. Responses use the ML service's
 * snake_case JSON (see the ML API reference, section 7).
 *
 * <p>Typical flow: {@code POST /api/trips} returns {@code {trip_id, job_id, trip}};
 * render {@code trip}, then follow {@code GET /api/trips/{tripId}/stream?untilJob={job_id}}
 * and re-read the trip on {@code trip_updated} or {@code done}. Chat works the same
 * way with the {@code turn_id} from {@code POST /api/trips/{tripId}/messages}.
 */
@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;
    private final TripStreamService tripStreamService;

    // ---- trips -----------------------------------------------------------------------------------

    /** Create a trip; the first draft is planned in the background (202). */
    @PostMapping
    public ResponseEntity<JsonNode> createTrip(
            Authentication authentication,
            @Valid @RequestBody CreateTripRequestDTO request
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(tripService.createTrip(authentication.getName(), request));
    }

    /** The signed-in user's trips, newest first. */
    @GetMapping
    public ResponseEntity<JsonNode> getMyTrips(Authentication authentication) {
        return ResponseEntity.ok(tripService.getMyTrips(authentication.getName()));
    }

    /** Delete the signed-in user's trip chat messages and memberships (data-erasure request). */
    @DeleteMapping("/me/data")
    public ResponseEntity<JsonNode> eraseMyTripData(Authentication authentication) {
        JsonNode result = tripService.eraseMyTripData(authentication.getName());
        // The ML sends no event for an erasure, so end this user's open streams here.
        tripStreamService.closeStreams(authentication.getName());
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{tripId}")
    public ResponseEntity<JsonNode> getTrip(Authentication authentication, @PathVariable String tripId) {
        return ResponseEntity.ok(tripService.getTrip(authentication.getName(), tripId));
    }

    @GetMapping("/{tripId}/versions/{version}")
    public ResponseEntity<JsonNode> getTripVersion(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable int version
    ) {
        return ResponseEntity.ok(tripService.getTripVersion(authentication.getName(), tripId, version));
    }

    // ---- chat and progress -----------------------------------------------------------------------

    /** Queue a chat turn (202); follow it on the stream with the returned turn_id. */
    @PostMapping("/{tripId}/messages")
    public ResponseEntity<JsonNode> sendMessage(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody SendTripMessageRequestDTO request
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(tripService.sendMessage(authentication.getName(), tripId, request));
    }

    @GetMapping("/{tripId}/messages")
    public ResponseEntity<JsonNode> getMessages(
            Authentication authentication,
            @PathVariable String tripId,
            @RequestParam(defaultValue = "0") int after
    ) {
        return ResponseEntity.ok(tripService.getMessages(authentication.getName(), tripId, after));
    }

    /** Speech to text. Show the text to the user, then send it as a chat message. */
    @PostMapping(path = "/{tripId}/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JsonNode> transcribeVoice(
            Authentication authentication,
            @PathVariable String tripId,
            @RequestPart("audio") MultipartFile audio
    ) {
        return ResponseEntity.ok(tripService.transcribeVoice(authentication.getName(), tripId, audio));
    }

    /**
     * Progress as server-sent events: status, tool, message, trip_updated,
     * decision_*, votes_updated, error and done. Errors before streaming
     * (not a member, unknown trip, too many streams) are JSON responses.
     */
    @GetMapping("/{tripId}/stream")
    public ResponseEntity<SseEmitter> streamTrip(
            Authentication authentication,
            @PathVariable String tripId,
            @RequestParam(required = false) Integer after,
            @RequestParam(required = false) String untilJob,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId
    ) {
        // Errors thrown here are rendered by ApiExceptionHandler as JSON, even for Accept: text/event-stream.
        SseEmitter emitter = tripStreamService.open(authentication.getName(), tripId, after, untilJob, lastEventId);

        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-cache")
                // Stops proxies such as nginx from buffering the stream.
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    /**
     * HEAD would otherwise run the GET handler and open an ML stream whose
     * body is thrown away, holding a stream slot until it times out.
     */
    @RequestMapping(path = "/{tripId}/stream", method = RequestMethod.HEAD)
    public ResponseEntity<Void> streamTripHead() {
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-cache")
                .build();
    }

    // ---- card actions ----------------------------------------------------------------------------

    @PostMapping("/{tripId}/items")
    public ResponseEntity<JsonNode> addItem(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody AddTripItemRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.addItem(authentication.getName(), tripId, request));
    }

    @PatchMapping("/{tripId}/items/{itemId}")
    public ResponseEntity<JsonNode> updateItem(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable String itemId,
            @Valid @RequestBody UpdateTripItemRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.updateItem(authentication.getName(), tripId, itemId, request));
    }

    @DeleteMapping("/{tripId}/items/{itemId}")
    public ResponseEntity<JsonNode> removeItem(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable String itemId,
            @RequestParam int ifVersion
    ) {
        return ResponseEntity.ok(tripService.removeItem(authentication.getName(), tripId, itemId, ifVersion));
    }

    @PostMapping("/{tripId}/undo")
    public ResponseEntity<JsonNode> undo(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody(required = false) UndoTripRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.undo(authentication.getName(), tripId, request));
    }

    @GetMapping("/{tripId}/costs")
    public ResponseEntity<JsonNode> getCosts(Authentication authentication, @PathVariable String tripId) {
        return ResponseEntity.ok(tripService.getCosts(authentication.getName(), tripId));
    }

    /** Reminders (Tatkal opening, leave for the show, last metro, ...). Re-fetch after trip_updated. */
    @GetMapping("/{tripId}/timeline-events")
    public ResponseEntity<JsonNode> getTimelineEvents(Authentication authentication, @PathVariable String tripId) {
        return ResponseEntity.ok(tripService.getTimelineEvents(authentication.getName(), tripId));
    }

    // ---- members ---------------------------------------------------------------------------------

    /** Add one of your connections to the trip. */
    @PostMapping("/{tripId}/members")
    public ResponseEntity<JsonNode> addMember(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody AddTripMemberRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.addMember(authentication.getName(), tripId, request));
    }

    /** Change the city you travel from. */
    @PatchMapping("/{tripId}/members/me")
    public ResponseEntity<JsonNode> updateMyOrigin(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody UpdateTripOriginRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.updateMyOrigin(authentication.getName(), tripId, request));
    }

    /** Leave the trip. */
    @DeleteMapping("/{tripId}/members/me")
    public ResponseEntity<JsonNode> leaveTrip(Authentication authentication, @PathVariable String tripId) {
        JsonNode result = tripService.leaveTrip(authentication.getName(), tripId);
        tripStreamService.closeStreams(authentication.getName(), tripId);
        return ResponseEntity.ok(result);
    }

    /** Remove a member (every member has equal planning rights). */
    @DeleteMapping("/{tripId}/members/{memberId}")
    public ResponseEntity<JsonNode> removeMember(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable long memberId
    ) {
        return ResponseEntity.ok(tripService.removeMember(authentication.getName(), tripId, memberId));
    }

    // ---- votes and group decisions ---------------------------------------------------------------

    @PostMapping("/{tripId}/items/{itemId}/vote")
    public ResponseEntity<JsonNode> voteItem(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable String itemId,
            @Valid @RequestBody VoteTripItemRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.voteItem(authentication.getName(), tripId, itemId, request));
    }

    @PostMapping("/{tripId}/decisions")
    public ResponseEntity<JsonNode> openDecision(
            Authentication authentication,
            @PathVariable String tripId,
            @Valid @RequestBody OpenTripDecisionRequestDTO request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(tripService.openDecision(authentication.getName(), tripId, request));
    }

    @PostMapping("/{tripId}/decisions/{decisionId}/vote")
    public ResponseEntity<JsonNode> voteDecision(
            Authentication authentication,
            @PathVariable String tripId,
            @PathVariable String decisionId,
            @Valid @RequestBody VoteTripDecisionRequestDTO request
    ) {
        return ResponseEntity.ok(tripService.voteDecision(authentication.getName(), tripId, decisionId, request));
    }

    @GetMapping("/{tripId}/decisions")
    public ResponseEntity<JsonNode> listDecisions(Authentication authentication, @PathVariable String tripId) {
        return ResponseEntity.ok(tripService.listDecisions(authentication.getName(), tripId));
    }
}
