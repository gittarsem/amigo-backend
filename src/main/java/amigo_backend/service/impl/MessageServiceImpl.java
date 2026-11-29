package amigo_backend.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.message.ConversationResponseDTO;
import amigo_backend.dto.message.SendMessageRequestDTO;
import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Conversation;
import amigo_backend.entity.ConversationMember;
import amigo_backend.entity.Message;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.NotificationType;
import amigo_backend.repository.ConnectionRepository;
import amigo_backend.repository.ConversationMemberRepository;
import amigo_backend.repository.ConversationRepository;
import amigo_backend.repository.MessageRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.MessageService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class MessageServiceImpl implements MessageService {

    private final ConversationRepository conversationRepository;
    private final ConversationMemberRepository conversationMemberRepository;
    private final MessageRepository messageRepository;
    private final ConnectionRepository connectionRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final SimpMessagingTemplate messagingTemplate;

    @Override
    @Transactional(readOnly = true)
    public List<ConversationResponseDTO> getConversations(String email) {
        User currentUser = findUserByEmail(email);
        List<Conversation> conversations = conversationRepository.findAllForUser(currentUser.getId());

        return conversations.stream()
                .map(conversation -> toConversationDTO(conversation, currentUser.getId()))
                .toList();
    }

    @Override
    @Transactional
    public ConversationResponseDTO getOrCreateDuoConversation(String email, Long recipientId) {
        User currentUser = findUserByEmail(email);
        Conversation conversation = resolveOrCreateDuoConversation(currentUser, recipientId);
        return toConversationDTO(conversation, currentUser.getId());
    }

    @Override
    @Transactional
    public Map<String, Object> getConversationMessages(String email, Long conversationOrUserId) {
        User currentUser = findUserByEmail(email);
        Conversation conversation = resolveConversationForRead(currentUser, conversationOrUserId);

        messageRepository.markIncomingAsRead(conversation.getId(), currentUser.getId());

        List<ConversationMember> members = conversationMemberRepository.findByConversationId(conversation.getId());
        User otherUser = members.stream()
                .map(ConversationMember::getUser)
                .filter(u -> !u.getId().equals(currentUser.getId()))
                .findFirst()
                .orElse(null);

        Long otherUserId = otherUser == null ? null : otherUser.getId();

        List<Map<String, Object>> msgs = messageRepository
                .findByConversationIdOrderBySentAtAsc(conversation.getId())
                .stream()
                .map(m -> {
                    boolean mine = m.getSender().getId().equals(currentUser.getId());
                    Long receiverId = mine ? otherUserId : currentUser.getId();
                    Map<String, Object> mDto = new HashMap<>();
                    mDto.put("id", String.valueOf(m.getId()));
                    mDto.put("senderId", String.valueOf(m.getSender().getId()));
                    mDto.put("receiverId", receiverId == null ? null : String.valueOf(receiverId));
                    mDto.put("body", m.getMessageText());
                    mDto.put("isMine", mine);
                    mDto.put("createdAt", m.getSentAt());
                    return mDto;
                })
                .toList();

        UserProfile otherProfile = otherUser == null
                ? null
                : userProfileRepository.findByUserId(otherUser.getId()).orElse(null);

        String otherName = otherUser == null
                ? "Amigo"
                : ((otherUser.getFirstName() + " " + (otherUser.getLastName() == null ? "" : otherUser.getLastName())).trim());

        Map<String, Object> personDto = new HashMap<>();
        personDto.put("id", otherUser == null ? null : String.valueOf(otherUser.getId()));
        personDto.put("name", otherName);
        personDto.put("userName", otherUser == null ? "" : otherUser.getUserName());
        personDto.put("avatarUrl", otherProfile != null && otherProfile.getProfileImageUrl() != null
                ? otherProfile.getProfileImageUrl()
                : "");

        Map<String, Object> response = new HashMap<>();
        response.put("conversationId", conversation.getId());
        response.put("person", personDto);
        response.put("messages", msgs);
        return response;
    }

    @Override
    @Transactional
    public Map<String, Object> sendMessage(String email, SendMessageRequestDTO request) {
        User sender = findUserByEmail(email);

        Long targetRecipientId = request.effectiveRecipientId();
        String text = request.effectiveText();

        if (text == null || text.isBlank()) {
            throw ApiException.badRequest("Message body cannot be empty");
        }
        if (request.conversationId() == null && targetRecipientId == null) {
            throw ApiException.badRequest("Provide either conversationId or personId/recipientId");
        }

        Conversation conversation = request.conversationId() != null
                ? findMemberConversation(sender.getId(), request.conversationId())
                : resolveOrCreateDuoConversation(sender, targetRecipientId);

        Message message = Message.builder()
                .conversation(conversation)
                .sender(sender)
                .messageText(text.trim())
                .read(false)
                .build();

        Message saved = messageRepository.save(message);

        List<ConversationMember> members = conversationMemberRepository.findByConversationId(conversation.getId());
        Long primaryReceiverId = targetRecipientId;

        for (ConversationMember member : members) {
            Long recipientId = member.getUser().getId();
            if (!recipientId.equals(sender.getId())) {
                if (primaryReceiverId == null) {
                    primaryReceiverId = recipientId;
                }

                eventPublisher.publishEvent(new NotificationTriggerEvent(
                        recipientId,
                        sender.getId(),
                        NotificationType.NEW_MESSAGE,
                        "New Message",
                        "You have a new message from " + sender.getFirstName(),
                        NotificationTriggerEvent.toReferenceUuid(conversation.getId()),
                        "CONVERSATION"
                ));

                Map<String, Object> wsDto = new HashMap<>();
                wsDto.put("id", String.valueOf(saved.getId()));
                wsDto.put("conversationId", conversation.getId());
                wsDto.put("senderId", String.valueOf(sender.getId()));
                wsDto.put("receiverId", String.valueOf(recipientId));
                wsDto.put("body", saved.getMessageText());
                wsDto.put("isMine", false);
                wsDto.put("createdAt", saved.getSentAt());
                messagingTemplate.convertAndSend("/topic/messages/" + recipientId, (Object) wsDto);
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("id", String.valueOf(saved.getId()));
        response.put("conversationId", conversation.getId());
        response.put("senderId", String.valueOf(sender.getId()));
        response.put("receiverId", primaryReceiverId == null ? null : String.valueOf(primaryReceiverId));
        response.put("body", saved.getMessageText());
        response.put("isMine", true);
        response.put("createdAt", saved.getSentAt());
        return response;
    }

    private Conversation resolveConversationForRead(User currentUser, Long idOrUserId) {
        if (conversationMemberRepository.existsByConversationIdAndUserId(idOrUserId, currentUser.getId())) {
            return conversationRepository.findById(idOrUserId)
                    .orElseThrow(() -> ApiException.notFound("Conversation not found"));
        }
        if (!currentUser.getId().equals(idOrUserId)
                && connectionRepository.existsBetween(currentUser.getId(), idOrUserId)) {
            return resolveOrCreateDuoConversation(currentUser, idOrUserId);
        }
        return findMemberConversation(currentUser.getId(), idOrUserId);
    }

    private Conversation resolveOrCreateDuoConversation(User sender, Long recipientId) {
        if (sender.getId().equals(recipientId)) {
            throw ApiException.badRequest("You cannot start a conversation with yourself");
        }

        User recipient = userRepository.findById(recipientId)
                .orElseThrow(() -> ApiException.notFound("Recipient user not found"));

        if (!connectionRepository.existsBetween(sender.getId(), recipient.getId())) {
            throw ApiException.forbidden("You can only message connected buddies");
        }

        Optional<Conversation> existing = conversationRepository
                .findDuoConversationBetween(sender.getId(), recipient.getId());

        if (existing.isPresent()) {
            return existing.get();
        }

        Conversation created = conversationRepository.save(Conversation.builder()
                .conversationType("DUO")
                .build());

        conversationMemberRepository.save(ConversationMember.builder()
                .id(new ConversationMember.ConversationMemberId(created.getId(), sender.getId()))
                .conversation(created)
                .user(sender)
                .build());

        conversationMemberRepository.save(ConversationMember.builder()
                .id(new ConversationMember.ConversationMemberId(created.getId(), recipient.getId()))
                .conversation(created)
                .user(recipient)
                .build());

        return created;
    }

    private Conversation findMemberConversation(Long userId, Long conversationId) {
        Conversation conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> ApiException.notFound("Conversation not found"));

        if (!conversationMemberRepository.existsByConversationIdAndUserId(conversationId, userId)) {
            throw ApiException.forbidden("You do not have access to this conversation");
        }

        return conversation;
    }

    private ConversationResponseDTO toConversationDTO(Conversation conversation, Long currentUserId) {
        List<ConversationMember> members = conversationMemberRepository.findByConversationId(conversation.getId());
        User otherUser = members.stream()
                .map(ConversationMember::getUser)
                .filter(user -> !user.getId().equals(currentUserId))
                .findFirst()
                .orElse(null);

        UserProfile otherProfile = otherUser == null
                ? null
                : userProfileRepository.findByUserId(otherUser.getId()).orElse(null);

        Message lastMessage = messageRepository
                .findTopByConversationIdOrderBySentAtDesc(conversation.getId())
                .orElse(null);

        long unreadCount = messageRepository
                .countByConversationIdAndSenderIdNotAndReadFalse(conversation.getId(), currentUserId);

        return new ConversationResponseDTO(
                conversation.getId(),
                conversation.getConversationType(),
                otherUser == null ? null : otherUser.getId(),
                otherUser == null ? null : otherUser.getUserName(),
                otherUser == null ? null : otherUser.getFirstName(),
                otherProfile == null ? null : otherProfile.getProfileImageUrl(),
                lastMessage == null ? null : lastMessage.getMessageText(),
                lastMessage == null ? null : lastMessage.getSentAt(),
                unreadCount,
                conversation.getCreatedAt()
        );
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
