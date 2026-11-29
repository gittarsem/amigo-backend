package amigo_backend.dto.buddy;

import java.time.LocalDateTime;

public record BuddyConnectionResponseDTO(
        Long connectionId,
        Long userId,
        String userName,
        String firstName,
        String lastName,
        String bio,
        String city,
        String profileImageUrl,
        Long eventId,
        LocalDateTime connectedAt
) {
}
