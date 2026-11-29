package amigo_backend.repository;

import amigo_backend.entity.Message;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface MessageRepository extends JpaRepository<Message, Long> {

    Page<Message> findByConversationIdOrderBySentAtDesc(Long conversationId, Pageable pageable);

    java.util.List<Message> findByConversationIdOrderBySentAtAsc(Long conversationId);

    Optional<Message> findTopByConversationIdOrderBySentAtDesc(Long conversationId);

    long countByConversationIdAndSenderIdNotAndReadFalse(Long conversationId, Long currentUserId);

    @Modifying
    @Query("""
            UPDATE Message m
            SET m.read = true
            WHERE m.conversation.id = :conversationId
              AND m.sender.id <> :currentUserId
              AND m.read = false
            """)
    int markIncomingAsRead(
            @Param("conversationId") Long conversationId,
            @Param("currentUserId") Long currentUserId
    );
}
