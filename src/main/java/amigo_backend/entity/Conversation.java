package amigo_backend.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "conversations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "conversation_id")
    private Long id;

    @Column(name = "conversation_type", nullable = false, length = 20)
    @Builder.Default
    private String conversationType = "DUO";

    @Column(name = "duo_id")
    private Long duoId;

    @Column(name = "clan_id")
    private Long clanId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Event.nowInEventZone();
        }
        if (conversationType == null) {
            conversationType = "DUO";
        }
    }
}
