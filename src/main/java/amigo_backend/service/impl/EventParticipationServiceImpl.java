package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.event.EventAttendeeResponseDTO;
import amigo_backend.dto.event.EventJoinRequestResponseDTO;
import amigo_backend.dto.event.EventParticipantResponseDTO;
import amigo_backend.dto.event.EventParticipantsResponseDTO;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Event;
import amigo_backend.entity.EventJoinRequest;
import amigo_backend.entity.EventParticipant;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.EventStatus;
import amigo_backend.enums.JoinRequestStatus;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.Role;
import amigo_backend.repository.EventJoinRequestRepository;
import amigo_backend.repository.EventParticipantRepository;
import amigo_backend.repository.EventRepository;
import amigo_backend.repository.UserInterestRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.EventParticipationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EventParticipationServiceImpl implements EventParticipationService {

    private static final String EVENT_NOT_FOUND = "Event not found";

    private final EventRepository eventRepository;
    private final EventParticipantRepository eventParticipantRepository;
    private final EventJoinRequestRepository eventJoinRequestRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserInterestRepository userInterestRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public EventParticipantResponseDTO joinEvent(String email, Long eventId) {
        User user = findUserByEmail(email);
        if (user.getRole() == Role.ADMIN) {
            throw ApiException.forbidden("Admin accounts cannot join or register for events");
        }
        Event event = findApprovedActiveEvent(eventId, user);

        if (event.getSourceType() != EventSourceType.ADMIN) {
            throw ApiException.badRequest("This event requires a join request");
        }

        EventParticipant existing = eventParticipantRepository
                .findByEventIdAndUserId(eventId, user.getId())
                .orElse(null);

        if (existing != null) {
            if (existing.getParticipationStatus() == ParticipationStatus.GOING) {
                throw ApiException.conflict("You are already participating in this event");
            }
            existing.setParticipationStatus(ParticipationStatus.GOING);
            existing.setJoinedAt(Event.nowInEventZone());
            return EventParticipantResponseDTO.from(eventParticipantRepository.save(existing));
        }

        EventParticipant participant = EventParticipant.builder()
                .event(event)
                .user(user)
                .participationStatus(ParticipationStatus.GOING)
                .joinedAt(Event.nowInEventZone())
                .build();

        return EventParticipantResponseDTO.from(eventParticipantRepository.save(participant));
    }

    @Override
    @Transactional
    public void leaveEvent(String email, Long eventId) {
        User user = findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus()) && !canManage(event, user)) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        EventParticipant participant = eventParticipantRepository
                .findByEventIdAndUserId(eventId, user.getId())
                .orElseThrow(() -> ApiException.notFound("You are not participating in this event"));

        if (participant.getParticipationStatus() != ParticipationStatus.GOING) {
            throw ApiException.conflict("You have already left this event");
        }

        participant.setParticipationStatus(ParticipationStatus.LEFT);
        eventParticipantRepository.save(participant);
    }

    @Override
    @Transactional
    public EventJoinRequestResponseDTO requestToJoin(String email, Long eventId) {
        User user = findUserByEmail(email);
        if (user.getRole() == Role.ADMIN) {
            throw ApiException.forbidden("Admin accounts cannot request to join events");
        }
        Event event = findApprovedActiveEvent(eventId, user);

        if (event.getSourceType() != EventSourceType.USER) {
            throw ApiException.badRequest("Admin events do not require a join request");
        }

        if (isCreator(event, user)) {
            throw ApiException.badRequest("Event creator cannot request to join their own event");
        }

        if (eventParticipantRepository.existsByEventIdAndUserIdAndParticipationStatus(
                eventId, user.getId(), ParticipationStatus.GOING)) {
            throw ApiException.conflict("You are already participating in this event");
        }

        if (eventJoinRequestRepository.existsByEventIdAndRequesterIdAndStatus(
                eventId, user.getId(), JoinRequestStatus.PENDING)) {
            throw ApiException.conflict("You already have a pending join request for this event");
        }

        EventJoinRequest joinRequest = EventJoinRequest.builder()
                .event(event)
                .requester(user)
                .status(JoinRequestStatus.PENDING)
                .build();

        EventJoinRequest savedRequest = eventJoinRequestRepository.save(joinRequest);

        if (event.getCreatedBy() != null) {
            eventPublisher.publishEvent(new NotificationTriggerEvent(
                    event.getCreatedBy().getId(),
                    user.getId(),
                    NotificationType.EVENT_JOIN_REQUEST,
                    "New Event Join Request",
                    user.getFirstName() + " requested to join " + event.getTitle(),
                    NotificationTriggerEvent.toReferenceUuid(savedRequest.getId()),
                    "EVENT_JOIN_REQUEST"
            ));
        }

        return EventJoinRequestResponseDTO.from(savedRequest);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventJoinRequestResponseDTO> getJoinRequests(String email, Long eventId) {
        User user = findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus()) && !canManage(event, user)) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        if (!isCreator(event, user)) {
            throw ApiException.forbidden("Only the event creator can view join requests");
        }

        return eventJoinRequestRepository.findByEventIdOrderByCreatedAtDesc(eventId)
                .stream()
                .map(EventJoinRequestResponseDTO::from)
                .toList();
    }

    @Override
    @Transactional
    public EventJoinRequestResponseDTO acceptJoinRequest(String email, Long eventId, Long requestId) {
        User user = findUserByEmail(email);
        Event event = findApprovedActiveEvent(eventId, user);

        if (!isCreator(event, user)) {
            throw ApiException.forbidden("Only the event creator can accept join requests");
        }

        EventJoinRequest joinRequest = findJoinRequestForEvent(eventId, requestId);

        if (joinRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending join requests can be accepted");
        }

        joinRequest.setStatus(JoinRequestStatus.ACCEPTED);
        EventJoinRequest savedRequest = eventJoinRequestRepository.save(joinRequest);

        upsertGoingParticipant(event, joinRequest.getRequester());

        eventPublisher.publishEvent(new NotificationTriggerEvent(
                joinRequest.getRequester().getId(),
                user.getId(),
                NotificationType.EVENT_REQUEST_ACCEPTED,
                "Event Request Accepted",
                "Your request to join " + event.getTitle() + " was accepted",
                NotificationTriggerEvent.toReferenceUuid(event.getId()),
                "EVENT"
        ));

        return EventJoinRequestResponseDTO.from(savedRequest);
    }

    @Override
    @Transactional
    public EventJoinRequestResponseDTO rejectJoinRequest(String email, Long eventId, Long requestId) {
        User user = findUserByEmail(email);
        Event event = findApprovedActiveEvent(eventId, user);

        if (!isCreator(event, user)) {
            throw ApiException.forbidden("Only the event creator can reject join requests");
        }

        EventJoinRequest joinRequest = findJoinRequestForEvent(eventId, requestId);

        if (joinRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending join requests can be rejected");
        }

        joinRequest.setStatus(JoinRequestStatus.REJECTED);
        EventJoinRequest savedRequest = eventJoinRequestRepository.save(joinRequest);

        eventPublisher.publishEvent(new NotificationTriggerEvent(
                joinRequest.getRequester().getId(),
                user.getId(),
                NotificationType.EVENT_REQUEST_REJECTED,
                "Event Request Rejected",
                "Your request to join " + event.getTitle() + " was rejected",
                NotificationTriggerEvent.toReferenceUuid(event.getId()),
                "EVENT"
        ));

        return EventJoinRequestResponseDTO.from(savedRequest);
    }

    @Override
    @Transactional
    public EventJoinRequestResponseDTO cancelJoinRequest(String email, Long eventId, Long requestId) {
        User user = findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus()) && !canManage(event, user)) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        EventJoinRequest joinRequest = findJoinRequestForEvent(eventId, requestId);

        if (!joinRequest.getRequester().getId().equals(user.getId())) {
            throw ApiException.forbidden("You can only cancel your own join requests");
        }

        if (joinRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending join requests can be cancelled");
        }

        joinRequest.setStatus(JoinRequestStatus.CANCELLED);
        return EventJoinRequestResponseDTO.from(eventJoinRequestRepository.save(joinRequest));
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventResponseDTO> getMyParticipatingEvents(String email) {
        User user = findUserByEmail(email);

        List<EventParticipant> participations = eventParticipantRepository
                .findByUserIdAndParticipationStatusOrderByEventStartTimeAsc(
                        user.getId(),
                        ParticipationStatus.GOING
                );

        if (participations.isEmpty()) {
            return List.of();
        }

        List<Long> eventIds = participations.stream()
                .map(p -> p.getEvent().getId())
                .distinct()
                .toList();

        Map<Long, Long> counts = eventParticipantRepository
                .countParticipantsByEventIds(eventIds, ParticipationStatus.GOING, Role.ADMIN)
                .stream()
                .collect(Collectors.toMap(
                        row -> ((Number) row[0]).longValue(),
                        row -> ((Number) row[1]).longValue()
                ));

        return participations.stream()
                .map(participant -> EventResponseDTO.from(
                        participant.getEvent(),
                        null,
                        counts.getOrDefault(participant.getEvent().getId(), 0L)
                ))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public EventParticipantsResponseDTO getEventParticipants(String email, Long eventId) {
        User currentUser = email == null ? null : findUserByEmail(email);
        Event event = findEvent(eventId);

        if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus())
                && (currentUser == null || !canManage(event, currentUser))) {
            throw ApiException.notFound(EVENT_NOT_FOUND);
        }

        List<EventParticipant> participants = eventParticipantRepository
                .findByEventIdAndParticipationStatusAndUserRoleNotOrderByJoinedAtAsc(
                        eventId,
                        ParticipationStatus.GOING,
                        Role.ADMIN
                );

        if (participants.isEmpty()) {
            return new EventParticipantsResponseDTO(eventId, 0L, List.of());
        }

        List<Long> userIds = participants.stream()
                .map(p -> p.getUser().getId())
                .distinct()
                .toList();

        Map<Long, UserProfile> profilesByUserId = userProfileRepository.findAll().stream()
                .filter(p -> p.getUser() != null && userIds.contains(p.getUser().getId()))
                .collect(Collectors.toMap(
                        p -> p.getUser().getId(),
                        Function.identity(),
                        (a, b) -> a
                ));

        Map<Long, List<String>> interestsByUserId = userInterestRepository.findByUserIdIn(userIds).stream()
                .collect(Collectors.groupingBy(
                        i -> i.getUser().getId(),
                        Collectors.mapping(i -> i.getTag().getValue(), Collectors.toList())
                ));

        List<EventAttendeeResponseDTO> attendees = participants.stream()
                .map(p -> {
                    User attendee = p.getUser();
                    UserProfile profile = profilesByUserId.get(attendee.getId());
                    String fullName = attendee.getLastName() == null || attendee.getLastName().isBlank()
                            ? attendee.getFirstName()
                            : attendee.getFirstName() + " " + attendee.getLastName();
                    String profileImage = profile == null ? null : profile.getProfileImageUrl();
                    String location = profile == null ? null : profile.getCity();

                    return new EventAttendeeResponseDTO(
                            attendee.getId(),
                            fullName,
                            attendee.getUserName(),
                            profileImage,
                            location,
                            p.getParticipationStatus(),
                            new EventAttendeeResponseDTO.PublicProfile(
                                    attendee.getId(),
                                    attendee.getUserName(),
                                    attendee.getFirstName(),
                                    attendee.getLastName(),
                                    profile == null ? null : profile.getBio(),
                                    location,
                                    profileImage,
                                    interestsByUserId.getOrDefault(attendee.getId(), List.of())
                            )
                    );
                })
                .toList();

        return new EventParticipantsResponseDTO(eventId, attendees.size(), attendees);
    }

    @Override
    @Transactional
    public void addCreatorAsParticipant(Event event) {
        if (event.getCreatedBy() == null || event.getCreatedBy().getRole() == Role.ADMIN) {
            return;
        }
        upsertGoingParticipant(event, event.getCreatedBy());
    }

    private void upsertGoingParticipant(Event event, User user) {
        EventParticipant participant = eventParticipantRepository
                .findByEventIdAndUserId(event.getId(), user.getId())
                .orElseGet(() -> EventParticipant.builder()
                        .event(event)
                        .user(user)
                        .build());

        participant.setParticipationStatus(ParticipationStatus.GOING);
        if (participant.getJoinedAt() == null) {
            participant.setJoinedAt(Event.nowInEventZone());
        }
        eventParticipantRepository.save(participant);
    }

    private EventJoinRequest findJoinRequestForEvent(Long eventId, Long requestId) {
        EventJoinRequest joinRequest = eventJoinRequestRepository.findById(requestId)
                .orElseThrow(() -> ApiException.notFound("Join request not found"));

        if (!joinRequest.getEvent().getId().equals(eventId)) {
            throw ApiException.badRequest("Join request does not belong to this event");
        }

        return joinRequest;
    }

    private Event findApprovedActiveEvent(Long eventId, User user) {
        Event event = findEvent(eventId);

        if (event.getStatus() != EventStatus.APPROVED) {
            if (!EventStatus.PUBLICLY_VISIBLE.contains(event.getStatus()) && !canManage(event, user)) {
                throw ApiException.notFound(EVENT_NOT_FOUND);
            }
            throw ApiException.conflict("Only approved events can receive participants or requests");
        }

        if (event.getEndTime() != null && !event.getEndTime().isAfter(Event.nowInEventZone())) {
            throw ApiException.conflict("This event has already ended");
        }

        return event;
    }

    private Event findEvent(Long eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> ApiException.notFound(EVENT_NOT_FOUND));
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private boolean isCreator(Event event, User user) {
        return event.getCreatedBy() != null && event.getCreatedBy().getId().equals(user.getId());
    }

    private boolean canManage(Event event, User user) {
        return isCreator(event, user) || user.getRole() == Role.ADMIN;
    }
}
