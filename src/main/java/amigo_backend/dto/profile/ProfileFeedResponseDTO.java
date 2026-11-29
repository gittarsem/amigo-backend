package amigo_backend.dto.profile;

import java.util.List;

public record ProfileFeedResponseDTO(
        List<ProfileFeedItemDTO> items,
        int page,
        int size,
        long totalElements,
        boolean hasNext
) {
}
