package amigo_backend.dto.profile;

import amigo_backend.dto.event.EventResponseDTO;

import java.util.List;

public record UserPublicProfileDTO(
        Long id,
        String userName,
        String firstName,
        String lastName,
        String bio,
        String profileImageUrl,
        String city,
        List<String> interests,
        boolean emailVerified,
        boolean faceVerified,
        long amigosCount,
        long eventsAttendedCount,
        long eventsHostedCount,
        long memoriesCount,
        long hostedEventsCount,
        long upcomingEventsCount,
        long pastEventsCount,
        List<EventResponseDTO> hostedEvents,
        List<EventResponseDTO> upcomingEvents,
        List<EventResponseDTO> pastEvents
) {
}
