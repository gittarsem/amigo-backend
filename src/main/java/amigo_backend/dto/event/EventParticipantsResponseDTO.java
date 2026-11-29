package amigo_backend.dto.event;

import java.util.List;

public record EventParticipantsResponseDTO(
        Long eventId,
        long participantCount,
        List<EventAttendeeResponseDTO> participants
) {
}
