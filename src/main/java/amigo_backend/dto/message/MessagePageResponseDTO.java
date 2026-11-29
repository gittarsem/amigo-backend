package amigo_backend.dto.message;

import org.springframework.data.domain.Page;

import java.util.List;

public record MessagePageResponseDTO(
        List<MessageResponseDTO> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean last
) {

    public static MessagePageResponseDTO from(Page<MessageResponseDTO> page) {
        return new MessagePageResponseDTO(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast()
        );
    }
}
