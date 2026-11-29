package amigo_backend.dto.message;

import jakarta.validation.constraints.Size;

public record SendMessageRequestDTO(
        Long conversationId,
        Long recipientId,
        Long personId,
        @Size(max = 4000, message = "messageText must be at most 4000 characters")
        String messageText,
        @Size(max = 4000, message = "body must be at most 4000 characters")
        String body
) {
    public Long effectiveRecipientId() {
        return recipientId != null ? recipientId : personId;
    }

    public String effectiveText() {
        if (messageText != null && !messageText.isBlank()) {
            return messageText;
        }
        return body;
    }
}
