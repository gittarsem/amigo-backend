package amigo_backend.controller;

import amigo_backend.dto.memory.TravelMemoryResponseDTO;
import amigo_backend.dto.memory.UpdateTravelMemoryRequestDTO;
import amigo_backend.service.TravelMemoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class TravelMemoryController {

    private final TravelMemoryService travelMemoryService;

    @PostMapping(value = "/memories", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TravelMemoryResponseDTO> uploadMemory(
            Authentication authentication,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String caption,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) String eventName,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate eventDate,
            @RequestParam(required = false) Boolean isPublic
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(travelMemoryService.uploadMemory(
                        authentication.getName(),
                        file,
                        caption,
                        location,
                        eventName,
                        eventDate,
                        isPublic
                ));
    }

    @GetMapping("/users/me/memories")
    public ResponseEntity<List<TravelMemoryResponseDTO>> getMyMemories(Authentication authentication) {
        return ResponseEntity.ok(travelMemoryService.getMyMemories(authentication.getName()));
    }

    @GetMapping("/users/{username}/memories")
    public ResponseEntity<List<TravelMemoryResponseDTO>> getPublicMemoriesByUsername(
            @PathVariable String username
    ) {
        return ResponseEntity.ok(travelMemoryService.getPublicMemoriesByUsername(username));
    }

    @RequestMapping(value = "/memories/{id}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<TravelMemoryResponseDTO> updateMemory(
            Authentication authentication,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateTravelMemoryRequestDTO request
    ) {
        return ResponseEntity.ok(
                travelMemoryService.updateMemory(authentication.getName(), id, request)
        );
    }

    @DeleteMapping("/memories/{id}")
    public ResponseEntity<Void> deleteMemory(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        travelMemoryService.deleteMemory(authentication.getName(), id);
        return ResponseEntity.noContent().build();
    }
}
