package amigo_backend.repository;

import amigo_backend.entity.Notification;
import amigo_backend.enums.NotificationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Page<Notification> findByRecipientIdOrderByCreatedAtDesc(Long recipientId, Pageable pageable);

    Page<Notification> findByRecipientIdAndTypeOrderByCreatedAtDesc(
            Long recipientId,
            NotificationType type,
            Pageable pageable
    );

    long countByRecipientIdAndReadFalse(Long recipientId);

    @Modifying
    @Query("""
            UPDATE Notification n
            SET n.read = true
            WHERE n.recipient.id = :recipientId
              AND n.read = false
            """)
    int markAllAsReadByRecipientId(@Param("recipientId") Long recipientId);

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.recipient.id = :recipientId")
    void deleteAllByRecipientId(@Param("recipientId") Long recipientId);

    boolean existsByRecipientIdAndActorIdAndTypeAndReferenceIdAndReferenceTypeAndReadFalse(
            Long recipientId,
            Long actorId,
            NotificationType type,
            UUID referenceId,
            String referenceType
    );
}
