package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.User;
import amigo_backend.enums.Role;
import amigo_backend.dto.event.EventRequestDTO;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.dto.event.UserEventsResponseDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Event;
import amigo_backend.entity.EventParticipant;
import amigo_backend.entity.EventVerification;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.EventStatus;
import amigo_backend.enums.InterestCategory;
import amigo_backend.enums.JoinRequestStatus;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.VerificationDecision;
import amigo_backend.repository.EventJoinRequestRepository;
import amigo_backend.repository.EventParticipantRepository;
import amigo_backend.repository.EventRepository;
import amigo_backend.repository.EventVerificationRepository;
import amigo_backend.service.EventParticipationService;
import amigo_backend.service.EventService;
import amigo_backend.service.EventVerificationService;
import amigo_backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class EventServiceImpl implements EventService {

    private static final String EVENT_NOT_FOUND = "Event not found";
    private static final Duration MAX_EVENT_DURATION = Duration.ofDays(30);
    private static final Pattern TAG_PATTERN = Pattern.compile("^[A-Z0-9_]{2,50}$");

    private final EventRepository eventRepository;
    private final EventParticipantRepository eventParticipantRepository;
    private final EventJoinRequestRepository eventJoinRequestRepository;
    private final EventVerificationRepository eventVerificationRepository;
    private final EventVerificationService eventVerificationService;
    private final EventParticipationService eventParticipationService;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public EventResponseDTO createEvent(String email, EventRequestDTO request) {

        User user = findUserByEmail(email);

        validate(request);

        boolean isAdmin = user.getRole() == Role.ADMIN;

        Event event = Event.builder()
                .createdBy(user)
                .status(isAdmin ? EventStatus.APPROVED : EventStatus.PENDING_REVIEW)
                .sourceType(isAdmin ? EventSourceType.ADMIN : EventSourceType.USER)
                .build();

        applyDetails(event, request);

        Event savedEvent = eventRepository.save(event);

        EventVerification verification = eventVerificationService.submitForReview(
                savedEvent,
                user,
                request.supportingInformation()
        );

        if (isAdmin) {
            verification.setDecision(VerificationDecision.APPROVED);
            verification.setReviewedBy(user);
            verification.setReviewedAt(Event.nowInEventZone());
            verification = eventVerificationRepository.save(verification);
        }

        return EventResponseDTO.from(savedEvent, verification, 0L);
    }

    @Override
    @Transactional(readOnly = true)
    public EventResponseDTO getEvent(String email, Long eventId) {

        Event event = findEvent(eventId);
        User user = email == null ? null : findUserByEmail(email);
        ParticipationStatus viewerStatus = resolveParticipationStatus(user, eventId);

        // Unapproved events are visible only to the submitter and admins. Others
        // get 404 so the event's existence is not revealed.
        if (user == null || !canManage(event, user)) {
            if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus())) {
                throw ApiException.notFound(EVENT_NOT_FOUND);
            }
            return EventResponseDTO.from(event, null, participantCount(eventId), viewerStatus);
        }

        return EventResponseDTO.from(event, findVerification(eventId), participantCount(eventId), viewerStatus);
    }

    @Override
    @Transactional
    public EventResponseDTO updateEvent(String email, Long eventId, EventRequestDTO request) {

        User user = findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!isOwner(event, user)) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        if (!EventStatus.EDITABLE.contains(event.getStatus())) {
            throw ApiException.conflict("An event with status " + event.getStatus() + " cannot be edited");
        }

        if (!event.getEndTime().isAfter(Event.nowInEventZone())) {
            throw ApiException.conflict("An event that has already ended cannot be edited");
        }

        validate(request);
        applyDetails(event, request);

        // Every edit, including to an approved event, goes back to review so
        // approved details cannot be swapped for unreviewed ones.
        event.setStatus(EventStatus.PENDING_REVIEW);

        Event savedEvent = eventRepository.save(event);

        EventVerification verification = eventVerificationService.submitForReview(
                savedEvent,
                user,
                request.supportingInformation()
        );

        notifyParticipants(
                savedEvent,
                user,
                NotificationType.EVENT_UPDATED,
                "Event Updated",
                savedEvent.getTitle() + " details have been updated"
        );

        return EventResponseDTO.from(savedEvent, verification);
    }

    @Override
    @Transactional
    public EventResponseDTO cancelEvent(String email, Long eventId) {

        User user = findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!canManage(event, user)) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        if (!EventStatus.CANCELLABLE.contains(event.getStatus())) {
            throw ApiException.conflict("An event with status " + event.getStatus() + " cannot be cancelled");
        }

        event.setStatus(EventStatus.CANCELLED);
        Event savedEvent = eventRepository.save(event);

        notifyParticipants(
                savedEvent,
                user,
                NotificationType.EVENT_CANCELLED,
                "Event Cancelled",
                savedEvent.getTitle() + " has been cancelled"
        );

        return EventResponseDTO.from(savedEvent, findVerification(eventId));
    }

    private void notifyParticipants(
            Event event,
            User actor,
            NotificationType type,
            String title,
            String message
    ) {
        List<EventParticipant> participants = eventParticipantRepository
                .findByEventIdAndParticipationStatus(event.getId(), ParticipationStatus.GOING);

        for (EventParticipant participant : participants) {
            Long recipientId = participant.getUser().getId();
            if (!recipientId.equals(actor.getId())) {
                eventPublisher.publishEvent(new NotificationTriggerEvent(
                        recipientId,
                        actor.getId(),
                        type,
                        title,
                        message,
                        NotificationTriggerEvent.toReferenceUuid(event.getId()),
                        "EVENT"
                ));
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getApprovedEvents() {
        return getApprovedEvents(null, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getApprovedEvents(
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date
    ) {
        return getApprovedEvents(category, sourceType, city, date, null, null, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getApprovedEvents(
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal maxBudget,
            Boolean freeOnly,
            String sort
    ) {
        return getApprovedEvents(null, category, sourceType, city, date, startDate, endDate, maxBudget, freeOnly, sort);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getApprovedEvents(
            String viewerEmail,
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal maxBudget,
            Boolean freeOnly,
            String sort
    ) {
        LocalDateTime now = Event.nowInEventZone();
        LocalDate effectiveStart = startDate != null ? startDate : date;
        LocalDate effectiveEnd = endDate != null ? endDate : date;
        LocalDateTime dateStart = effectiveStart == null ? null : effectiveStart.atStartOfDay();
        LocalDateTime dateEnd = effectiveEnd == null ? null : effectiveEnd.plusDays(1).atStartOfDay();

        List<Event> events = eventRepository
                .findDiscoverableEvents(
                        now,
                        category == null ? null : category.name(),
                        sourceType == null ? null : sourceType.name(),
                        trimToNull(city),
                        dateStart,
                        dateEnd,
                        maxBudget,
                        Boolean.TRUE.equals(freeOnly)
                );

        Map<Long, Long> counts = participantCounts(events);

        User viewer = viewerEmail == null ? null : userRepository.findByEmail(viewerEmail).orElse(null);
        Set<Long> goingIds = viewer == null || viewer.getRole() == Role.ADMIN
                ? Set.of()
                : eventParticipantRepository.findByUserIdAndParticipationStatusOrderByEventStartTimeAsc(
                                viewer.getId(), ParticipationStatus.GOING)
                        .stream()
                        .map(p -> p.getEvent().getId())
                        .collect(java.util.stream.Collectors.toSet());

        Set<Long> pendingIds = viewer == null || viewer.getRole() == Role.ADMIN
                ? Set.of()
                : eventJoinRequestRepository.findEventIdsByRequesterIdAndStatus(
                        viewer.getId(), JoinRequestStatus.PENDING);

        List<EventResponseDTO> dtos = events.stream()
                .map(event -> {
                    ParticipationStatus status = goingIds.contains(event.getId())
                            ? ParticipationStatus.GOING
                            : pendingIds.contains(event.getId())
                                    ? ParticipationStatus.PENDING
                                    : ParticipationStatus.NOT_JOINED;
                    return EventResponseDTO.from(event, null, counts.getOrDefault(event.getId(), 0L), status);
                })
                .toList();

        if ("popular".equalsIgnoreCase(sort)) {
            return dtos.stream()
                    .sorted(java.util.Comparator.comparingLong(EventResponseDTO::participantCount).reversed()
                            .thenComparing(EventResponseDTO::startTime,
                                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                    .toList();
        }
        if ("recent".equalsIgnoreCase(sort)) {
            return dtos.stream()
                    .sorted(java.util.Comparator.comparing(EventResponseDTO::createdAt,
                            java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                    .toList();
        }
        return dtos;
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getMyEvents(String email) {

        User user = findUserByEmail(email);

        List<Event> hostedEvents = eventRepository
                .findByCreatedByIdOrderByCreatedAtDesc(user.getId())
                .stream()
                .filter(event -> event.getStatus() != EventStatus.CANCELLED)
                .toList();

        List<EventParticipant> participations = user.getRole() == Role.ADMIN
                ? List.of()
                : eventParticipantRepository.findByUserIdAndParticipationStatusOrderByEventStartTimeAsc(
                        user.getId(),
                        ParticipationStatus.GOING
                );

        Set<Long> goingEventIds = participations.stream()
                .map(p -> p.getEvent().getId())
                .collect(java.util.stream.Collectors.toSet());

        Map<Long, Event> mergedById = new java.util.LinkedHashMap<>();
        for (Event event : hostedEvents) {
            mergedById.put(event.getId(), event);
        }
        for (EventParticipant participation : participations) {
            Event event = participation.getEvent();
            if (EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus())) {
                mergedById.putIfAbsent(event.getId(), event);
            }
        }

        List<Event> mergedEvents = List.copyOf(mergedById.values());
        Map<Long, Long> counts = participantCounts(mergedEvents);

        return mergedEvents.stream()
                .map(event -> {
                    boolean isOwner = event.getCreatedBy() != null
                            && event.getCreatedBy().getId().equals(user.getId());
                    ParticipationStatus status = goingEventIds.contains(event.getId())
                            ? ParticipationStatus.GOING
                            : null;
                    return EventResponseDTO.from(
                            event,
                            isOwner ? findVerification(event.getId()) : null,
                            counts.getOrDefault(event.getId(), 0L),
                            status
                    );
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public UserEventsResponseDTO getPublicEventsByUsername(String username) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }

        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("User not found"));

        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("User not found");
        }

        List<Event> hosted = eventRepository.findApprovedPublicEventsByCreatorId(user.getId());

        List<EventParticipant> participations = eventParticipantRepository
                .findByUserIdAndParticipationStatusOrderByEventStartTimeAsc(
                        user.getId(),
                        ParticipationStatus.GOING
                )
                .stream()
                .filter(p -> EventStatus.PUBLICLY_VISIBLE.contains(p.getEvent().getStatus()))
                .toList();

        Set<Long> goingEventIds = participations.stream()
                .map(p -> p.getEvent().getId())
                .collect(java.util.stream.Collectors.toSet());

        Map<Long, Event> allEventsById = new java.util.LinkedHashMap<>();
        hosted.forEach(e -> allEventsById.put(e.getId(), e));
        participations.forEach(p -> allEventsById.put(p.getEvent().getId(), p.getEvent()));

        Map<Long, Long> counts = participantCounts(List.copyOf(allEventsById.values()));
        LocalDateTime now = Event.nowInEventZone();

        List<EventResponseDTO> hostedDTOs = hosted.stream()
                .map(e -> EventResponseDTO.from(
                        e,
                        null,
                        counts.getOrDefault(e.getId(), 0L),
                        goingEventIds.contains(e.getId()) ? ParticipationStatus.GOING : null
                ))
                .toList();

        List<EventResponseDTO> upcomingDTOs = participations.stream()
                .map(EventParticipant::getEvent)
                .filter(e -> e.getEndTime() == null || e.getEndTime().isAfter(now))
                .map(e -> EventResponseDTO.from(
                        e,
                        null,
                        counts.getOrDefault(e.getId(), 0L),
                        ParticipationStatus.GOING
                ))
                .toList();

        List<EventResponseDTO> pastDTOs = participations.stream()
                .map(EventParticipant::getEvent)
                .filter(e -> e.getEndTime() != null && !e.getEndTime().isAfter(now))
                .map(e -> EventResponseDTO.from(
                        e,
                        null,
                        counts.getOrDefault(e.getId(), 0L),
                        ParticipationStatus.GOING
                ))
                .toList();

        return new UserEventsResponseDTO(upcomingDTOs, pastDTOs, hostedDTOs);
    }

    private ParticipationStatus resolveParticipationStatus(User user, Long eventId) {
        if (user == null || user.getRole() == Role.ADMIN) {
            return ParticipationStatus.NOT_JOINED;
        }
        if (eventParticipantRepository.existsByEventIdAndUserIdAndParticipationStatus(
                eventId, user.getId(), ParticipationStatus.GOING)) {
            return ParticipationStatus.GOING;
        }
        if (eventJoinRequestRepository.existsByEventIdAndRequesterIdAndStatus(
                eventId, user.getId(), JoinRequestStatus.PENDING)) {
            return ParticipationStatus.PENDING;
        }
        return ParticipationStatus.NOT_JOINED;
    }

    private long participantCount(Long eventId) {
        return eventParticipantRepository.countByEventIdAndParticipationStatusAndUserRoleNot(
                eventId,
                ParticipationStatus.GOING,
                Role.ADMIN
        );
    }

    private Map<Long, Long> participantCounts(List<Event> events) {
        if (events.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = events.stream().map(Event::getId).toList();
        return eventParticipantRepository
                .countParticipantsByEventIds(ids, ParticipationStatus.GOING, Role.ADMIN)
                .stream()
                .collect(java.util.stream.Collectors.toMap(
                        row -> ((Number) row[0]).longValue(),
                        row -> ((Number) row[1]).longValue()
                ));
    }

    @Override
    @Transactional(readOnly = true)
    public Event getRecommendableEvent(Long eventId) {

        Event event = findEvent(eventId);

        if (event.getStatus() != EventStatus.APPROVED) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        if (!event.getEndTime().isAfter(Event.nowInEventZone())) {
            throw ApiException.conflict("This event has already ended");
        }

        return event;
    }

    /** Server-side checks that the DTO annotations cannot express. */
    private void validate(EventRequestDTO request) {

        LocalDateTime now = Event.nowInEventZone();

        if (!request.startTime().isAfter(now)) {
            throw ApiException.badRequest("Start time must be in the future");
        }

        if (!request.endTime().isAfter(request.startTime())) {
            throw ApiException.badRequest("End time must be after the start time");
        }

        if (Duration.between(request.startTime(), request.endTime()).compareTo(MAX_EVENT_DURATION) > 0) {
            throw ApiException.badRequest("An event can last at most 30 days");
        }

        validateUrl("Official URL", request.officialUrl());
        validateUrl("Ticket URL", request.ticketUrl());
        validateUrl("Poster URL", request.posterUrl());
    }

    private void validateUrl(String field, String value) {

        if (value == null || value.isBlank()) {
            return;
        }

        try {
            URI uri = new URI(value.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);

            if ((scheme.equals("http") || scheme.equals("https")) &&
                    uri.getHost() != null && !uri.getHost().isBlank()) {
                return;
            }
        } catch (URISyntaxException ignored) {
            // fall through to the error below
        }

        throw ApiException.badRequest(field + " must be a valid http or https URL");
    }

    /** Upper-cases tags and turns spaces/hyphens into underscores ("music festivals" -> MUSIC_FESTIVALS). */
    private Set<String> normalizeTags(List<String> tags) {

        Set<String> normalized = new LinkedHashSet<>();

        if (tags == null) {
            return normalized;
        }

        for (String tag : tags) {

            String value = tag == null
                    ? ""
                    : tag.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");

            if (!TAG_PATTERN.matcher(value).matches()) {
                throw ApiException.badRequest(
                        "Invalid tag '" + tag + "': use 2-50 letters, digits or underscores"
                );
            }

            normalized.add(value);
        }

        return normalized;
    }

    private void applyDetails(Event event, EventRequestDTO request) {

        event.setTitle(request.title().trim());
        event.setDescription(request.description().trim());
        event.setCategory(request.category());
        event.getTags().clear();
        event.getTags().addAll(normalizeTags(request.tags()));
        event.setVenueName(request.venueName().trim());
        event.setAddress(request.address().trim());
        event.setLatitude(request.latitude());
        event.setLongitude(request.longitude());
        event.setStartTime(request.startTime());
        event.setEndTime(request.endTime());
        event.setBudget(request.budget());
        event.setOrganizerName(trimToNull(request.organizerName()));
        event.setOfficialUrl(trimToNull(request.officialUrl()));
        event.setTicketUrl(trimToNull(request.ticketUrl()));
        event.setPosterUrl(trimToNull(request.posterUrl()));
    }

    private EventVerification findVerification(Long eventId) {

        return eventVerificationRepository.findByEventId(eventId).orElse(null);
    }

    private Event findEvent(Long eventId) {

        return eventRepository.findById(eventId)
                .orElseThrow(() -> ApiException.notFound(EVENT_NOT_FOUND));
    }

    private boolean isOwner(Event event, User user) {

        return event.getCreatedBy().getId().equals(user.getId());
    }

    private boolean canManage(Event event, User user) {

        return isOwner(event, user) || user.getRole() == Role.ADMIN;
    }

    private User findUserByEmail(String email) {

        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    static String trimToNull(String value) {

        return value == null || value.isBlank() ? null : value.trim();
    }
}