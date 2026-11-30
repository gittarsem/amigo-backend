package amigo_backend.controller;

import amigo_backend.dto.buddy.BuddyConnectionResponseDTO;
import amigo_backend.dto.buddy.BuddyRequestResponseDTO;
import amigo_backend.dto.buddy.SendBuddyRequestDTO;
import amigo_backend.dto.profile.DiscoverUsersResponseDTO;
import amigo_backend.dto.profile.ProfileFeedResponseDTO;
import amigo_backend.dto.profile.UserPublicProfileDTO;
import amigo_backend.service.BuddyService;
import amigo_backend.service.ProfileService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class PublicUserAndConnectionController {

    private final ProfileService profileService;
    private final BuddyService buddyService;

    @GetMapping("/users/discover")
    public ResponseEntity<DiscoverUsersResponseDTO> discoverUsers(
            Authentication authentication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "6") int size,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String search
    ) {
        String email = authentication == null ? null : authentication.getName();
        return ResponseEntity.ok(profileService.discoverUsers(email, page, size, lat, lng, city, search));
    }

    @GetMapping("/users/{username}/profile")
    public ResponseEntity<UserPublicProfileDTO> getUserPublicProfile(@PathVariable String username) {
        return ResponseEntity.ok(profileService.getUserPublicProfile(username));
    }

    @GetMapping("/users/{username}/connections")
    public ResponseEntity<List<BuddyConnectionResponseDTO>> getUserConnections(@PathVariable String username) {
        return ResponseEntity.ok(buddyService.getPublicConnections(username));
    }

    @GetMapping("/users/{username}/feed")
    public ResponseEntity<ProfileFeedResponseDTO> getUserProfileFeed(
            @PathVariable String username,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(profileService.getProfileFeed(username, page, size));
    }

    @GetMapping("/connections")
    public ResponseEntity<List<BuddyConnectionResponseDTO>> getMyConnections(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getConnections(authentication.getName()));
    }

    @GetMapping("/connections/requests/received")
    public ResponseEntity<List<BuddyRequestResponseDTO>> getReceivedConnectionRequests(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getReceivedRequests(authentication.getName()));
    }

    @GetMapping("/connections/requests/sent")
    public ResponseEntity<List<BuddyRequestResponseDTO>> getSentConnectionRequests(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getSentRequests(authentication.getName()));
    }

    @PostMapping({"/connections", "/connections/requests"})
    public ResponseEntity<BuddyRequestResponseDTO> sendConnectionRequest(
            Authentication authentication,
            @Valid @RequestBody SendBuddyRequestDTO request
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(buddyService.sendRequest(authentication.getName(), request));
    }

    @RequestMapping(value = "/connections/requests/{requestId}/accept", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<BuddyRequestResponseDTO> acceptConnectionRequest(
            Authentication authentication,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(buddyService.acceptRequest(authentication.getName(), requestId));
    }

    @RequestMapping(value = "/connections/requests/{requestId}/reject", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<BuddyRequestResponseDTO> rejectConnectionRequest(
            Authentication authentication,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(buddyService.rejectRequest(authentication.getName(), requestId));
    }

    @RequestMapping(value = "/connections/{requestId}/respond", method = {RequestMethod.POST, RequestMethod.PATCH})
    public ResponseEntity<BuddyRequestResponseDTO> respondToConnectionRequest(
            Authentication authentication,
            @PathVariable Long requestId,
            @RequestBody(required = false) RespondConnectionRequestDTO body
    ) {
        String decision = body == null ? null
                : (body.action() != null && !body.action().isBlank() ? body.action() : body.status());
        if (decision == null || decision.isBlank()) {
            throw amigo_backend.common.exception.ApiException.badRequest("action is required (accept or reject)");
        }
        String normalized = decision.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.equals("accept") || normalized.equals("accepted")) {
            return ResponseEntity.ok(buddyService.acceptRequest(authentication.getName(), requestId));
        }
        if (normalized.equals("reject") || normalized.equals("rejected")
                || normalized.equals("deny") || normalized.equals("decline") || normalized.equals("ignore")) {
            return ResponseEntity.ok(buddyService.rejectRequest(authentication.getName(), requestId));
        }
        throw amigo_backend.common.exception.ApiException.badRequest("Unsupported action: " + decision);
    }

    public record RespondConnectionRequestDTO(String action, String status) {
    }

    @DeleteMapping("/connections/{personId}")
    public ResponseEntity<Void> removeConnection(
            Authentication authentication,
            @PathVariable Long personId
    ) {
        buddyService.removeConnection(authentication.getName(), personId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/connections/requests/{requestId}")
    public ResponseEntity<BuddyRequestResponseDTO> cancelConnectionRequest(
            Authentication authentication,
            @PathVariable Long requestId
    ) {
        return ResponseEntity.ok(buddyService.cancelRequest(authentication.getName(), requestId));
    }
}
