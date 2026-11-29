package amigo_backend.dto.message;

import java.time.LocalDateTime;

public record ConversationResponseDTO(
        Long conversationId,
        String conversationType,
        Long otherUserId,
        String otherUserName,
        String otherFirstName,
        String otherProfileImageUrl,
        String lastMessageText,
        LocalDateTime lastMessageAt,
        long unreadCount,
        LocalDateTime createdAt
) {
}
