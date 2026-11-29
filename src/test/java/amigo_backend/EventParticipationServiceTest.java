package amigo_backend;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.event.EventJoinRequestResponseDTO;
import amigo_backend.dto.event.EventParticipantResponseDTO;
import amigo_backend.entity.Event;
import amigo_backend.entity.EventJoinRequest;
import amigo_backend.entity.EventParticipant;
import amigo_backend.entity.User;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.EventStatus;
import amigo_backend.enums.JoinRequestStatus;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.Role;
import amigo_backend.repository.EventJoinRequestRepository;
import amigo_backend.repository.EventParticipantRepository;
import amigo_backend.repository.EventRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.impl.EventParticipationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventParticipationServiceTest {

    @Mock
    private EventRepository eventRepository;

    @Mock
    private EventParticipantRepository eventParticipantRepository;

    @Mock
    private EventJoinRequestRepository eventJoinRequestRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private EventParticipationServiceImpl service;

    private User adminUser;
    private User creatorUser;
    private User otherUser;
    private Event adminEvent;
    private Event userEvent;

    @BeforeEach
    void setUp() {
        adminUser = User.builder()
                .id(1L)
                .email("admin@example.com")
                .userName("admin")
                .firstName("Admin")
                .role(Role.ADMIN)
                .build();

        creatorUser = User.builder()
                .id(2L)
                .email("creator@example.com")
                .userName("creator")
                .firstName("Creator")
                .role(Role.USER)
                .build();

        otherUser = User.builder()
                .id(3L)
                .email("other@example.com")
                .userName("other")
                .firstName("Other")
                .role(Role.USER)
                .build();

        LocalDateTime futureEnd = Event.nowInEventZone().plusDays(5);

        adminEvent = Event.builder()
                .id(10L)
                .title("Admin Public Event")
                .createdBy(adminUser)
                .status(EventStatus.APPROVED)
                .sourceType(EventSourceType.ADMIN)
                .endTime(futureEnd)
                .build();

        userEvent = Event.builder()
                .id(20L)
                .title("User Event")
                .createdBy(creatorUser)
                .status(EventStatus.APPROVED)
                .sourceType(EventSourceType.USER)
                .endTime(futureEnd)
                .build();
    }

    @Test
    void joinAdminEventDirectlyCreatesParticipant() {
        when(userRepository.findByEmail("other@example.com")).thenReturn(Optional.of(otherUser));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(adminEvent));
        when(eventParticipantRepository.findByEventIdAndUserId(10L, 3L)).thenReturn(Optional.empty());
        when(eventParticipantRepository.save(any(EventParticipant.class))).thenAnswer(inv -> {
            EventParticipant p = inv.getArgument(0);
            p.setId(100L);
            return p;
        });

        EventParticipantResponseDTO response = service.joinEvent("other@example.com", 10L);

        assertThat(response.eventId()).isEqualTo(10L);
        assertThat(response.userId()).isEqualTo(3L);
        assertThat(response.participationStatus()).isEqualTo(ParticipationStatus.GOING);
    }

    @Test
    void joinUserEventDirectlyThrowsBadRequest() {
        when(userRepository.findByEmail("other@example.com")).thenReturn(Optional.of(otherUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));

        assertThatThrownBy(() -> service.joinEvent("other@example.com", 20L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void creatorCannotRequestOwnUserEvent() {
        when(userRepository.findByEmail("creator@example.com")).thenReturn(Optional.of(creatorUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));

        assertThatThrownBy(() -> service.requestToJoin("creator@example.com", 20L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void duplicatePendingRequestThrowsConflict() {
        when(userRepository.findByEmail("other@example.com")).thenReturn(Optional.of(otherUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));
        when(eventParticipantRepository.existsByEventIdAndUserIdAndParticipationStatus(
                20L, 3L, ParticipationStatus.GOING)).thenReturn(false);
        when(eventJoinRequestRepository.existsByEventIdAndRequesterIdAndStatus(
                20L, 3L, JoinRequestStatus.PENDING)).thenReturn(true);

        assertThatThrownBy(() -> service.requestToJoin("other@example.com", 20L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void acceptRequestCreatesParticipantAndUpdatesStatus() {
        EventJoinRequest joinRequest = EventJoinRequest.builder()
                .id(50L)
                .event(userEvent)
                .requester(otherUser)
                .status(JoinRequestStatus.PENDING)
                .build();

        when(userRepository.findByEmail("creator@example.com")).thenReturn(Optional.of(creatorUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));
        when(eventJoinRequestRepository.findById(50L)).thenReturn(Optional.of(joinRequest));
        when(eventJoinRequestRepository.save(any(EventJoinRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(eventParticipantRepository.findByEventIdAndUserId(20L, 3L)).thenReturn(Optional.empty());
        when(eventParticipantRepository.save(any(EventParticipant.class))).thenAnswer(inv -> inv.getArgument(0));

        EventJoinRequestResponseDTO response = service.acceptJoinRequest("creator@example.com", 20L, 50L);

        assertThat(response.status()).isEqualTo(JoinRequestStatus.ACCEPTED);
        verify(eventParticipantRepository).save(argThat(p ->
                p.getEvent().getId().equals(20L)
                        && p.getUser().getId().equals(3L)
                        && p.getParticipationStatus() == ParticipationStatus.GOING
        ));
    }

    @Test
    void rejectRequestDoesNotCreateParticipant() {
        EventJoinRequest joinRequest = EventJoinRequest.builder()
                .id(51L)
                .event(userEvent)
                .requester(otherUser)
                .status(JoinRequestStatus.PENDING)
                .build();

        when(userRepository.findByEmail("creator@example.com")).thenReturn(Optional.of(creatorUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));
        when(eventJoinRequestRepository.findById(51L)).thenReturn(Optional.of(joinRequest));
        when(eventJoinRequestRepository.save(any(EventJoinRequest.class))).thenAnswer(inv -> inv.getArgument(0));

        EventJoinRequestResponseDTO response = service.rejectJoinRequest("creator@example.com", 20L, 51L);

        assertThat(response.status()).isEqualTo(JoinRequestStatus.REJECTED);
        verify(eventParticipantRepository, never()).save(any());
    }

    @Test
    void mismatchedEventIdInAcceptThrowsBadRequest() {
        Event otherEvent = Event.builder().id(99L).build();
        EventJoinRequest joinRequest = EventJoinRequest.builder()
                .id(52L)
                .event(otherEvent)
                .requester(otherUser)
                .status(JoinRequestStatus.PENDING)
                .build();

        when(userRepository.findByEmail("creator@example.com")).thenReturn(Optional.of(creatorUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));
        when(eventJoinRequestRepository.findById(52L)).thenReturn(Optional.of(joinRequest));

        assertThatThrownBy(() -> service.acceptJoinRequest("creator@example.com", 20L, 52L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void adminCannotJoinOrRequestEvent() {
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(adminUser));

        assertThatThrownBy(() -> service.joinEvent("admin@example.com", 10L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> service.requestToJoin("admin@example.com", 20L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void nonCreatorCannotAcceptRequest() {
        when(userRepository.findByEmail("other@example.com")).thenReturn(Optional.of(otherUser));
        when(eventRepository.findById(20L)).thenReturn(Optional.of(userEvent));

        assertThatThrownBy(() -> service.acceptJoinRequest("other@example.com", 20L, 50L))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
