package amigo_backend.dto.profile;

import java.util.List;

public record DiscoverUserDTO(
        Long userId,
        String name,
        String username,
        String profilePhoto,
        String city,
        List<String> interests,
        Double distance
) {
}
