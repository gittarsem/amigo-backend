package amigo_backend.repository;

import amigo_backend.entity.EventJoinRequest;
import amigo_backend.enums.JoinRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface EventJoinRequestRepository extends JpaRepository<EventJoinRequest, Long> {

    boolean existsByEventIdAndRequesterIdAndStatus(
            Long eventId,
            Long requesterId,
            JoinRequestStatus status
    );

    @Query("""
            SELECT r.event.id
            FROM EventJoinRequest r
            WHERE r.requester.id = :requesterId
              AND r.status = :status
            """)
    Set<Long> findEventIdsByRequesterIdAndStatus(
            @Param("requesterId") Long requesterId,
            @Param("status") JoinRequestStatus status
    );

    Optional<EventJoinRequest> findByIdAndEventId(Long id, Long eventId);

    List<EventJoinRequest> findByEventIdOrderByCreatedAtDesc(Long eventId);
}
