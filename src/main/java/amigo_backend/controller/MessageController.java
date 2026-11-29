package amigo_backend.controller;

import amigo_backend.dto.message.ConversationResponseDTO;
import amigo_backend.dto.message.CreateConversationRequestDTO;
import amigo_backend.dto.message.MessagePageResponseDTO;
import amigo_backend.dto.message.MessageResponseDTO;
import amigo_backend.dto.message.SendMessageRequestDTO;
import amigo_backend.service.MessageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/messages")
@RequiredArgsConstructor
public class MessageController {

    private final MessageService messageService;

    @GetMapping
    public ResponseEntity<List<ConversationResponseDTO>> getConversations(Authentication authentication) {
        return ResponseEntity.ok(messageService.getConversations(authentication.getName()));
    }

    @PostMapping("/conversations")
    public ResponseEntity<ConversationResponseDTO> getOrCreateConversation(
            Authentication authentication,
            @Valid @RequestBody CreateConversationRequestDTO request
    ) {
        return ResponseEntity.ok(
                messageService.getOrCreateDuoConversation(authentication.getName(), request.recipientId())
        );
    }

    @GetMapping("/{conversationId}")
    public ResponseEntity<Map<String, Object>> getMessages(
            Authentication authentication,
            @PathVariable Long conversationId
    ) {
        return ResponseEntity.ok(
                messageService.getConversationMessages(authentication.getName(), conversationId)
        );
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> sendMessage(
            Authentication authentication,
            @Valid @RequestBody SendMessageRequestDTO request
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(messageService.sendMessage(authentication.getName(), request));
    }
}
