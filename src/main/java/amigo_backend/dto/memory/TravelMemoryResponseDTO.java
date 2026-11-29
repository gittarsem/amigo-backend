package amigo_backend.dto.memory;

import amigo_backend.entity.TravelMemory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record TravelMemoryResponseDTO(
        UUID id,
        Long userId,
        String userName,
        String imageUrl,
        String caption,
        String location,
        String eventName,
        LocalDate eventDate,
        boolean isPublic,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    public static TravelMemoryResponseDTO from(TravelMemory memory) {
        return new TravelMemoryResponseDTO(
                memory.getId(),
                memory.getUser().getId(),
                memory.getUser().getUserName(),
                memory.getImageUrl(),
                memory.getCaption(),
                memory.getLocation(),
                memory.getEventName(),
                memory.getEventDate(),
                memory.isPublic(),
                memory.getCreatedAt(),
                memory.getUpdatedAt()
        );
    }
}
