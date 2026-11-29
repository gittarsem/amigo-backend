package amigo_backend.controller;

import amigo_backend.dto.notification.NotificationPageResponseDTO;
import amigo_backend.dto.notification.NotificationResponseDTO;
import amigo_backend.dto.notification.UnreadCountResponseDTO;
import amigo_backend.enums.NotificationType;
import amigo_backend.service.NotificationService;
import amigo_backend.service.NotificationSseService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationSseService notificationSseService;

    @GetMapping
    public ResponseEntity<NotificationPageResponseDTO> getNotifications(
            Authentication authentication,
            @RequestParam(required = false) NotificationType type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                notificationService.getMyNotifications(authentication.getName(), type, page, size)
        );
    }

    @GetMapping("/unread-count")
    public ResponseEntity<UnreadCountResponseDTO> getUnreadCount(Authentication authentication) {
        return ResponseEntity.ok(
                notificationService.getUnreadCount(authentication.getName())
        );
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamNotifications(Authentication authentication) {
        Long userId = notificationService.getUserIdByEmail(authentication.getName());
        return notificationSseService.subscribe(userId);
    }

    @RequestMapping(value = "/{id}/read", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<NotificationResponseDTO> markAsRead(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(
                notificationService.markAsRead(authentication.getName(), id)
        );
    }

    @RequestMapping(value = "/read-all", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<Void> markAllAsRead(Authentication authentication) {
        notificationService.markAllAsRead(authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> deleteAllNotifications(Authentication authentication) {
        notificationService.deleteAllNotifications(authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteNotification(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        notificationService.deleteNotification(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }
}
