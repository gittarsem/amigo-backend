package amigo_backend.service;

import amigo_backend.dto.notification.NotificationPageResponseDTO;
import amigo_backend.dto.notification.NotificationResponseDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.dto.notification.UnreadCountResponseDTO;
import amigo_backend.enums.NotificationType;

import java.util.UUID;

public interface NotificationService {

    NotificationPageResponseDTO getMyNotifications(String email, NotificationType type, int page, int size);

    UnreadCountResponseDTO getUnreadCount(String email);

    NotificationResponseDTO markAsRead(String email, UUID notificationId);

    void markAllAsRead(String email);

    void deleteAllNotifications(String email);

    void deleteNotification(String email, UUID notificationId);

    Long getUserIdByEmail(String email);

    NotificationResponseDTO createNotification(NotificationTriggerEvent event);
}
