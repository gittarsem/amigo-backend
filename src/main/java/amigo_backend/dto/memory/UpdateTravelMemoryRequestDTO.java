package amigo_backend.dto.memory;

import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record UpdateTravelMemoryRequestDTO(
        @Size(max = 500, message = "Caption must be at most 500 characters")
        String caption,

        @Size(max = 200, message = "Location must be at most 200 characters")
        String location,

        @Size(max = 200, message = "Event name must be at most 200 characters")
        String eventName,

        LocalDate eventDate,

        Boolean isPublic
) {
}
