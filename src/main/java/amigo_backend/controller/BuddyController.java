package amigo_backend.controller;

import amigo_backend.dto.buddy.BuddyConnectionResponseDTO;
import amigo_backend.dto.buddy.BuddyRequestResponseDTO;
import amigo_backend.dto.buddy.SendBuddyRequestDTO;
import amigo_backend.service.BuddyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/buddies")
@RequiredArgsConstructor
public class BuddyController {

    private final BuddyService buddyService;

    @GetMapping
    public ResponseEntity<List<BuddyConnectionResponseDTO>> getConnections(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getConnections(authentication.getName()));
    }

    @GetMapping("/requests/received")
    public ResponseEntity<List<BuddyRequestResponseDTO>> getReceivedRequests(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getReceivedRequests(authentication.getName()));
    }

    @GetMapping("/requests/sent")
    public ResponseEntity<List<BuddyRequestResponseDTO>> getSentRequests(Authentication authentication) {
        return ResponseEntity.ok(buddyService.getSentRequests(authentication.getName()));
    }

    @PostMapping({"", "/requests", "/request"})
    public ResponseEntity<BuddyRequestResponseDTO> sendRequest(
            Authentication authentication,
            @Valid @RequestBody SendBuddyRequestDTO request
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(buddyService.sendRequest(authentication.getName(), request));
    }

    @RequestMapping(value = "/requests/{id}/accept", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<BuddyRequestResponseDTO> acceptRequest(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(buddyService.acceptRequest(authentication.getName(), id));
    }

    @RequestMapping(value = "/requests/{id}/reject", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<BuddyRequestResponseDTO> rejectRequest(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(buddyService.rejectRequest(authentication.getName(), id));
    }

    @DeleteMapping("/requests/{id}")
    public ResponseEntity<BuddyRequestResponseDTO> cancelRequest(
            Authentication authentication,
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(buddyService.cancelRequest(authentication.getName(), id));
    }
}
