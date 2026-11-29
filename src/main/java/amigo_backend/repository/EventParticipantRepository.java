package amigo_backend.repository;

import amigo_backend.entity.EventParticipant;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EventParticipantRepository extends JpaRepository<EventParticipant, Long> {

    Optional<EventParticipant> findByEventIdAndUserId(Long eventId, Long userId);

    boolean existsByEventIdAndUserIdAndParticipationStatus(
            Long eventId,
            Long userId,
            ParticipationStatus participationStatus
    );

    List<EventParticipant> findByUserIdAndParticipationStatusOrderByEventStartTimeAsc(
            Long userId,
            ParticipationStatus participationStatus
    );

    List<EventParticipant> findByEventIdAndParticipationStatus(
            Long eventId,
            ParticipationStatus participationStatus
    );

    List<EventParticipant> findByEventIdAndParticipationStatusAndUserRoleNotOrderByJoinedAtAsc(
            Long eventId,
            ParticipationStatus participationStatus,
            Role excludedRole
    );

    long countByEventIdAndParticipationStatusAndUserRoleNot(
            Long eventId,
            ParticipationStatus participationStatus,
            Role excludedRole
    );

    @Query("""
            SELECT ep.event.id, COUNT(ep)
            FROM EventParticipant ep
            WHERE ep.event.id IN :eventIds
              AND ep.participationStatus = :status
              AND ep.user.role <> :excludedRole
            GROUP BY ep.event.id
            """)
    List<Object[]> countParticipantsByEventIds(
            @Param("eventIds") Collection<Long> eventIds,
            @Param("status") ParticipationStatus status,
            @Param("excludedRole") Role excludedRole
    );
}
