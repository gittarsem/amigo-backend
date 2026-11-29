package amigo_backend.dto.profile;

import java.time.LocalDateTime;

public record ProfileFeedItemDTO(
        String type,
        String id,
        // Travel Memory fields
        String imageUrl,
        String caption,
        String location,
        String eventName,
        // Hosted Event fields
        String title,
        String posterUrl,
        String description,
        String venue,
        String category,
        String status,
        String organizerName,
        String organizerUserName,
        // Shared date/timestamp fields
        String eventDate,
        LocalDateTime createdAt
) {
}
