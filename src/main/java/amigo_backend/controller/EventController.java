package amigo_backend.controller;

import amigo_backend.dto.event.EventJoinRequestResponseDTO;
import amigo_backend.dto.event.EventParticipantResponseDTO;
import amigo_backend.dto.event.EventParticipantsResponseDTO;
import amigo_backend.dto.event.EventPreferenceDTO;
import amigo_backend.dto.event.EventRequestDTO;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.dto.event.UserEventsResponseDTO;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.InterestCategory;
import amigo_backend.service.EventParticipationService;
import amigo_backend.service.EventPreferenceService;
import amigo_backend.service.EventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;
    private final EventPreferenceService eventPreferenceService;
    private final EventParticipationService eventParticipationService;

    @PostMapping("/events")
    public ResponseEntity<EventResponseDTO> createEvent(
            Authentication authentication,
            @Valid @RequestBody EventRequestDTO request
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(eventService.createEvent(authentication.getName(), request));
    }

    @GetMapping("/events/{id}")
    public ResponseEntity<EventResponseDTO> getEvent(
            Authentication authentication,
            @PathVariable Long id
    ) {
        String email = authentication == null ? null : authentication.getName();
        return ResponseEntity.ok(eventService.getEvent(email, id));
    }

    @PutMapping("/events/{id}")
    public ResponseEntity<EventResponseDTO> updateEvent(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody EventRequestDTO request
    ) {
        return ResponseEntity.ok(eventService.updateEvent(authentication.getName(), id, request));
    }

    @DeleteMapping("/events/{id}")
    public ResponseEntity<EventResponseDTO> cancelEvent(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(eventService.cancelEvent(authentication.getName(), id));
    }

    @GetMapping("/events")
    public ResponseEntity<List<EventResponseDTO>> getApprovedEvents(
            Authentication authentication,
            @RequestParam(required = false) InterestCategory category,
            @RequestParam(required = false) EventSourceType source,
            @RequestParam(required = false) EventSourceType sourceType,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) BigDecimal maxBudget,
            @RequestParam(required = false) Boolean freeOnly,
            @RequestParam(required = false) String sort
    ) {
        String viewerEmail = authentication == null ? null : authentication.getName();
        EventSourceType effectiveSource = source != null ? source : sourceType;
        return ResponseEntity.ok(eventService.getApprovedEvents(
                viewerEmail, category, effectiveSource, city, date, startDate, endDate, maxBudget, freeOnly, sort));
    }

    @GetMapping({"/users/me/events", "/events/created-by-me", "/my-events"})
    public ResponseEntity<List<EventResponseDTO>> getMyEvents(Authentication authentication) {

        return ResponseEntity.ok(eventService.getMyEvents(authentication.getName()));
    }

    @GetMapping("/users/{username}/events")
    public ResponseEntity<UserEventsResponseDTO> getPublicEventsByUsername(
            @PathVariable String username
    ) {
        return ResponseEntity.ok(eventService.getPublicEventsByUsername(username));
    }

    // ---- Event-specific preferences ----

    @GetMapping("/events/preference-questions")
    public ResponseEntity<List<EventPreferenceService.Question>> getPreferenceQuestions() {

        return ResponseEntity.ok(eventPreferenceService.getQuestions());
    }

    @GetMapping("/events/{id}/preferences")
    public ResponseEntity<EventPreferenceDTO> getMyPreferences(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(eventPreferenceService.getMyPreferences(authentication.getName(), id));
    }

    @PutMapping("/events/{id}/preferences")
    public ResponseEntity<EventPreferenceDTO> savePreferences(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody EventPreferenceDTO request
    ) {
        return ResponseEntity.ok(eventPreferenceService.savePreferences(authentication.getName(), id, request));
    }

    @DeleteMapping("/events/{id}/preferences")
    public ResponseEntity<Void> deletePreferences(
            Authentication authentication,
            @PathVariable Long id
    ) {
        eventPreferenceService.deletePreferences(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }

    // ---- Event participation & join requests ----

    @PostMapping("/events/{id}/join")
    public ResponseEntity<EventParticipantResponseDTO> joinEvent(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(
                eventParticipationService.joinEvent(authentication.getName(), id)
        );
    }

    @DeleteMapping("/events/{id}/leave")
    public ResponseEntity<Void> leaveEvent(
            Authentication authentication,
            @PathVariable Long id
    ) {
        eventParticipationService.leaveEvent(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/events/{id}/requests")
    public ResponseEntity<EventJoinRequestResponseDTO> requestToJoin(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(eventParticipationService.requestToJoin(authentication.getName(), id));
    }

    @GetMapping("/events/{id}/requests")
    public ResponseEntity<List<EventJoinRequestResponseDTO>> getJoinRequests(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(
                eventParticipationService.getJoinRequests(authentication.getName(), id)
        );
    }

    @PatchMapping("/events/{id}/requests/{requestId}/accept")
    public ResponseEntity<EventJoinRequestResponseDTO> acceptJoinRequest(
            Authentication authentication,
            @PathVariable Long id,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(
                eventParticipationService.acceptJoinRequest(authentication.getName(), id, requestId)
        );
    }

    @PatchMapping("/events/{id}/requests/{requestId}/reject")
    public ResponseEntity<EventJoinRequestResponseDTO> rejectJoinRequest(
            Authentication authentication,
            @PathVariable Long id,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(
                eventParticipationService.rejectJoinRequest(authentication.getName(), id, requestId)
        );
    }

    @PatchMapping("/events/{id}/requests/{requestId}/cancel")
    public ResponseEntity<EventJoinRequestResponseDTO> cancelJoinRequest(
            Authentication authentication,
            @PathVariable Long id,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(
                eventParticipationService.cancelJoinRequest(authentication.getName(), id, requestId)
        );
    }

    @DeleteMapping("/events/{id}/requests/{requestId}")
    public ResponseEntity<EventJoinRequestResponseDTO> deleteJoinRequest(
            Authentication authentication,
            @PathVariable Long id,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(
                eventParticipationService.cancelJoinRequest(authentication.getName(), id, requestId)
        );
    }

    @GetMapping("/users/me/participating-events")
    public ResponseEntity<List<EventResponseDTO>> getMyParticipatingEvents(
            Authentication authentication
    ) {
        return ResponseEntity.ok(
                eventParticipationService.getMyParticipatingEvents(authentication.getName())
        );
    }

    @GetMapping("/events/{eventId}/participants")
    public ResponseEntity<EventParticipantsResponseDTO> getEventParticipants(
            Authentication authentication,
            @PathVariable Long eventId
    ) {
        String email = authentication == null ? null : authentication.getName();
        return ResponseEntity.ok(
                eventParticipationService.getEventParticipants(email, eventId)
        );
    }
}