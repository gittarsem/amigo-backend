package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.buddy.BuddyConnectionResponseDTO;
import amigo_backend.dto.buddy.BuddyRequestResponseDTO;
import amigo_backend.dto.buddy.SendBuddyRequestDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.BuddyRequest;
import amigo_backend.entity.Connection;
import amigo_backend.entity.Event;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.JoinRequestStatus;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.Role;
import amigo_backend.repository.BuddyRequestRepository;
import amigo_backend.repository.ConnectionRepository;
import amigo_backend.repository.EventRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.BuddyService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BuddyServiceImpl implements BuddyService {

    private final BuddyRequestRepository buddyRequestRepository;
    private final ConnectionRepository connectionRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final EventRepository eventRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional(readOnly = true)
    public List<BuddyConnectionResponseDTO> getConnections(String email) {
        User currentUser = findUserByEmail(email);
        return mapConnections(currentUser.getId(), false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BuddyConnectionResponseDTO> getPublicConnections(String username) {
        if (username == null || username.isBlank()) {
            throw ApiException.badRequest("Username is required");
        }
        User user = userRepository.findByUserNameIgnoreCase(username.trim())
                .orElseThrow(() -> ApiException.notFound("User not found"));
        if (user.getRole() == Role.ADMIN) {
            throw ApiException.notFound("User not found");
        }
        return mapConnections(user.getId(), true);
    }

    @Override
    @Transactional
    public void removeConnection(String email, Long personId) {
        User currentUser = findUserByEmail(email);
        if (currentUser.getId().equals(personId)) {
            throw ApiException.badRequest("Cannot remove yourself");
        }
        Connection connection = connectionRepository.findBetween(currentUser.getId(), personId)
                .orElseThrow(() -> ApiException.notFound("Connection not found"));
        connectionRepository.delete(connection);
    }

    private List<BuddyConnectionResponseDTO> mapConnections(Long userId, boolean excludeAdmins) {
        List<Connection> connections = connectionRepository.findAllForUser(userId);

        if (connections.isEmpty()) {
            return List.of();
        }

        List<Connection> visibleConnections = excludeAdmins
                ? connections.stream()
                        .filter(c -> otherUser(c, userId).getRole() != Role.ADMIN)
                        .toList()
                : connections;

        if (visibleConnections.isEmpty()) {
            return List.of();
        }

        List<Long> otherUserIds = visibleConnections.stream()
                .map(c -> otherUser(c, userId).getId())
                .distinct()
                .toList();

        Map<Long, UserProfile> profilesByUserId = userProfileRepository.findAll().stream()
                .filter(p -> p.getUser() != null && otherUserIds.contains(p.getUser().getId()))
                .collect(Collectors.toMap(
                        p -> p.getUser().getId(),
                        Function.identity(),
                        (a, b) -> a
                ));

        return visibleConnections.stream()
                .map(connection -> {
                    User buddy = otherUser(connection, userId);
                    UserProfile profile = profilesByUserId.get(buddy.getId());
                    return new BuddyConnectionResponseDTO(
                            connection.getId(),
                            buddy.getId(),
                            buddy.getUserName(),
                            buddy.getFirstName(),
                            buddy.getLastName(),
                            profile == null ? null : profile.getBio(),
                            profile == null ? null : profile.getCity(),
                            profile == null ? null : profile.getProfileImageUrl(),
                            connection.getEvent() == null ? null : connection.getEvent().getId(),
                            connection.getConnectedAt()
                    );
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<BuddyRequestResponseDTO> getReceivedRequests(String email) {
        User currentUser = findUserByEmail(email);
        return buddyRequestRepository
                .findByReceiverIdAndStatusOrderByCreatedAtDesc(currentUser.getId(), JoinRequestStatus.PENDING)
                .stream()
                .map(BuddyRequestResponseDTO::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<BuddyRequestResponseDTO> getSentRequests(String email) {
        User currentUser = findUserByEmail(email);
        return buddyRequestRepository
                .findBySenderIdAndStatusOrderByCreatedAtDesc(currentUser.getId(), JoinRequestStatus.PENDING)
                .stream()
                .map(BuddyRequestResponseDTO::from)
                .toList();
    }

    @Override
    @Transactional
    public BuddyRequestResponseDTO sendRequest(String email, SendBuddyRequestDTO request) {
        User sender = findUserByEmail(email);

        if (sender.getId().equals(request.receiverId())) {
            throw ApiException.badRequest("You cannot send a buddy request to yourself");
        }

        User receiver = userRepository.findById(request.receiverId())
                .orElseThrow(() -> ApiException.notFound("Recipient user not found"));

        if (connectionRepository.existsBetween(sender.getId(), receiver.getId())) {
            throw ApiException.conflict("You are already connected with this user");
        }

        if (buddyRequestRepository.existsPendingBetween(sender.getId(), receiver.getId(), JoinRequestStatus.PENDING)) {
            throw ApiException.conflict("A pending buddy request already exists between you and this user");
        }

        Event event = null;
        if (request.eventId() != null) {
            event = eventRepository.findById(request.eventId())
                    .orElseThrow(() -> ApiException.notFound("Event not found"));
        }

        BuddyRequest buddyRequest = BuddyRequest.builder()
                .sender(sender)
                .receiver(receiver)
                .event(event)
                .compatibilityScore(request.compatibilityScore())
                .status(JoinRequestStatus.PENDING)
                .build();

        BuddyRequest saved = buddyRequestRepository.save(buddyRequest);

        eventPublisher.publishEvent(new NotificationTriggerEvent(
                receiver.getId(),
                sender.getId(),
                NotificationType.BUDDY_REQUEST,
                "New Buddy Request",
                sender.getFirstName() + " sent you a buddy request",
                NotificationTriggerEvent.toReferenceUuid(saved.getId()),
                "BUDDY_REQUEST"
        ));

        return BuddyRequestResponseDTO.from(saved);
    }

    @Override
    @Transactional
    public BuddyRequestResponseDTO acceptRequest(String email, Long requestId) {
        User currentUser = findUserByEmail(email);
        BuddyRequest buddyRequest = findRequest(requestId);

        if (!buddyRequest.getReceiver().getId().equals(currentUser.getId())) {
            throw ApiException.forbidden("Only the recipient can accept a buddy request");
        }

        if (buddyRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending buddy requests can be accepted");
        }

        buddyRequest.setStatus(JoinRequestStatus.ACCEPTED);
        BuddyRequest saved = buddyRequestRepository.save(buddyRequest);

        User sender = buddyRequest.getSender();
        User receiver = buddyRequest.getReceiver();

        if (!connectionRepository.existsBetween(sender.getId(), receiver.getId())) {
            User user1 = sender.getId() < receiver.getId() ? sender : receiver;
            User user2 = sender.getId() < receiver.getId() ? receiver : sender;

            connectionRepository.save(Connection.builder()
                    .user1(user1)
                    .user2(user2)
                    .event(buddyRequest.getEvent())
                    .build());
        }

        eventPublisher.publishEvent(new NotificationTriggerEvent(
                sender.getId(),
                receiver.getId(),
                NotificationType.BUDDY_REQUEST_ACCEPTED,
                "Buddy Request Accepted",
                receiver.getFirstName() + " accepted your buddy request",
                NotificationTriggerEvent.toReferenceUuid(saved.getId()),
                "BUDDY_REQUEST"
        ));

        return BuddyRequestResponseDTO.from(saved);
    }

    @Override
    @Transactional
    public BuddyRequestResponseDTO rejectRequest(String email, Long requestId) {
        User currentUser = findUserByEmail(email);
        BuddyRequest buddyRequest = findRequest(requestId);

        if (!buddyRequest.getReceiver().getId().equals(currentUser.getId())) {
            throw ApiException.forbidden("Only the recipient can reject a buddy request");
        }

        if (buddyRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending buddy requests can be rejected");
        }

        buddyRequest.setStatus(JoinRequestStatus.REJECTED);
        BuddyRequest saved = buddyRequestRepository.save(buddyRequest);

        eventPublisher.publishEvent(new NotificationTriggerEvent(
                buddyRequest.getSender().getId(),
                currentUser.getId(),
                NotificationType.BUDDY_REQUEST_REJECTED,
                "Buddy Request Rejected",
                currentUser.getFirstName() + " declined your buddy request",
                NotificationTriggerEvent.toReferenceUuid(saved.getId()),
                "BUDDY_REQUEST"
        ));

        return BuddyRequestResponseDTO.from(saved);
    }

    @Override
    @Transactional
    public BuddyRequestResponseDTO cancelRequest(String email, Long requestId) {
        User currentUser = findUserByEmail(email);
        BuddyRequest buddyRequest = findRequest(requestId);

        if (!buddyRequest.getSender().getId().equals(currentUser.getId())) {
            throw ApiException.forbidden("Only the sender can cancel an outgoing buddy request");
        }

        if (buddyRequest.getStatus() != JoinRequestStatus.PENDING) {
            throw ApiException.conflict("Only pending buddy requests can be cancelled");
        }

        buddyRequest.setStatus(JoinRequestStatus.CANCELLED);
        return BuddyRequestResponseDTO.from(buddyRequestRepository.save(buddyRequest));
    }

    private BuddyRequest findRequest(Long requestId) {
        return buddyRequestRepository.findById(requestId)
                .orElseThrow(() -> ApiException.notFound("Buddy request not found"));
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static User otherUser(Connection connection, Long currentUserId) {
        return connection.getUser1().getId().equals(currentUserId)
                ? connection.getUser2()
                : connection.getUser1();
    }
}
