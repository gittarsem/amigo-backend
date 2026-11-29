package amigo_backend.dto.notification;

import amigo_backend.enums.NotificationType;

import java.util.UUID;

public record NotificationTriggerEvent(
        Long recipientId,
        Long actorId,
        NotificationType type,
        String title,
        String message,
        UUID referenceId,
        String referenceType
) {

    public static UUID toReferenceUuid(Long id) {
        return id == null ? null : new UUID(0L, id);
    }
}
