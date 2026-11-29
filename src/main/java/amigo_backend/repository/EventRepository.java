package amigo_backend.repository;

import amigo_backend.entity.Event;
import amigo_backend.enums.EventStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public interface EventRepository extends JpaRepository<Event, Long> {

    List<Event> findByStatusAndEndTimeAfterOrderByStartTimeAsc(
            EventStatus status,
            LocalDateTime now
    );

    @Query(value = """
            SELECT *
            FROM events e
            WHERE e.status = 'APPROVED'
              AND e.visibility = 'PUBLIC'
              AND (e.end_time IS NULL OR e.end_time > :now)
              AND (CAST(:category AS varchar) IS NULL OR e.category = :category)
              AND (CAST(:sourceType AS varchar) IS NULL OR e.source_type = :sourceType)
              AND (CAST(:city AS varchar) IS NULL
                   OR LOWER(COALESCE(e.address, '')) LIKE LOWER(CONCAT('%', :city, '%'))
                   OR LOWER(COALESCE(e.venue, '')) LIKE LOWER(CONCAT('%', :city, '%'))
                   OR LOWER(COALESCE(e.location, '')) LIKE LOWER(CONCAT('%', :city, '%')))
              AND (CAST(:dateStart AS timestamp) IS NULL
                   OR (e.end_time IS NULL OR e.end_time >= CAST(:dateStart AS timestamp)))
              AND (CAST(:dateEnd AS timestamp) IS NULL
                   OR e.start_time < CAST(:dateEnd AS timestamp))
              AND (CAST(:maxBudget AS numeric) IS NULL OR COALESCE(e.budget, 0) <= CAST(:maxBudget AS numeric))
              AND (:freeOnly = false OR e.budget IS NULL OR e.budget = 0)
            ORDER BY e.start_time ASC NULLS LAST
            """, nativeQuery = true)
    List<Event> findDiscoverableEvents(
            @Param("now") LocalDateTime now,
            @Param("category") String category,
            @Param("sourceType") String sourceType,
            @Param("city") String city,
            @Param("dateStart") LocalDateTime dateStart,
            @Param("dateEnd") LocalDateTime dateEnd,
            @Param("maxBudget") BigDecimal maxBudget,
            @Param("freeOnly") boolean freeOnly
    );

    List<Event> findByStatusOrderByUpdatedAtAsc(EventStatus status);

    List<Event> findByCreatedByIdOrderByCreatedAtDesc(Long userId);

    @Query(value = """
            SELECT *
            FROM events e
            WHERE e.created_by = :creatorId
              AND e.source_type = 'USER'
              AND e.status = 'APPROVED'
              AND e.visibility = 'PUBLIC'
            ORDER BY e.start_time ASC NULLS LAST
            """, nativeQuery = true)
    List<Event> findApprovedPublicEventsByCreatorId(@Param("creatorId") Long creatorId);
}