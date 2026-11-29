package amigo_backend.dto.event;

import amigo_backend.enums.InterestCategory;
import amigo_backend.entity.Event;
import amigo_backend.entity.EventVerification;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.EventStatus;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.VerificationDecision;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record EventResponseDTO(
        Long id,
        String title,
        String description,
        InterestCategory category,
        List<String> tags,
        String venueName,
        String address,
        Double latitude,
        Double longitude,
        LocalDateTime startTime,
        LocalDateTime endTime,
        BigDecimal budget,
        String organizerName,
        String officialUrl,
        String ticketUrl,
        String posterUrl,
        EventStatus status,
        EventSourceType sourceType,
        long participantCount,
        long attendeeCount,
        ParticipationStatus participationStatus,
        boolean isParticipating,
        Long createdByUserId,
        String createdByUserName,
        // Only for the submitter and admins; null for everyone else.
        Review review,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    /** Review outcome as the submitter sees it. Admin notes are deliberately excluded. */
    public record Review(
            VerificationDecision decision,
            String messageToSubmitter,
            LocalDateTime submittedAt,
            LocalDateTime reviewedAt
    ) {
    }

    /** @param verification pass null to omit the review (non-owner viewers) */
    public static EventResponseDTO from(Event event, EventVerification verification) {
        return from(event, verification, 0L);
    }

    public static EventResponseDTO from(Event event, EventVerification verification, long participantCount) {
        return from(event, verification, participantCount, ParticipationStatus.NOT_JOINED);
    }

    public static EventResponseDTO from(
            Event event,
            EventVerification verification,
            long participantCount,
            ParticipationStatus participationStatus
    ) {

        ParticipationStatus effectiveStatus = participationStatus == null
                ? ParticipationStatus.NOT_JOINED
                : participationStatus;
        boolean participating = effectiveStatus == ParticipationStatus.GOING;

        boolean anonymizeAdmin = event.getSourceType() == EventSourceType.ADMIN && verification == null;
        String organizer = (anonymizeAdmin && (event.getOrganizerName() == null || event.getOrganizerName().isBlank()))
                ? "My Amigo"
                : event.getOrganizerName();

        return new EventResponseDTO(
                event.getId(),
                event.getTitle(),
                event.getDescription(),
                event.getCategory(),
                List.copyOf(event.getTags()),
                event.getVenueName(),
                event.getAddress(),
                event.getLatitude(),
                event.getLongitude(),
                event.getStartTime(),
                event.getEndTime(),
                event.getBudget(),
                organizer,
                event.getOfficialUrl(),
                event.getTicketUrl(),
                event.getPosterUrl(),
                event.getStatus(),
                event.getSourceType(),
                participantCount,
                participantCount,
                effectiveStatus,
                participating,
                anonymizeAdmin || event.getCreatedBy() == null ? null : event.getCreatedBy().getId(),
                anonymizeAdmin || event.getCreatedBy() == null ? null : event.getCreatedBy().getUserName(),
                verification == null
                        ? null
                        : new Review(
                                verification.getDecision(),
                                verification.getMessageToSubmitter(),
                                verification.getSubmittedAt(),
                                verification.getReviewedAt()
                        ),
                event.getCreatedAt(),
                event.getUpdatedAt()
        );
    }
}