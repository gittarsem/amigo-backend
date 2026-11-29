package amigo_backend.dto.event;

import java.util.List;

public record UserEventsResponseDTO(
        List<EventResponseDTO> upcomingEvents,
        List<EventResponseDTO> pastEvents,
        List<EventResponseDTO> hostedEvents
) {
}
