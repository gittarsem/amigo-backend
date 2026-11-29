package amigo_backend.dto.profile;

import amigo_backend.dto.event.EventResponseDTO;

import java.util.List;

public record PublicProfileResponseDTO(
        Long userId,
        String username,
        String firstName,
        String lastName,
        String profileImage,
        String bio,
        String city,
        List<String> interests,
        List<EventResponseDTO> publicEvents
) {
}
