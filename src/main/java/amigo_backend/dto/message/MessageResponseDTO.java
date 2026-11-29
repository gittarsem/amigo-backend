package amigo_backend.dto.message;

import amigo_backend.entity.Message;

import java.time.LocalDateTime;

public record MessageResponseDTO(
        Long id,
        Long conversationId,
        Long senderId,
        String senderUserName,
        String senderFirstName,
        String messageText,
        LocalDateTime sentAt,
        boolean read
) {

    public static MessageResponseDTO from(Message message) {
        return new MessageResponseDTO(
                message.getId(),
                message.getConversation().getId(),
                message.getSender().getId(),
                message.getSender().getUserName(),
                message.getSender().getFirstName(),
                message.getMessageText(),
                message.getSentAt(),
                message.isRead()
        );
    }
}
