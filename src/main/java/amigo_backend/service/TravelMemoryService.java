package amigo_backend.service;

import amigo_backend.dto.memory.TravelMemoryResponseDTO;
import amigo_backend.dto.memory.UpdateTravelMemoryRequestDTO;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface TravelMemoryService {

    TravelMemoryResponseDTO uploadMemory(
            String email,
            MultipartFile file,
            String caption,
            String location,
            String eventName,
            LocalDate eventDate,
            Boolean isPublic
    );

    List<TravelMemoryResponseDTO> getMyMemories(String email);

    List<TravelMemoryResponseDTO> getPublicMemoriesByUsername(String username);

    TravelMemoryResponseDTO updateMemory(String email, UUID memoryId, UpdateTravelMemoryRequestDTO request);

    void deleteMemory(String email, UUID memoryId);
}
