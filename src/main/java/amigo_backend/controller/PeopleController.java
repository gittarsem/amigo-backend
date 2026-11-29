package amigo_backend.controller;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.Role;
import amigo_backend.repository.UserInterestRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/people")
@RequiredArgsConstructor
public class PeopleController {

    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserInterestRepository userInterestRepository;

    public record PersonResponseDTO(
            Long id,
            String userName,
            String firstName,
            String lastName,
            String bio,
            String city,
            String profileImageUrl,
            List<String> interests
    ) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<PersonResponseDTO>> getPeople(Authentication authentication) {
        User currentUser = authentication == null
                ? null
                : userRepository.findByEmail(authentication.getName()).orElse(null);

        List<User> otherUsers = userRepository.findAll().stream()
                .filter(user -> user.getRole() != Role.ADMIN)
                .filter(user -> currentUser == null || !user.getId().equals(currentUser.getId()))
                .toList();

        if (otherUsers.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }

        List<Long> userIds = otherUsers.stream().map(User::getId).toList();

        Map<Long, UserProfile> profilesByUserId = userProfileRepository.findAll().stream()
                .filter(profile -> profile.getUser() != null && userIds.contains(profile.getUser().getId()))
                .collect(Collectors.toMap(
                        profile -> profile.getUser().getId(),
                        Function.identity(),
                        (a, b) -> a
                ));

        Map<Long, List<String>> interestsByUserId = userInterestRepository.findByUserIdIn(userIds).stream()
                .collect(Collectors.groupingBy(
                        interest -> interest.getUser().getId(),
                        Collectors.mapping(interest -> interest.getTag().getValue(), Collectors.toList())
                ));

        List<PersonResponseDTO> result = otherUsers.stream()
                .map(user -> {
                    UserProfile profile = profilesByUserId.get(user.getId());
                    return new PersonResponseDTO(
                            user.getId(),
                            user.getUserName(),
                            user.getFirstName(),
                            user.getLastName(),
                            profile == null ? null : profile.getBio(),
                            profile == null ? null : profile.getCity(),
                            profile == null ? null : profile.getProfileImageUrl(),
                            interestsByUserId.getOrDefault(user.getId(), List.of())
                    );
                })
                .toList();

        return ResponseEntity.ok(result);
    }
}
