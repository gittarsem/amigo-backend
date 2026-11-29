package amigo_backend.dto.buddy;

import amigo_backend.entity.BuddyRequest;
import amigo_backend.enums.JoinRequestStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record BuddyRequestResponseDTO(
        Long id,
        Long senderId,
        String senderUserName,
        String senderFirstName,
        Long receiverId,
        String receiverUserName,
        String receiverFirstName,
        Long eventId,
        BigDecimal compatibilityScore,
        JoinRequestStatus status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    public static BuddyRequestResponseDTO from(BuddyRequest request) {
        return new BuddyRequestResponseDTO(
                request.getId(),
                request.getSender().getId(),
                request.getSender().getUserName(),
                request.getSender().getFirstName(),
                request.getReceiver().getId(),
                request.getReceiver().getUserName(),
                request.getReceiver().getFirstName(),
                request.getEvent() == null ? null : request.getEvent().getId(),
                request.getCompatibilityScore(),
                request.getStatus(),
                request.getCreatedAt(),
                request.getUpdatedAt()
        );
    }
}
