package amigo_backend.repository;

import amigo_backend.entity.FaceVerificationChallenge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FaceVerificationChallengeRepository extends JpaRepository<FaceVerificationChallenge, String> {

    Optional<FaceVerificationChallenge> findByChallengeIdAndUserId(String challengeId, Long userId);
}
