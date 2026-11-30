package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.dto.event.UserEventsResponseDTO;
import amigo_backend.dto.profile.DiscoverUserDTO;
import amigo_backend.dto.profile.DiscoverUsersResponseDTO;
import amigo_backend.dto.profile.ProfileFeedItemDTO;
import amigo_backend.dto.profile.ProfileFeedResponseDTO;
import amigo_backend.dto.profile.ProfileResponseDTO;
import amigo_backend.dto.profile.PublicProfileResponseDTO;
import amigo_backend.dto.profile.UpdateProfileRequestDTO;
import amigo_backend.dto.profile.UserPublicProfileDTO;
import amigo_backend.entity.TravelMemory;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.Role;
import amigo_backend.repository.ConnectionRepository;
import amigo_backend.repository.TravelMemoryRepository;
import amigo_backend.repository.UserInterestRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.CloudinaryStorageService;
import amigo_backend.service.EventService;
import amigo_backend.service.ProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProfileServiceImpl implements ProfileService {

    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserInterestRepository userInterestRepository;
    private final ConnectionRepository connectionRepository;
    private final TravelMemoryRepository travelMemoryRepository;
    private final CloudinaryStorageService cloudinaryStorageService;
    private final EventService eventService;

    @Override
    @Transactional
    public ProfileResponseDTO getProfile(String email) {
        User user = findUserByEmail(email);

        UserProfile profile = userProfileRepository
                .findByUserId(user.getId())
                .orElseGet(() -> createEmptyProfile(user));

        return mapToResponse(user, profile);
    }

    @Override
    @Transactional
    public ProfileResponseDTO updateProfile(
            String email,
            UpdateProfileRequestDTO request
    ) {
        User user = findUserByEmail(email);

        if (request.userName() != null &&
                !request.userName().isBlank() &&
                !request.userName()
                        .trim()
                        .equalsIgnoreCase(user.getUserName())) {

            if (userRepository.existsByUserName(request.userName().trim())) {
                throw ApiException.badRequest("Username is already taken");
            }
        }

        if (request.firstName() != null && !request.firstName().isBlank()) {
            user.setFirstName(request.firstName().trim());
        }

        if (request.lastName() != null) {
            user.setLastName(request.lastName().trim());
        }

        if (request.userName() != null && !request.userName().isBlank()) {
            user.setUserName(request.userName().trim());
        }

        UserProfile profile = userProfileRepository
                .findByUserId(user.getId())
                .orElseGet(() -> createEmptyProfile(user));

        if (request.bio() != null) {
            profile.setBio(request.bio().trim());
        }

        if (request.dateOfBirth() != null) {
            profile.setDateOfBirth(request.dateOfBirth());
        }

        if (request.gender() != null) {
            profile.setGender(request.gender());
        }

        if (request.city() != null) {
            profile.setCity(request.city().trim());
        }

        if (request.profileImageUrl() != null) {
            profile.setProfileImageUrl(validateImageUrl(request.profileImageUrl()));
        }

        userRepository.save(user);
        userProfileRepository.save(profile);

        return mapToResponse(user, profile);
    }

    @Override
    @Transactional
    public ProfileResponseDTO uploadProfileImage(String email, MultipartFile file) {
        User user = findUserByEmail(email);
        UserProfile profile = userProfileRepository
                .findByUserId(user.getId())
                .orElseGet(() -> createEmptyProfile(user));

        String publicId = "user_" + user.getId() + "_" + Instant.now().getEpochSecond();
        CloudinaryStorageService.UploadResult uploaded = cloudinaryStorageService.uploadImage(
                file,
                "buddysync/profiles",
                publicId
        );

        profile.setProfileImageUrl(validateImageUrl(uploaded.secureUrl()));
        userProfileRepository.save(profile);

        return mapToResponse(user, profile);
    }

    @Override
    @Transactional(readOnly = true)
    public PublicProfileResponseDTO getPublicProfile(String username) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }

        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("Profile not found"));

        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("Profile not found");
        }

        UserProfile profile = userProfileRepository.findByUserId(user.getId()).orElse(null);

        List<String> interests = userInterestRepository.findByUser(user).stream()
                .map(interest -> interest.getTag().getValue())
                .toList();

        UserEventsResponseDTO userEvents = eventService.getPublicEventsByUsername(user.getUserName());

        return new PublicProfileResponseDTO(
                user.getId(),
                user.getUserName(),
                user.getFirstName(),
                user.getLastName(),
                profile == null ? null : profile.getProfileImageUrl(),
                profile == null ? null : profile.getBio(),
                profile == null ? null : profile.getCity(),
                interests,
                userEvents.hostedEvents()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public UserPublicProfileDTO getUserPublicProfile(String username) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }

        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("Profile not found"));

        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("Profile not found");
        }

        UserProfile profile = userProfileRepository.findByUserId(user.getId()).orElse(null);

        List<String> interests = userInterestRepository.findByUser(user).stream()
                .map(interest -> interest.getTag().getValue())
                .toList();

        long amigosCount = connectionRepository.countForUser(user.getId());
        long memoriesCount = travelMemoryRepository.countByUserIdAndIsPublicTrue(user.getId());
        UserEventsResponseDTO userEvents = eventService.getPublicEventsByUsername(user.getUserName());

        long eventsAttendedCount = (long) userEvents.upcomingEvents().size() + userEvents.pastEvents().size();
        long eventsHostedCount = userEvents.hostedEvents().size();

        return new UserPublicProfileDTO(
                user.getId(),
                user.getUserName(),
                user.getFirstName(),
                user.getLastName(),
                profile == null ? null : profile.getBio(),
                profile == null ? null : profile.getProfileImageUrl(),
                profile == null ? null : profile.getCity(),
                interests,
                user.isEmailVerified(),
                user.isFaceVerified(),
                amigosCount,
                eventsAttendedCount,
                eventsHostedCount,
                memoriesCount,
                eventsHostedCount,
                userEvents.upcomingEvents().size(),
                userEvents.pastEvents().size(),
                userEvents.hostedEvents(),
                userEvents.upcomingEvents(),
                userEvents.pastEvents()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public ProfileFeedResponseDTO getProfileFeed(String username, int page, int size) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }
        if (page < 0) {
            throw ApiException.badRequest("Page index must be 0 or greater");
        }
        if (size < 1 || size > 100) {
            throw ApiException.badRequest("Page size must be between 1 and 100");
        }

        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("Profile not found"));

        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("Profile not found");
        }

        List<TravelMemory> publicMemories =
                travelMemoryRepository.findByUserIdAndIsPublicTrueOrderByCreatedAtDesc(user.getId());

        List<EventResponseDTO> hostedEvents =
                eventService.getPublicEventsByUsername(user.getUserName()).hostedEvents();

        List<ProfileFeedItemDTO> allItems = new java.util.ArrayList<>();

        for (TravelMemory m : publicMemories) {
            allItems.add(new ProfileFeedItemDTO(
                    "TRAVEL_MEMORY",
                    m.getId().toString(),
                    m.getImageUrl(),
                    m.getCaption(),
                    m.getLocation(),
                    m.getEventName(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    m.getEventDate() == null ? null : m.getEventDate().toString(),
                    m.getCreatedAt()
            ));
        }

        String organizerFullName = user.getLastName() == null || user.getLastName().isBlank()
                ? user.getFirstName()
                : user.getFirstName() + " " + user.getLastName();

        for (EventResponseDTO e : hostedEvents) {
            String organizer = e.organizerName() != null && !e.organizerName().isBlank()
                    ? e.organizerName()
                    : organizerFullName;
            allItems.add(new ProfileFeedItemDTO(
                    "HOSTED_EVENT",
                    String.valueOf(e.id()),
                    null,
                    null,
                    e.address(),
                    null,
                    e.title(),
                    e.posterUrl(),
                    e.description(),
                    e.venueName(),
                    e.category() == null ? null : e.category().name(),
                    e.status() == null ? null : e.status().name(),
                    organizer,
                    user.getUserName(),
                    e.startTime() == null ? null : e.startTime().toString(),
                    e.createdAt()
            ));
        }

        allItems.sort(java.util.Comparator.comparing(
                ProfileFeedItemDTO::createdAt,
                java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())
        ));

        int fromIndex = Math.min(page * size, allItems.size());
        int toIndex = Math.min(fromIndex + size, allItems.size());
        List<ProfileFeedItemDTO> pageItems = allItems.subList(fromIndex, toIndex);
        boolean hasNext = toIndex < allItems.size();

        return new ProfileFeedResponseDTO(pageItems, page, size, allItems.size(), hasNext);
    }

    private static String validateImageUrl(String value) {
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https"))
                    && uri.getHost() != null
                    && !uri.getHost().isBlank()) {
                return trimmed;
            }
        } catch (URISyntaxException ignored) {
            // fall through
        }
        throw ApiException.badRequest("Profile image URL must be a valid http or https URL");
    }

    private UserProfile createEmptyProfile(User user) {
        UserProfile profile = UserProfile.builder()
                .user(user)
                .build();

        return userProfileRepository.save(profile);
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private ProfileResponseDTO mapToResponse(User user, UserProfile profile) {
        return new ProfileResponseDTO(
                profile.getId(),
                user.getId(),
                user.getUserName(),
                user.getFirstName(),
                user.getLastName(),
                user.getEmail(),
                profile.getBio(),
                profile.getDateOfBirth(),
                profile.getGender(),
                profile.getCity(),
                profile.getProfileImageUrl(),
                user.isEmailVerified(),
                user.isFaceVerified(),
                user.isLivenessVerified(),
                user.getRole()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public DiscoverUsersResponseDTO discoverUsers(
            String authenticatedEmail,
            int page,
            int size,
            Double lat,
            Double lng,
            String city,
            String search
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(size, 1), 50);

        User currentUser = (authenticatedEmail == null || authenticatedEmail.isBlank())
                ? null
                : userRepository.findByEmail(authenticatedEmail).orElse(null);

        Long excludeUserId = currentUser == null ? null : currentUser.getId();

        Double refLat = lat;
        Double refLng = lng;
        if ((refLat == null || refLng == null)
                && currentUser != null
                && currentUser.getLatitude() != null
                && currentUser.getLongitude() != null) {
            refLat = currentUser.getLatitude().doubleValue();
            refLng = currentUser.getLongitude().doubleValue();
        }
        if (refLat == null || refLng == null) {
            refLat = null;
            refLng = null;
        }

        String normalizedCity = (city == null || city.isBlank()) ? null : city.trim();
        String normalizedSearch = (search == null || search.isBlank()) ? null : search.trim();

        Page<UserRepository.DiscoverUserProjection> resultPage = userRepository.findDiscoverableUsers(
                excludeUserId,
                refLat,
                refLng,
                normalizedCity,
                normalizedSearch,
                PageRequest.of(safePage, safeSize)
        );

        List<Long> userIds = resultPage.getContent().stream()
                .map(UserRepository.DiscoverUserProjection::getUserId)
                .toList();

        Map<Long, List<String>> interestsByUserId = userIds.isEmpty()
                ? Map.of()
                : userInterestRepository.findByUserIdIn(userIds).stream()
                .collect(Collectors.groupingBy(
                        interest -> interest.getUser().getId(),
                        Collectors.mapping(interest -> interest.getTag().getValue(), Collectors.toList())
                ));

        List<DiscoverUserDTO> users = resultPage.getContent().stream()
                .map(row -> {
                    String first = row.getFirstName() == null ? "" : row.getFirstName().trim();
                    String last = row.getLastName() == null ? "" : row.getLastName().trim();
                    String fullName = (first + " " + last).trim();
                    Double roundedDistance = row.getDistance() == null
                            ? null
                            : Math.round(row.getDistance() * 10.0) / 10.0;
                    return new DiscoverUserDTO(
                            row.getUserId(),
                            fullName,
                            row.getUserName(),
                            row.getProfilePhoto(),
                            row.getCity(),
                            interestsByUserId.getOrDefault(row.getUserId(), List.of()),
                            roundedDistance
                    );
                })
                .toList();

        return new DiscoverUsersResponseDTO(
                users,
                resultPage.getNumber(),
                resultPage.getSize(),
                resultPage.getTotalElements(),
                resultPage.getTotalPages(),
                resultPage.hasNext()
        );
    }
}
