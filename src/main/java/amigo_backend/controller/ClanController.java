package amigo_backend.controller;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/clans")
@RequiredArgsConstructor
public class ClanController {

    private final EntityManager entityManager;

    public record ClanResponseDTO(
            Long id,
            String name,
            String description,
            String category,
            String coverImageUrl,
            String privacy,
            Long createdByUserId,
            Long memberCount,
            LocalDateTime createdAt
    ) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<ClanResponseDTO>> getClans() {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT c.clan_id,
                       c.name,
                       c.description,
                       c.category,
                       c.cover_image_url,
                       CAST(c.privacy AS text) AS privacy,
                       c.created_by,
                       COUNT(cm.clan_member_id) AS member_count,
                       c.created_at
                FROM clans c
                LEFT JOIN clan_members cm ON cm.clan_id = c.clan_id
                GROUP BY c.clan_id, c.name, c.description, c.category,
                         c.cover_image_url, c.privacy, c.created_by, c.created_at
                ORDER BY c.created_at DESC, c.clan_id ASC
                """).getResultList();

        List<ClanResponseDTO> clans = rows.stream()
                .map(row -> new ClanResponseDTO(
                        ((Number) row[0]).longValue(),
                        (String) row[1],
                        (String) row[2],
                        (String) row[3],
                        (String) row[4],
                        (String) row[5],
                        row[6] == null ? null : ((Number) row[6]).longValue(),
                        ((Number) row[7]).longValue(),
                        toLocalDateTime(row[8])
                ))
                .toList();

        return ResponseEntity.ok(clans);
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt;
        }
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        return null;
    }
}
