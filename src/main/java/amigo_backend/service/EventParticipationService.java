package amigo_backend.service;

import amigo_backend.dto.event.EventJoinRequestResponseDTO;
import amigo_backend.dto.event.EventParticipantResponseDTO;
import amigo_backend.dto.event.EventParticipantsResponseDTO;
import amigo_backend.dto.event.EventResponseDTO;
import amigo_backend.entity.Event;

import java.util.List;

public interface EventParticipationService {

    EventParticipantResponseDTO joinEvent(String email, Long eventId);

    void leaveEvent(String email, Long eventId);

    EventJoinRequestResponseDTO requestToJoin(String email, Long eventId);

    List<EventJoinRequestResponseDTO> getJoinRequests(String email, Long eventId);

    EventJoinRequestResponseDTO acceptJoinRequest(String email, Long eventId, Long requestId);

    EventJoinRequestResponseDTO rejectJoinRequest(String email, Long eventId, Long requestId);

    EventJoinRequestResponseDTO cancelJoinRequest(String email, Long eventId, Long requestId);

    List<EventResponseDTO> getMyParticipatingEvents(String email);

    EventParticipantsResponseDTO getEventParticipants(String email, Long eventId);

    void addCreatorAsParticipant(Event event);
}
