package amigo_backend.dto.event;

import amigo_backend.entity.EventParticipant;
import amigo_backend.enums.ParticipationStatus;

import java.time.LocalDateTime;

public record EventParticipantResponseDTO(
        Long id,
        Long eventId,
        Long userId,
        String userName,
        ParticipationStatus participationStatus,
        LocalDateTime joinedAt
) {

    public static EventParticipantResponseDTO from(EventParticipant participant) {
        return new EventParticipantResponseDTO(
                participant.getId(),
                participant.getEvent().getId(),
                participant.getUser().getId(),
                participant.getUser().getUserName(),
                participant.getParticipationStatus(),
                participant.getJoinedAt()
        );
    }
}
