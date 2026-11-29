package amigo_backend.dto.message;

import jakarta.validation.constraints.NotNull;

public record CreateConversationRequestDTO(
        @NotNull(message = "recipientId is required")
        Long recipientId
) {
}
