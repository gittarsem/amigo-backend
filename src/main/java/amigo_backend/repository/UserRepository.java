package amigo_backend.repository;

import amigo_backend.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    Optional<User> findByUserNameIgnoreCase(String userName);

    boolean existsByEmail(String email);

    boolean existsByUserName(String trim);

    interface DiscoverUserProjection {
        Long getUserId();
        String getFirstName();
        String getLastName();
        String getUserName();
        String getProfilePhoto();
        String getCity();
        Double getDistance();
    }

    @Query(
            value = """
                    SELECT
                        u.id AS userId,
                        u.first_name AS firstName,
                        u.last_name AS lastName,
                        u.user_name AS userName,
                        COALESCE(p.profile_image_url, u.avatar_url) AS profilePhoto,
                        COALESCE(p.city, u.location_area) AS city,
                        CASE
                            WHEN CAST(:refLat AS double precision) IS NOT NULL
                                 AND CAST(:refLng AS double precision) IS NOT NULL
                                 AND u.latitude IS NOT NULL
                                 AND u.longitude IS NOT NULL
                            THEN 6371.0 * acos(LEAST(1.0, GREATEST(-1.0,
                                cos(radians(CAST(:refLat AS double precision)))
                                * cos(radians(CAST(u.latitude AS double precision)))
                                * cos(radians(CAST(u.longitude AS double precision)) - radians(CAST(:refLng AS double precision)))
                                + sin(radians(CAST(:refLat AS double precision)))
                                * sin(radians(CAST(u.latitude AS double precision)))
                            )))
                            ELSE NULL
                        END AS distance
                    FROM users u
                    LEFT JOIN user_profiles p ON p.user_id = u.id
                    WHERE u.role <> 'ADMIN'
                      AND u.status = 'ACTIVE'
                      AND COALESCE(p.is_public, true) = true
                      AND (CAST(:excludeUserId AS bigint) IS NULL OR u.id <> CAST(:excludeUserId AS bigint))
                      AND (
                          CAST(:city AS text) IS NULL
                          OR LOWER(COALESCE(p.city, u.location_area, '')) LIKE LOWER(CONCAT('%', CAST(:city AS text), '%'))
                      )
                      AND (
                          CAST(:search AS text) IS NULL
                          OR LOWER(u.first_name) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(COALESCE(u.last_name, '')) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(u.user_name) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(COALESCE(p.city, u.location_area, '')) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR EXISTS (
                              SELECT 1 FROM user_interests ui
                              WHERE ui.user_id = u.id
                                AND LOWER(ui.interest_tag) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          )
                      )
                    ORDER BY
                        CASE
                            WHEN CAST(:refLat AS double precision) IS NOT NULL
                                 AND CAST(:refLng AS double precision) IS NOT NULL
                                 AND u.latitude IS NOT NULL
                                 AND u.longitude IS NOT NULL
                            THEN 6371.0 * acos(LEAST(1.0, GREATEST(-1.0,
                                cos(radians(CAST(:refLat AS double precision)))
                                * cos(radians(CAST(u.latitude AS double precision)))
                                * cos(radians(CAST(u.longitude AS double precision)) - radians(CAST(:refLng AS double precision)))
                                + sin(radians(CAST(:refLat AS double precision)))
                                * sin(radians(CAST(u.latitude AS double precision)))
                            )))
                            ELSE NULL
                        END ASC NULLS LAST,
                        u.created_at DESC,
                        u.id DESC
                    """,
            countQuery = """
                    SELECT COUNT(*)
                    FROM users u
                    LEFT JOIN user_profiles p ON p.user_id = u.id
                    WHERE u.role <> 'ADMIN'
                      AND u.status = 'ACTIVE'
                      AND COALESCE(p.is_public, true) = true
                      AND (CAST(:excludeUserId AS bigint) IS NULL OR u.id <> CAST(:excludeUserId AS bigint))
                      AND (
                          CAST(:city AS text) IS NULL
                          OR LOWER(COALESCE(p.city, u.location_area, '')) LIKE LOWER(CONCAT('%', CAST(:city AS text), '%'))
                      )
                      AND (
                          CAST(:search AS text) IS NULL
                          OR LOWER(u.first_name) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(COALESCE(u.last_name, '')) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(u.user_name) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR LOWER(COALESCE(p.city, u.location_area, '')) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          OR EXISTS (
                              SELECT 1 FROM user_interests ui
                              WHERE ui.user_id = u.id
                                AND LOWER(ui.interest_tag) LIKE LOWER(CONCAT('%', CAST(:search AS text), '%'))
                          )
                      )
                    """,
            nativeQuery = true
    )
    Page<DiscoverUserProjection> findDiscoverableUsers(
            @Param("excludeUserId") Long excludeUserId,
            @Param("refLat") Double refLat,
            @Param("refLng") Double refLng,
            @Param("city") String city,
            @Param("search") String search,
            Pageable pageable
    );
}