package amigo_backend.repository;

import amigo_backend.entity.BuddyRequest;
import amigo_backend.enums.JoinRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BuddyRequestRepository extends JpaRepository<BuddyRequest, Long> {

    List<BuddyRequest> findByReceiverIdAndStatusOrderByCreatedAtDesc(Long receiverId, JoinRequestStatus status);

    List<BuddyRequest> findBySenderIdAndStatusOrderByCreatedAtDesc(Long senderId, JoinRequestStatus status);

    @Query("""
            SELECT COUNT(br) > 0
            FROM BuddyRequest br
            WHERE br.status = :status
              AND ((br.sender.id = :u1 AND br.receiver.id = :u2)
                OR (br.sender.id = :u2 AND br.receiver.id = :u1))
            """)
    boolean existsPendingBetween(
            @Param("u1") Long user1Id,
            @Param("u2") Long user2Id,
            @Param("status") JoinRequestStatus status
    );
}
