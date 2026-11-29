package amigo_backend.controller;

import amigo_backend.dto.profile.ProfileResponseDTO;
import amigo_backend.dto.profile.PublicProfileResponseDTO;
import amigo_backend.dto.profile.UpdateProfileRequestDTO;
import amigo_backend.service.ProfileService;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;

    @GetMapping
    public ResponseEntity<ProfileResponseDTO> getProfile(
            Authentication authentication
    ) {

        return ResponseEntity.ok(
                profileService.getProfile(
                        authentication.getName()
                )
        );
    }

    @PutMapping
    public ResponseEntity<ProfileResponseDTO> updateProfile(
            Authentication authentication,
            @Valid @RequestBody UpdateProfileRequestDTO request
    ) {

        return ResponseEntity.ok(
                profileService.updateProfile(
                        authentication.getName(),
                        request
                )
        );
    }

    @PostMapping(value = "/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ProfileResponseDTO> uploadProfileImage(
            Authentication authentication,
            @RequestParam("file") MultipartFile file
    ) {
        return ResponseEntity.ok(
                profileService.uploadProfileImage(authentication.getName(), file)
        );
    }

    @GetMapping("/public/{username}")
    public ResponseEntity<PublicProfileResponseDTO> getPublicProfile(
            @PathVariable String username
    ) {
        return ResponseEntity.ok(profileService.getPublicProfile(username));
    }
}
