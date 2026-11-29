package amigo_backend.repository;

import amigo_backend.entity.TravelMemory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TravelMemoryRepository extends JpaRepository<TravelMemory, UUID> {

    List<TravelMemory> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<TravelMemory> findByUserIdAndIsPublicTrueOrderByCreatedAtDesc(Long userId);

    long countByUserId(Long userId);

    long countByUserIdAndIsPublicTrue(Long userId);
}
