package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.memory.TravelMemoryResponseDTO;
import amigo_backend.dto.memory.UpdateTravelMemoryRequestDTO;
import amigo_backend.entity.TravelMemory;
import amigo_backend.entity.User;
import amigo_backend.enums.Role;
import amigo_backend.repository.TravelMemoryRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.CloudinaryStorageService;
import amigo_backend.service.TravelMemoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TravelMemoryServiceImpl implements TravelMemoryService {

    private final TravelMemoryRepository travelMemoryRepository;
    private final UserRepository userRepository;
    private final CloudinaryStorageService cloudinaryStorageService;

    @Override
    @Transactional
    public TravelMemoryResponseDTO uploadMemory(
            String email,
            MultipartFile file,
            String caption,
            String location,
            String eventName,
            LocalDate eventDate,
            Boolean isPublic
    ) {
        User user = findUserByEmail(email);
        String publicId = "memory_" + user.getId() + "_" + Instant.now().toEpochMilli();
        CloudinaryStorageService.UploadResult uploaded = cloudinaryStorageService.uploadImage(
                file,
                "buddysync/memories",
                publicId
        );

        TravelMemory memory = TravelMemory.builder()
                .user(user)
                .imageUrl(uploaded.secureUrl())
                .cloudinaryPublicId(uploaded.publicId())
                .caption(trimToNull(caption))
                .location(trimToNull(location))
                .eventName(trimToNull(eventName))
                .eventDate(eventDate)
                .isPublic(isPublic == null || isPublic)
                .build();

        return TravelMemoryResponseDTO.from(travelMemoryRepository.save(memory));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TravelMemoryResponseDTO> getMyMemories(String email) {
        User user = findUserByEmail(email);
        return travelMemoryRepository.findByUserIdOrderByCreatedAtDesc(user.getId())
                .stream()
                .map(TravelMemoryResponseDTO::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<TravelMemoryResponseDTO> getPublicMemoriesByUsername(String username) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }
        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("User not found"));

        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("User not found");
        }

        return travelMemoryRepository.findByUserIdAndIsPublicTrueOrderByCreatedAtDesc(user.getId())
                .stream()
                .map(TravelMemoryResponseDTO::from)
                .toList();
    }

    @Override
    @Transactional
    public TravelMemoryResponseDTO updateMemory(
            String email,
            UUID memoryId,
            UpdateTravelMemoryRequestDTO request
    ) {
        User user = findUserByEmail(email);
        TravelMemory memory = findOwnedMemory(user, memoryId);

        if (request.caption() != null) {
            memory.setCaption(trimToNull(request.caption()));
        }
        if (request.location() != null) {
            memory.setLocation(trimToNull(request.location()));
        }
        if (request.eventName() != null) {
            memory.setEventName(trimToNull(request.eventName()));
        }
        if (request.eventDate() != null) {
            memory.setEventDate(request.eventDate());
        }
        if (request.isPublic() != null) {
            memory.setPublic(request.isPublic());
        }

        return TravelMemoryResponseDTO.from(travelMemoryRepository.save(memory));
    }

    @Override
    @Transactional
    public void deleteMemory(String email, UUID memoryId) {
        User user = findUserByEmail(email);
        TravelMemory memory = findOwnedMemory(user, memoryId);
        String publicId = memory.getCloudinaryPublicId();

        travelMemoryRepository.delete(memory);
        cloudinaryStorageService.deleteImage(publicId);
    }

    private TravelMemory findOwnedMemory(User user, UUID memoryId) {
        TravelMemory memory = travelMemoryRepository.findById(memoryId)
                .orElseThrow(() -> ApiException.notFound("Travel memory not found"));

        if (!memory.getUser().getId().equals(user.getId())) {
            throw ApiException.forbidden("You do not have permission to modify this memory");
        }

        return memory;
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
