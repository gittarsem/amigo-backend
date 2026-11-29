package amigo_backend.dto.event;

import amigo_backend.enums.ParticipationStatus;

import java.util.List;

public record EventAttendeeResponseDTO(
        Long userId,
        String name,
        String userName,
        String profileImage,
        String location,
        ParticipationStatus participationStatus,
        PublicProfile publicProfile
) {

    public record PublicProfile(
            Long id,
            String userName,
            String firstName,
            String lastName,
            String bio,
            String city,
            String profileImageUrl,
            List<String> interests
    ) {
    }
}
