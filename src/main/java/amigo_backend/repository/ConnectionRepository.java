package amigo_backend.repository;

import amigo_backend.entity.Connection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ConnectionRepository extends JpaRepository<Connection, Long> {

    @Query("""
            SELECT c
            FROM Connection c
            WHERE c.user1.id = :userId OR c.user2.id = :userId
            ORDER BY c.connectedAt DESC
            """)
    List<Connection> findAllForUser(@Param("userId") Long userId);

    @Query("""
            SELECT COUNT(c) > 0
            FROM Connection c
            WHERE (c.user1.id = :u1 AND c.user2.id = :u2)
               OR (c.user1.id = :u2 AND c.user2.id = :u1)
            """)
    boolean existsBetween(@Param("u1") Long user1Id, @Param("u2") Long user2Id);

    @Query("""
            SELECT c
            FROM Connection c
            WHERE (c.user1.id = :u1 AND c.user2.id = :u2)
               OR (c.user1.id = :u2 AND c.user2.id = :u1)
            """)
    Optional<Connection> findBetween(@Param("u1") Long user1Id, @Param("u2") Long user2Id);

    @Query("""
            SELECT COUNT(c)
            FROM Connection c
            WHERE c.user1.id = :userId OR c.user2.id = :userId
            """)
    long countForUser(@Param("userId") Long userId);
}
