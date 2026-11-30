package amigo_backend.entity;

import amigo_backend.enums.Role;
import amigo_backend.enums.VerificationStatus;
import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "users",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_users_email",
                        columnNames = "email"
                ),
                @UniqueConstraint(
                        name = "uk_users_username",
                        columnNames = "user_name"
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(
            nullable = false,
            unique = true,
            length = 255
    )
    @Email
    private String email;

    @Column(
            name = "user_name",
            nullable = false,
            unique = true,
            length = 100
    )
    private String userName;

    @Column(nullable = false)
    private String password;

    @Column(
            nullable = false,
            length = 100
    )
    private String firstName;

    @Column(length = 100)
    private String lastName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private Role role = Role.USER;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "status", nullable = false, columnDefinition = "user_status")
    @Builder.Default
    private UserStatus status = UserStatus.ACTIVE;

    @Column(precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(nullable = false)
    @Builder.Default
    private boolean emailVerified = false;

    @Column(nullable = false)
    @Builder.Default
    private boolean faceVerified = false;

    @Column(nullable = false)
    @Builder.Default
    private boolean livenessVerified = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 30)
    @Builder.Default
    private VerificationStatus verificationStatus = VerificationStatus.NOT_STARTED;

    @Enumerated(EnumType.STRING)
    @Column(name = "photo_match_status", nullable = false, length = 30)
    @Builder.Default
    private VerificationStatus photoMatchStatus = VerificationStatus.NOT_STARTED;

    @Enumerated(EnumType.STRING)
    @Column(name = "liveness_status", nullable = false, length = 30)
    @Builder.Default
    private VerificationStatus livenessStatus = VerificationStatus.NOT_STARTED;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    @Column(name = "verification_model_version", length = 50)
    private String verificationModelVersion;

    @Column(name = "last_verification_attempt")
    private LocalDate lastVerificationAttempt;

    @Column(name = "verification_attempts_today", nullable = false)
    @Builder.Default
    private int verificationAttemptsToday = 0;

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

    public enum UserStatus {
        ACTIVE,
        SUSPENDED,
        BLOCKED,
        DELETED
    }
}