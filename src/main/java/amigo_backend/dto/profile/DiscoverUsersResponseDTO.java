package amigo_backend.dto.profile;

import java.util.List;

public record DiscoverUsersResponseDTO(
        List<DiscoverUserDTO> users,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {
}
