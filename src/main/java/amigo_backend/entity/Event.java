
package amigo_backend.entity;

import amigo_backend.enums.InterestCategory;
import amigo_backend.enums.EventSourceType;
import amigo_backend.enums.EventStatus;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(
        name = "events",
        indexes = {
                @Index(name = "idx_events_status_start_time", columnList = "status, start_time"),
                @Index(name = "idx_events_created_by", columnList = "created_by")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Event {

    public static final ZoneId EVENT_ZONE = ZoneId.of("Asia/Kolkata");

    public static LocalDateTime nowInEventZone() {
        return LocalDateTime.now(EVENT_ZONE);
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", length = 100)
    private InterestCategory category;

    @ElementCollection
    @CollectionTable(
            name = "event_tags",
            joinColumns = @JoinColumn(name = "event_id")
    )
    @Column(name = "tag", nullable = false, length = 50)
    @Builder.Default
    private Set<String> tags = new LinkedHashSet<>();

    @Column(name = "venue", length = 200)
    private String venueName;

    @Column(name = "address", length = 500)
    private String address;

    // PostgreSQL DOUBLE PRECISION
    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "start_time")
    private LocalDateTime startTime;

    @Column(name = "end_time")
    private LocalDateTime endTime;

    @Column(name = "budget", precision = 10, scale = 2)
    private BigDecimal budget;

    @Column(name = "organizer_name", length = 150)
    private String organizerName;

    @Column(name = "official_url", length = 1000)
    private String officialUrl;

    @Column(name = "ticket_url", length = 1000)
    private String ticketUrl;

    @Column(name = "poster_url", length = 1000)
    private String posterUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 30)
    private EventStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 20)
    @Builder.Default
    private EventSourceType sourceType = EventSourceType.USER;

    @Version
    @Column(name = "version")
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = nowInEventZone();

        if (createdAt == null) {
            createdAt = now;
        }

        if (updatedAt == null) {
            updatedAt = now;
        }

        if (version == null) {
            version = 0L;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = nowInEventZone();
    }
}
