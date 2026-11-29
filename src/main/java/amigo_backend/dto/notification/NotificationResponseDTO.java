package amigo_backend.dto.notification;

import amigo_backend.entity.Notification;
import amigo_backend.entity.User;
import amigo_backend.enums.NotificationType;

import java.time.LocalDateTime;
import java.util.UUID;

public record NotificationResponseDTO(
        UUID id,
        Long recipientId,
        Long actorId,
        String actorUserName,
        String actorName,
        String actorAvatarUrl,
        NotificationType type,
        String title,
        String message,
        UUID referenceId,
        String referenceType,
        Long requestId,
        boolean read,
        boolean isRead,
        LocalDateTime createdAt
) {

    public static NotificationResponseDTO from(Notification notification) {
        return from(notification, null);
    }

    public static NotificationResponseDTO from(Notification notification, String actorAvatarUrl) {
        User actor = notification.getActor();
        String actorName = null;
        if (actor != null) {
            actorName = (actor.getLastName() == null || actor.getLastName().isBlank())
                    ? actor.getFirstName()
                    : actor.getFirstName() + " " + actor.getLastName();
        }
        Long reqId = null;
        if (notification.getReferenceId() != null
                && ("BUDDY_REQUEST".equals(notification.getReferenceType())
                || "EVENT_JOIN_REQUEST".equals(notification.getReferenceType()))) {
            reqId = notification.getReferenceId().getLeastSignificantBits();
        }
        return new NotificationResponseDTO(
                notification.getId(),
                notification.getRecipient().getId(),
                actor == null ? null : actor.getId(),
                actor == null ? null : actor.getUserName(),
                actorName,
                actorAvatarUrl,
                notification.getType(),
                notification.getTitle(),
                notification.getMessage(),
                notification.getReferenceId(),
                notification.getReferenceType(),
                reqId,
                notification.isRead(),
                notification.isRead(),
                notification.getCreatedAt()
        );
    }
}
