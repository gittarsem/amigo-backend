package amigo_backend.repository;

import amigo_backend.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    Optional<User> findByUserNameIgnoreCase(String userName);

    boolean existsByEmail(String email);

    boolean existsByUserName(String trim);
}