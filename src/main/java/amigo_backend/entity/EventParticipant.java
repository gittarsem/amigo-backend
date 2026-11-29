package amigo_backend.entity;

import amigo_backend.enums.ParticipationStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "event_participants",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "event_participants_event_id_user_id_key",
                        columnNames = {"event_id", "user_id"}
                )
        },
        indexes = {
                @Index(name = "idx_event_participants_event_status", columnList = "event_id, participation_status"),
                @Index(name = "idx_event_participants_user_status", columnList = "user_id, participation_status")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventParticipant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "participant_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "participation_status", nullable = false, length = 20)
    @Builder.Default
    private ParticipationStatus participationStatus = ParticipationStatus.GOING;

    @Column(name = "joined_at", nullable = false)
    private LocalDateTime joinedAt;

    @PrePersist
    protected void onCreate() {
        if (joinedAt == null) {
            joinedAt = Event.nowInEventZone();
        }
        if (participationStatus == null) {
            participationStatus = ParticipationStatus.GOING;
        }
    }
}
