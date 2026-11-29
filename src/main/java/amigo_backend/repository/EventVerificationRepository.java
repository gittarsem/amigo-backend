package amigo_backend.repository;

import amigo_backend.entity.EventVerification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EventVerificationRepository
        extends JpaRepository<EventVerification, Long> {

    Optional<EventVerification> findByEventId(Long eventId);
}