package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.notification.NotificationPageResponseDTO;
import amigo_backend.dto.notification.NotificationResponseDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.dto.notification.UnreadCountResponseDTO;
import amigo_backend.entity.Notification;
import amigo_backend.entity.User;
import amigo_backend.enums.NotificationType;
import amigo_backend.repository.NotificationRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.NotificationService;
import amigo_backend.service.NotificationSseService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<NotificationType> DEDUPLICATED_TYPES = Set.of(
            NotificationType.BUDDY_REQUEST,
            NotificationType.BUDDY_REQUEST_ACCEPTED,
            NotificationType.BUDDY_REQUEST_REJECTED,
            NotificationType.EVENT_JOIN_REQUEST,
            NotificationType.EVENT_REQUEST_ACCEPTED,
            NotificationType.EVENT_REQUEST_REJECTED
    );

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final NotificationSseService notificationSseService;

    @Override
    @Transactional(readOnly = true)
    public NotificationPageResponseDTO getMyNotifications(
            String email,
            NotificationType type,
            int page,
            int size
    ) {
        if (page < 0) {
            throw ApiException.badRequest("Page index must be 0 or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.badRequest("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        User recipient = findUserByEmail(email);
        Pageable pageable = PageRequest.of(page, size);

        Page<Notification> notifications = type == null
                ? notificationRepository.findByRecipientIdOrderByCreatedAtDesc(recipient.getId(), pageable)
                : notificationRepository.findByRecipientIdAndTypeOrderByCreatedAtDesc(
                        recipient.getId(), type, pageable);

        return NotificationPageResponseDTO.from(notifications.map(NotificationResponseDTO::from));
    }

    @Override
    @Transactional(readOnly = true)
    public UnreadCountResponseDTO getUnreadCount(String email) {
        User recipient = findUserByEmail(email);
        long count = notificationRepository.countByRecipientIdAndReadFalse(recipient.getId());
        return new UnreadCountResponseDTO(count);
    }

    @Override
    @Transactional
    public NotificationResponseDTO markAsRead(String email, UUID notificationId) {
        User currentUser = findUserByEmail(email);
        Notification notification = findOwnedNotification(currentUser, notificationId);

        if (!notification.isRead()) {
            notification.setRead(true);
            notification = notificationRepository.save(notification);
        }

        return NotificationResponseDTO.from(notification);
    }

    @Override
    @Transactional
    public void markAllAsRead(String email) {
        User currentUser = findUserByEmail(email);
        notificationRepository.markAllAsReadByRecipientId(currentUser.getId());
    }

    @Override
    @Transactional
    public void deleteAllNotifications(String email) {
        User currentUser = findUserByEmail(email);
        notificationRepository.deleteAllByRecipientId(currentUser.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Long getUserIdByEmail(String email) {
        return findUserByEmail(email).getId();
    }

    @Override
    @Transactional
    public void deleteNotification(String email, UUID notificationId) {
        User currentUser = findUserByEmail(email);
        Notification notification = findOwnedNotification(currentUser, notificationId);
        notificationRepository.delete(notification);
    }

    @Override
    @Transactional
    public NotificationResponseDTO createNotification(NotificationTriggerEvent event) {
        if (event.recipientId() == null) {
            throw ApiException.badRequest("Notification recipient is required");
        }

        // Prevent self-notifications unless it is a SYSTEM notification.
        if (event.actorId() != null
                && event.actorId().equals(event.recipientId())
                && event.type() != NotificationType.SYSTEM) {
            return null;
        }

        if (DEDUPLICATED_TYPES.contains(event.type())
                && notificationRepository.existsByRecipientIdAndActorIdAndTypeAndReferenceIdAndReferenceTypeAndReadFalse(
                        event.recipientId(),
                        event.actorId(),
                        event.type(),
                        event.referenceId(),
                        event.referenceType())) {
            return null;
        }

        User recipient = userRepository.findById(event.recipientId())
                .orElseThrow(() -> ApiException.notFound("Recipient user not found"));

        User actor = event.actorId() == null
                ? null
                : userRepository.findById(event.actorId()).orElse(null);

        Notification notification = Notification.builder()
                .recipient(recipient)
                .actor(actor)
                .type(event.type())
                .title(event.title())
                .message(event.message())
                .referenceId(event.referenceId())
                .referenceType(event.referenceType())
                .read(false)
                .build();

        NotificationResponseDTO dto = NotificationResponseDTO.from(notificationRepository.save(notification));
        notificationSseService.pushToUser(recipient.getId(), dto);
        return dto;
    }

    private Notification findOwnedNotification(User currentUser, UUID notificationId) {
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> ApiException.notFound("Notification not found"));

        if (!notification.getRecipient().getId().equals(currentUser.getId())) {
            throw ApiException.forbidden("You do not have permission to access this notification");
        }

        return notification;
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
