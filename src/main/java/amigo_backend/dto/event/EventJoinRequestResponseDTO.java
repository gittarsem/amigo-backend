package amigo_backend.dto.event;

import amigo_backend.entity.EventJoinRequest;
import amigo_backend.enums.JoinRequestStatus;

import java.time.LocalDateTime;

public record EventJoinRequestResponseDTO(
        Long id,
        Long eventId,
        Long requesterId,
        String requesterUserName,
        String requesterFirstName,
        JoinRequestStatus status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    public static EventJoinRequestResponseDTO from(EventJoinRequest request) {
        return new EventJoinRequestResponseDTO(
                request.getId(),
                request.getEvent().getId(),
                request.getRequester().getId(),
                request.getRequester().getUserName(),
                request.getRequester().getFirstName(),
                request.getStatus(),
                request.getCreatedAt(),
                request.getUpdatedAt()
        );
    }
}
