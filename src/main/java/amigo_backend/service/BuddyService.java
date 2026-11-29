package amigo_backend.service;

import amigo_backend.dto.buddy.BuddyConnectionResponseDTO;
import amigo_backend.dto.buddy.BuddyRequestResponseDTO;
import amigo_backend.dto.buddy.SendBuddyRequestDTO;

import java.util.List;

public interface BuddyService {

    List<BuddyConnectionResponseDTO> getConnections(String email);

    List<BuddyConnectionResponseDTO> getPublicConnections(String username);

    void removeConnection(String email, Long personId);

    List<BuddyRequestResponseDTO> getReceivedRequests(String email);

    List<BuddyRequestResponseDTO> getSentRequests(String email);

    BuddyRequestResponseDTO sendRequest(String email, SendBuddyRequestDTO request);

    BuddyRequestResponseDTO acceptRequest(String email, Long requestId);

    BuddyRequestResponseDTO rejectRequest(String email, Long requestId);

    BuddyRequestResponseDTO cancelRequest(String email, Long requestId);
}
