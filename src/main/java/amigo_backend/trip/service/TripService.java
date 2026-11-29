package amigo_backend.trip.service;

import amigo_backend.trip.dto.AddTripItemRequestDTO;
import amigo_backend.trip.dto.AddTripMemberRequestDTO;
import amigo_backend.trip.dto.CreateTripRequestDTO;
import amigo_backend.trip.dto.OpenTripDecisionRequestDTO;
import amigo_backend.trip.dto.SendTripMessageRequestDTO;
import amigo_backend.trip.dto.UndoTripRequestDTO;
import amigo_backend.trip.dto.UpdateTripItemRequestDTO;
import amigo_backend.trip.dto.UpdateTripOriginRequestDTO;
import amigo_backend.trip.dto.VoteTripDecisionRequestDTO;
import amigo_backend.trip.dto.VoteTripItemRequestDTO;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

/**
 * Trip itineraries planned by the ML trip planner. Every call is made as the
 * signed-in user (identified by the email in their token); the planner checks
 * that they are a member of the trip. Responses follow the ML API reference
 * (section 7), with booking links prepared for the app.
 */
public interface TripService {

    JsonNode createTrip(String email, CreateTripRequestDTO request);

    JsonNode getMyTrips(String email);

    JsonNode getTrip(String email, String tripId);

    JsonNode getTripVersion(String email, String tripId, int version);

    JsonNode sendMessage(String email, String tripId, SendTripMessageRequestDTO request);

    JsonNode getMessages(String email, String tripId, int after);

    JsonNode transcribeVoice(String email, String tripId, MultipartFile audio);

    JsonNode addItem(String email, String tripId, AddTripItemRequestDTO request);

    JsonNode updateItem(String email, String tripId, String itemId, UpdateTripItemRequestDTO request);

    JsonNode removeItem(String email, String tripId, String itemId, int ifVersion);

    JsonNode undo(String email, String tripId, UndoTripRequestDTO request);

    JsonNode getCosts(String email, String tripId);

    JsonNode getTimelineEvents(String email, String tripId);

    JsonNode addMember(String email, String tripId, AddTripMemberRequestDTO request);

    JsonNode updateMyOrigin(String email, String tripId, UpdateTripOriginRequestDTO request);

    JsonNode removeMember(String email, String tripId, long memberId);

    JsonNode leaveTrip(String email, String tripId);

    JsonNode voteItem(String email, String tripId, String itemId, VoteTripItemRequestDTO request);

    JsonNode openDecision(String email, String tripId, OpenTripDecisionRequestDTO request);

    JsonNode voteDecision(String email, String tripId, String decisionId, VoteTripDecisionRequestDTO request);

    JsonNode listDecisions(String email, String tripId);

    /** Erasure (account deletion or a data-erasure request): the user's trip chats and memberships. */
    JsonNode eraseMyTripData(String email);
}
