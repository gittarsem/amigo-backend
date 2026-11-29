package amigo_backend;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.notification.NotificationResponseDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Notification;
import amigo_backend.entity.User;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.Role;
import amigo_backend.repository.NotificationRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.NotificationSseService;
import amigo_backend.service.impl.NotificationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationSseService notificationSseService;

    @InjectMocks
    private NotificationServiceImpl service;

    private User userA;
    private User userB;

    @BeforeEach
    void setUp() {
        userA = User.builder().id(1L).email("a@example.com").userName("usera").firstName("A").role(Role.USER).build();
        userB = User.builder().id(2L).email("b@example.com").userName("userb").firstName("B").role(Role.USER).build();
    }

    @Test
    void buddyRequestAndAcceptAndMessageTriggersCreateNotifications() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(userB));
        when(userRepository.findById(1L)).thenReturn(Optional.of(userA));
        when(notificationRepository.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId(UUID.randomUUID());
            return n;
        });

        NotificationResponseDTO buddyReq = service.createNotification(new NotificationTriggerEvent(
                2L, 1L, NotificationType.BUDDY_REQUEST,
                "New Buddy Request", "A sent you a buddy request",
                NotificationTriggerEvent.toReferenceUuid(101L), "BUDDY_REQUEST"
        ));
        assertThat(buddyReq).isNotNull();
        assertThat(buddyReq.recipientId()).isEqualTo(2L);
        assertThat(buddyReq.type()).isEqualTo(NotificationType.BUDDY_REQUEST);

        NotificationResponseDTO accepted = service.createNotification(new NotificationTriggerEvent(
                1L, 2L, NotificationType.BUDDY_REQUEST_ACCEPTED,
                "Buddy Request Accepted", "B accepted your buddy request",
                NotificationTriggerEvent.toReferenceUuid(101L), "BUDDY_REQUEST"
        ));
        assertThat(accepted).isNotNull();
        assertThat(accepted.recipientId()).isEqualTo(1L);
        assertThat(accepted.type()).isEqualTo(NotificationType.BUDDY_REQUEST_ACCEPTED);

        NotificationResponseDTO message = service.createNotification(new NotificationTriggerEvent(
                1L, 2L, NotificationType.NEW_MESSAGE,
                "New Message", "You have a new message",
                NotificationTriggerEvent.toReferenceUuid(202L), "MESSAGE"
        ));
        assertThat(message).isNotNull();
        assertThat(message.type()).isEqualTo(NotificationType.NEW_MESSAGE);
    }

    @Test
    void preventsSelfNotificationUnlessSystem() {
        NotificationResponseDTO self = service.createNotification(new NotificationTriggerEvent(
                1L, 1L, NotificationType.BUDDY_REQUEST,
                "Self", "Should be skipped", null, "BUDDY_REQUEST"
        ));
        assertThat(self).isNull();
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void preventsDuplicateUnreadRequestNotification() {
        UUID refId = NotificationTriggerEvent.toReferenceUuid(55L);
        when(notificationRepository.existsByRecipientIdAndActorIdAndTypeAndReferenceIdAndReferenceTypeAndReadFalse(
                2L, 1L, NotificationType.BUDDY_REQUEST, refId, "BUDDY_REQUEST")).thenReturn(true);

        NotificationResponseDTO dup = service.createNotification(new NotificationTriggerEvent(
                2L, 1L, NotificationType.BUDDY_REQUEST,
                "New Buddy Request", "Duplicate", refId, "BUDDY_REQUEST"
        ));
        assertThat(dup).isNull();
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void nonOwnerCannotMarkReadOrDelete() {
        UUID notifId = UUID.randomUUID();
        Notification notification = Notification.builder()
                .id(notifId)
                .recipient(userB)
                .type(NotificationType.SYSTEM)
                .title("Hello")
                .read(false)
                .build();

        when(userRepository.findByEmail("a@example.com")).thenReturn(Optional.of(userA));
        when(notificationRepository.findById(notifId)).thenReturn(Optional.of(notification));

        assertThatThrownBy(() -> service.markAsRead("a@example.com", notifId))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> service.deleteNotification("a@example.com", notifId))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
