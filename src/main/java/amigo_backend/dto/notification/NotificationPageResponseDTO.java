package amigo_backend.dto.notification;

import org.springframework.data.domain.Page;

import java.util.List;

public record NotificationPageResponseDTO(
        List<NotificationResponseDTO> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean last
) {

    public static NotificationPageResponseDTO from(Page<NotificationResponseDTO> page) {
        return new NotificationPageResponseDTO(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast()
        );
    }
}
