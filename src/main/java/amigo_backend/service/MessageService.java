package amigo_backend.service;

import amigo_backend.dto.message.ConversationResponseDTO;
import amigo_backend.dto.message.MessagePageResponseDTO;
import amigo_backend.dto.message.MessageResponseDTO;
import amigo_backend.dto.message.SendMessageRequestDTO;

import java.util.List;
import java.util.Map;

public interface MessageService {

    List<ConversationResponseDTO> getConversations(String email);

    ConversationResponseDTO getOrCreateDuoConversation(String email, Long recipientId);

    Map<String, Object> getConversationMessages(String email, Long conversationOrUserId);

    Map<String, Object> sendMessage(String email, SendMessageRequestDTO request);
}
