package amigo_backend.repository;

import amigo_backend.entity.EventSpecificPreference;
import amigo_backend.enums.ParticipationStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EventSpecificPreferenceRepository
        extends JpaRepository<EventSpecificPreference, Long> {

    Optional<EventSpecificPreference> findByUserIdAndEventId(Long userId, Long eventId);

    /** Other users opted in to buddy matching for the event, most recently active first. */
    List<EventSpecificPreference> findByEventIdAndUserIdNotOrderByUpdatedAtDesc(
            Long eventId,
            Long userId,
            Limit limit
    );

    /**
     * Eligible buddy candidates: other users who are GOING participants of the event
     * (excludes pending/rejected/cancelled join requests and left participants).
     */
    @Query("""
            SELECT p
            FROM EventSpecificPreference p
            JOIN EventParticipant ep
              ON ep.event.id = p.event.id
             AND ep.user.id = p.user.id
            WHERE p.event.id = :eventId
              AND p.user.id <> :userId
              AND ep.participationStatus = :status
            ORDER BY p.updatedAt DESC
            """)
    List<EventSpecificPreference> findEligibleCandidates(
            @Param("eventId") Long eventId,
            @Param("userId") Long userId,
            @Param("status") ParticipationStatus status,
            Limit limit
    );
}