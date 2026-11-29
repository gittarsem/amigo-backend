package amigo_backend.service;

import amigo_backend.dto.notification.NotificationTriggerEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handleNotificationTrigger(NotificationTriggerEvent event) {
        try {
            notificationService.createNotification(event);
        } catch (RuntimeException ex) {
            log.error("Failed to create notification type={} recipientId={}",
                    event.type(), event.recipientId(), ex);
        }
    }
}
