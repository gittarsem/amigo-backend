package amigo_backend.dto.event;

import amigo_backend.entity.User;
import amigo_backend.entity.Event;
import amigo_backend.entity.EventVerification;
import amigo_backend.enums.VerificationDecision;

import java.time.LocalDateTime;

/** Complete event plus its verification record. Admin endpoints only. */
public record AdminEventResponseDTO(
        EventResponseDTO event,
        // Send back as eventVersion with approve/reject/request-information.
        Long eventVersion,
        Verification verification
) {

    public record Verification(
            Long id,
            VerificationDecision decision,
            String officialUrl,
            String ticketUrl,
            String posterUrl,
            String supportingInformation,
            String adminNotes,
            String messageToSubmitter,
            Long submittedByUserId,
            String submittedByEmail,
            Long reviewedByUserId,
            LocalDateTime submittedAt,
            LocalDateTime reviewedAt
    ) {
    }

    public static AdminEventResponseDTO from(Event event, EventVerification verification) {

        if (verification == null) {
            return new AdminEventResponseDTO(
                    EventResponseDTO.from(event, null),
                    event.getVersion(),
                    null
            );
        }

        User reviewer = verification.getReviewedBy();
        User submitter = verification.getSubmittedBy();

        return new AdminEventResponseDTO(
                EventResponseDTO.from(event, verification),
                event.getVersion(),
                new Verification(
                        verification.getId(),
                        verification.getDecision(),
                        verification.getEvidenceOfficialUrl(),
                        verification.getEvidenceTicketUrl(),
                        verification.getEvidencePosterUrl(),
                        verification.getEvidenceSupportingInformation(),
                        verification.getAdminNotes(),
                        verification.getMessageToSubmitter(),
                        submitter == null ? null : submitter.getId(),
                        submitter == null ? null : submitter.getEmail(),
                        reviewer == null ? null : reviewer.getId(),
                        verification.getSubmittedAt(),
                        verification.getReviewedAt()
                )
        );
    }
}