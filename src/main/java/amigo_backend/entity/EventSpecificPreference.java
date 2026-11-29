package amigo_backend.entity;

import jakarta.persistence.*;
import amigo_backend.recommendationprofile.enums.RecommendationDimension;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.EnumMap;

@Entity
@Table(
        name = "event_specific_preferences",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_event_preference_user_event",
                        columnNames = {"user_id", "event_id"}
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventSpecificPreference {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ElementCollection
    @CollectionTable(
            name = "event_preference_answers",
            joinColumns = @JoinColumn(name = "preference_id")
    )
    @MapKeyColumn(name = "question_id", length = 50)
    @Column(name = "option_id", nullable = false, length = 50)
    @Builder.Default
    private Map<String, String> answers = new HashMap<>();

    @ElementCollection
    @CollectionTable(
            name = "event_specific_weights",
            joinColumns = @JoinColumn(name = "preference_id")
    )
    @MapKeyEnumerated(EnumType.STRING)
    @MapKeyColumn(name = "dimension", length = 30)
    @Column(name = "weight", nullable = false)
    @Builder.Default
    private Map<RecommendationDimension, Double> effectiveWeights =
            new EnumMap<>(RecommendationDimension.class);

    private Double originLatitude;

    private Double originLongitude;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}