package amigo_backend.repository;

import amigo_backend.entity.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ConversationRepository extends JpaRepository<Conversation, Long> {

    @Query("""
            SELECT c
            FROM Conversation c
            JOIN ConversationMember cm ON cm.conversation.id = c.id
            WHERE cm.user.id = :userId
            ORDER BY c.createdAt DESC
            """)
    List<Conversation> findAllForUser(@Param("userId") Long userId);

    @Query("""
            SELECT c
            FROM Conversation c
            JOIN ConversationMember cm1 ON cm1.conversation.id = c.id AND cm1.user.id = :u1
            JOIN ConversationMember cm2 ON cm2.conversation.id = c.id AND cm2.user.id = :u2
            WHERE c.conversationType = 'DUO'
            ORDER BY c.createdAt ASC
            """)
    List<Conversation> findDuoConversationsBetween(@Param("u1") Long user1Id, @Param("u2") Long user2Id);

    default Optional<Conversation> findDuoConversationBetween(Long user1Id, Long user2Id) {
        return findDuoConversationsBetween(user1Id, user2Id).stream().findFirst();
    }
}
