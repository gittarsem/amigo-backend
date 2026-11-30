package amigo_backend.service;


import amigo_backend.dto.profile.DiscoverUsersResponseDTO;
import amigo_backend.dto.profile.ProfileFeedResponseDTO;
import amigo_backend.dto.profile.ProfileResponseDTO;
import amigo_backend.dto.profile.PublicProfileResponseDTO;
import amigo_backend.dto.profile.UpdateProfileRequestDTO;
import amigo_backend.dto.profile.UserPublicProfileDTO;
import org.springframework.web.multipart.MultipartFile;

public interface ProfileService {

    ProfileResponseDTO getProfile(String email);

    ProfileResponseDTO updateProfile(
            String email,
            UpdateProfileRequestDTO request
    );

    ProfileResponseDTO uploadProfileImage(String email, MultipartFile file);

    PublicProfileResponseDTO getPublicProfile(String username);

    UserPublicProfileDTO getUserPublicProfile(String username);

    ProfileFeedResponseDTO getProfileFeed(String username, int page, int size);

    DiscoverUsersResponseDTO discoverUsers(
            String authenticatedEmail,
            int page,
            int size,
            Double lat,
            Double lng,
            String city,
            String search
    );
}
