package amigo_backend.service;

import amigo_backend.dto.event.EventRequestDTO;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.dto.event.UserEventsResponseDTO;
import amigo_backend.entity.Event;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.InterestCategory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface EventService {

    EventResponseDTO createEvent(String email, EventRequestDTO request);

    EventResponseDTO getEvent(String email, Long eventId);

    EventResponseDTO updateEvent(String email, Long eventId, EventRequestDTO request);

    EventResponseDTO cancelEvent(String email, Long eventId);

    /** Approved events that have not ended, soonest first. */
    List<EventResponseDTO> getApprovedEvents();

    List<EventResponseDTO> getApprovedEvents(
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date
    );

    List<EventResponseDTO> getApprovedEvents(
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal maxBudget,
            Boolean freeOnly,
            String sort
    );

    List<EventResponseDTO> getApprovedEvents(
            String viewerEmail,
            InterestCategory category,
            EventSourceType sourceType,
            String city,
            LocalDate date,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal maxBudget,
            Boolean freeOnly,
            String sort
    );

    List<EventResponseDTO> getMyEvents(String email);

    UserEventsResponseDTO getPublicEventsByUsername(String username);

    /**
     * An event buddy matching may use: exists, APPROVED and not yet ended.
     * For other services, inside their transaction.
     */
    Event getRecommendableEvent(Long eventId);
}