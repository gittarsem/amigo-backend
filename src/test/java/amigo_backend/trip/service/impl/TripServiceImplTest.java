package amigo_backend.trip.service.impl;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.Event;
import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.repository.ConnectionRepository;
import amigo_backend.repository.UserProfileRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.EventService;
import amigo_backend.trip.client.MlTripClient;
import amigo_backend.trip.client.TripPlannerException;
import amigo_backend.trip.dto.AddTripMemberRequestDTO;
import amigo_backend.trip.dto.CreateTripRequestDTO;
import amigo_backend.trip.dto.OpenTripDecisionRequestDTO;
import amigo_backend.trip.dto.TripMemberRequestDTO;
import amigo_backend.trip.dto.TripPreferencesDTO;
import amigo_backend.trip.dto.UpdateTripItemRequestDTO;
import amigo_backend.trip.service.TripLinkRewriter;
import amigo_backend.trip.service.TripRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripServiceImplTest {

    private static final String EMAIL = "riya@example.com";
    private static final String TRIP_ID = "21aa3e2ba229";

    @Mock
    private MlTripClient mlTripClient;

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserProfileRepository userProfileRepository;

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private EventService eventService;

    @Captor
    private ArgumentCaptor<Map<String, Object>> body;

    private TripServiceImpl service;

    private final User riya = user(7L, "Riya");
    private final User arjun = user(8L, "Arjun");
    private final User meera = user(9L, "Meera");

    @BeforeEach
    void setUp() {
        service = service(new TripRateLimiter(100, 100, 1_000, 100, DataSize.ofGigabytes(1), 4));
    }

    private TripServiceImpl service(TripRateLimiter limiter) {
        return new TripServiceImpl(
                mlTripClient,
                new TripLinkRewriter("https://ml.example.com"),
                limiter,
                userRepository,
                userProfileRepository,
                connectionRepository,
                eventService,
                4
        );
    }

    // ---- limits ----------------------------------------------------------------------------------

    @Test
    void tripCreationIsLimitedPerUserAndAFailedCreationIsNotCounted() {

        TripServiceImpl limited = service(new TripRateLimiter(1, 10, 100, 10, DataSize.ofMegabytes(50), 2));
        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        when(mlTripClient.createTrip(any()))
                .thenThrow(new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, "ML_HTTP_503", "down"))
                .thenReturn(json("{\"trip_id\": \"t\", \"trip\": {}}"));
        CreateTripRequestDTO request = new CreateTripRequestDTO(9001L, "Pune", null, null);

        assertThat(catchThrowableOfType(TripPlannerException.class, () -> limited.createTrip(EMAIL, request)))
                .isNotNull();
        limited.createTrip(EMAIL, request);

        ApiException third = catchThrowableOfType(ApiException.class, () -> limited.createTrip(EMAIL, request));
        assertThat(third.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        verify(mlTripClient, org.mockito.Mockito.times(2)).createTrip(any());
    }

    @Test
    void voiceSlotsAreGivenBackAfterEachRecording() {

        TripServiceImpl oneAtATime = service(new TripRateLimiter(10, 10, 100, 10, DataSize.ofMegabytes(50), 1));
        signedIn(riya);
        when(mlTripClient.transcribe(eq(TRIP_ID), eq(7L), any(), anyString(), any()))
                .thenThrow(new TripPlannerException(HttpStatus.BAD_GATEWAY, "ML_HTTP_502", "voice failed"))
                .thenReturn(json("{\"text\": \"hi\"}"));

        assertThat(catchThrowableOfType(TripPlannerException.class, () -> oneAtATime.transcribeVoice(EMAIL, TRIP_ID,
                new MockMultipartFile("audio", "a.webm", "audio/webm", new byte[]{1})))).isNotNull();

        JsonNode text = oneAtATime.transcribeVoice(EMAIL, TRIP_ID,
                new MockMultipartFile("audio", "a.webm", "audio/webm", new byte[]{1}));

        assertThat(text.path("text").asString()).isEqualTo("hi");
    }

    @Test
    void distancesAreRoundedSoSimilarRequestsShareTheDraftCache() {

        assertThat(new TripPreferencesDTO(null, null, 5.01, null, null, null, null, null, null).toMlPreferences())
                .containsEntry("max_distance_km", 5.0);
        assertThat(new TripPreferencesDTO(null, null, 5.3, null, null, null, null, null, null).toMlPreferences())
                .containsEntry("max_distance_km", 5.5);
    }

    // ---- create ----------------------------------------------------------------------------------

    @Test
    void createTripSendsTheSignedInUserAndValidatedMembers() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).title("Show").build());
        profileCity(riya, "Pune");
        profileCity(meera, "Delhi");
        when(userRepository.findAllById(any())).thenReturn(List.of(arjun, meera));
        when(connectionRepository.existsBetween(7L, 8L)).thenReturn(true);
        when(connectionRepository.existsBetween(7L, 9L)).thenReturn(true);
        when(mlTripClient.createTrip(any())).thenReturn(json("""
                {"trip_id": "21aa3e2ba229", "job_id": "2d31a169dbda",
                 "trip": {"items": [{"item_id": "a", "book": [{"provider": "booking",
                   "url": "https://www.booking.com/x", "tracked_url": "/v1/go?url=x&trip_id=21aa3e2ba229"}]}]}}
                """));

        CreateTripRequestDTO request = new CreateTripRequestDTO(
                9001L,
                null,
                List.of(
                        new TripMemberRequestDTO(8L, "Bengaluru"),
                        new TripMemberRequestDTO(9L, null),
                        new TripMemberRequestDTO(7L, "Somewhere")
                ),
                new TripPreferencesDTO("premium", null, null, true, List.of("museum", " street  food "), null, 1,
                        null, "hinglish")
        );

        JsonNode response = service.createTrip(EMAIL, request);

        verify(mlTripClient).createTrip(body.capture());
        assertThat(body.getValue()).containsExactly(
                Map.entry("event_id", 9001L),
                Map.entry("user_id", 7L),
                Map.entry("origin_city", "Pune"),
                Map.entry("first_name", "Riya"),
                Map.entry("members", List.of(
                        Map.of("user_id", 8L, "origin_city", "Bengaluru", "first_name", "Arjun"),
                        Map.of("user_id", 9L, "origin_city", "Delhi", "first_name", "Meera")
                )),
                Map.entry("prefs", Map.of(
                        "budget_band", "premium",
                        "veg_only", true,
                        "interests", List.of("museum", "street food"),
                        "extra_days", 1,
                        "lang", "hinglish"
                ))
        );

        assertThat(response.path("trip").path("items").path(0).path("book").path(0).path("tracked_url").asString())
                .isEqualTo("https://ml.example.com/v1/go?url=x&trip_id=21aa3e2ba229&user_id=7");
    }

    @Test
    void createTripRejectsPeopleTheCreatorIsNotConnectedWith() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        when(userRepository.findAllById(any())).thenReturn(List.of(arjun));
        when(connectionRepository.existsBetween(7L, 8L)).thenReturn(false);

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.createTrip(EMAIL,
                new CreateTripRequestDTO(9001L, "Pune", List.of(new TripMemberRequestDTO(8L, "Delhi")), null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(mlTripClient, never()).createTrip(any());
    }

    @Test
    void createTripRejectsUnknownMembers() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        when(userRepository.findAllById(any())).thenReturn(List.of());

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.createTrip(EMAIL,
                new CreateTripRequestDTO(9001L, "Pune", List.of(new TripMemberRequestDTO(404L, "Delhi")), null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(mlTripClient, never()).createTrip(any());
    }

    @Test
    void createTripCapsTheGroupSize() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());

        List<TripMemberRequestDTO> four = List.of(
                new TripMemberRequestDTO(8L, "Delhi"),
                new TripMemberRequestDTO(9L, "Delhi"),
                new TripMemberRequestDTO(10L, "Delhi"),
                new TripMemberRequestDTO(11L, "Delhi")
        );

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.createTrip(EMAIL, new CreateTripRequestDTO(9001L, "Pune", four, null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getMessage()).contains("at most 4 members");
        verifyNoInteractions(mlTripClient, connectionRepository);
    }

    @Test
    void createTripRejectsTheSameMemberTwice() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.createTrip(EMAIL,
                new CreateTripRequestDTO(9001L, "Pune", List.of(
                        new TripMemberRequestDTO(8L, "Delhi"),
                        new TripMemberRequestDTO(8L, "Goa")), null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void createTripNeedsACityToTravelFrom() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        when(userProfileRepository.findByUserId(7L)).thenReturn(Optional.empty());

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.createTrip(EMAIL, new CreateTripRequestDTO(9001L, " ", null, null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getMessage()).contains("originCity");
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void createTripIgnoresAProfileCityThatIsNotACityName() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        profileCity(riya, "call me 9876543210");

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.createTrip(EMAIL, new CreateTripRequestDTO(9001L, null, null, null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void createTripStopsWhenTheEventCannotBePlanned() {

        signedIn(riya);
        when(eventService.getRecommendableEvent(9001L)).thenThrow(ApiException.conflict("This event has already ended"));

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.createTrip(EMAIL, new CreateTripRequestDTO(9001L, "Pune", null, null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void namesThatLookLikePhoneNumbersAreNotSentToThePlanner() {

        signedIn(user(7L, "98765 43210"));
        when(eventService.getRecommendableEvent(9001L)).thenReturn(Event.builder().id(9001L).build());
        when(mlTripClient.createTrip(any())).thenReturn(json("{\"trip_id\": \"t\", \"trip\": {}}"));

        service.createTrip(EMAIL, new CreateTripRequestDTO(9001L, "Pune", null, null));

        verify(mlTripClient).createTrip(body.capture());
        assertThat(body.getValue()).containsEntry("first_name", "");
        assertThat(body.getValue()).doesNotContainKeys("members", "prefs");
    }

    // ---- reads and identity ----------------------------------------------------------------------

    @Test
    void aMalformedTripIdIsRejectedBeforeAnythingElse() {

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.getTrip(EMAIL, "../users/5"));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(userRepository, mlTripClient);
    }

    @Test
    void readsAreMadeAsTheSignedInUser() {

        signedIn(riya);
        when(mlTripClient.getTrip(TRIP_ID, 7L)).thenReturn(json("{\"trip_id\": \"21aa3e2ba229\", \"items\": []}"));

        JsonNode trip = service.getTrip(EMAIL, TRIP_ID);

        assertThat(trip.path("trip_id").asString()).isEqualTo(TRIP_ID);
    }

    @Test
    void anUnknownSignedInUserIsNotFound() {

        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.getMyTrips(EMAIL));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        verifyNoInteractions(mlTripClient);
    }

    // ---- card actions ----------------------------------------------------------------------------

    @Test
    void movingAnItemNeedsSomethingToChange() {

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.updateItem(EMAIL, TRIP_ID, "i1",
                new UpdateTripItemRequestDTO(3, null, null, null)));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void movingAnItemSendsOnlyTheFieldsThatChange() {

        signedIn(riya);
        when(mlTripClient.updateItem(eq(TRIP_ID), eq("i1"), any())).thenReturn(json("{\"trip\": {}}"));

        service.updateItem(EMAIL, TRIP_ID, "i1", new UpdateTripItemRequestDTO(3, null, 1, "13:00"));

        verify(mlTripClient).updateItem(eq(TRIP_ID), eq("i1"), body.capture());
        assertThat(body.getValue()).containsExactly(
                Map.entry("user_id", 7L),
                Map.entry("if_version", 3),
                Map.entry("day", 1),
                Map.entry("start", "13:00")
        );
    }

    @Test
    void removingAnItemPassesTheVersionTheUserSaw() {

        signedIn(riya);
        when(mlTripClient.removeItem(TRIP_ID, "i1", 7L, 3)).thenReturn(json("{\"trip\": {}}"));

        service.removeItem(EMAIL, TRIP_ID, "i1", 3);

        verify(mlTripClient).removeItem(TRIP_ID, "i1", 7L, 3);
    }

    // ---- members ---------------------------------------------------------------------------------

    @Test
    void addingAMemberNeedsAConnection() {

        signedIn(riya);
        when(userRepository.findById(8L)).thenReturn(Optional.of(arjun));
        when(connectionRepository.existsBetween(7L, 8L)).thenReturn(false);

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.addMember(EMAIL, TRIP_ID, new AddTripMemberRequestDTO(8L, "Delhi")));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void addingAMemberToAFullTripIsRefused() {

        signedIn(riya);
        when(userRepository.findById(8L)).thenReturn(Optional.of(arjun));
        when(connectionRepository.existsBetween(7L, 8L)).thenReturn(true);
        when(mlTripClient.getTrip(TRIP_ID, 7L)).thenReturn(json(
                "{\"members\": [{\"user_id\": 7}, {\"user_id\": 9}, {\"user_id\": 10}, {\"user_id\": 11}]}"));

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> service.addMember(EMAIL, TRIP_ID, new AddTripMemberRequestDTO(8L, "Delhi")));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        verify(mlTripClient, never()).addMember(anyString(), any());
    }

    @Test
    void addingAMemberSendsTheirNameAndProfileCityFromTheDatabase() {

        signedIn(riya);
        when(userRepository.findById(8L)).thenReturn(Optional.of(arjun));
        when(connectionRepository.existsBetween(7L, 8L)).thenReturn(true);
        profileCity(arjun, "Bengaluru");
        when(mlTripClient.getTrip(TRIP_ID, 7L)).thenReturn(json("{\"members\": [{\"user_id\": 7}]}"));
        when(mlTripClient.addMember(eq(TRIP_ID), any())).thenReturn(json("{\"trip\": {}}"));

        service.addMember(EMAIL, TRIP_ID, new AddTripMemberRequestDTO(8L, null));

        verify(mlTripClient).addMember(eq(TRIP_ID), body.capture());
        assertThat(body.getValue()).containsExactly(
                Map.entry("user_id", 7L),
                Map.entry("member", Map.of("user_id", 8L, "origin_city", "Bengaluru", "first_name", "Arjun"))
        );
    }

    @Test
    void leavingATripRemovesTheSignedInUser() {

        signedIn(riya);
        when(mlTripClient.removeMember(TRIP_ID, 7L, 7L)).thenReturn(json("{\"trip\": {}}"));

        service.leaveTrip(EMAIL, TRIP_ID);

        verify(mlTripClient).removeMember(TRIP_ID, 7L, 7L);
    }

    // ---- decisions -------------------------------------------------------------------------------

    @Test
    void decisionPayloadsFollowTheKind() {

        signedIn(riya);
        when(mlTripClient.openDecision(eq(TRIP_ID), any())).thenReturn(json("{\"decision_id\": \"d1\"}"));

        service.openDecision(EMAIL, TRIP_ID, new OpenTripDecisionRequestDTO("swap", "i1", "n123", null, null, null));
        service.openDecision(EMAIL, TRIP_ID, new OpenTripDecisionRequestDTO("lock", null, null, "stay", null, null));
        service.openDecision(EMAIL, TRIP_ID, new OpenTripDecisionRequestDTO("pref", null, null, null,
                new TripPreferencesDTO("budget", null, null, null, null, null, null, null, null), null));
        service.openDecision(EMAIL, TRIP_ID, new OpenTripDecisionRequestDTO("pref", null, null, null, null,
                List.of("hotelMinStars")));

        verify(mlTripClient, org.mockito.Mockito.times(4)).openDecision(eq(TRIP_ID), body.capture());

        Map<String, Object> resetToAutomatic = new java.util.HashMap<>();
        resetToAutomatic.put("hotel_min_stars", null);

        assertThat(body.getAllValues()).extracting(value -> value.get("payload")).containsExactly(
                Map.of("item_id", "i1", "place_id", "n123"),
                Map.of("slot", "stay"),
                Map.of("changes", Map.of("budget_band", "budget")),
                Map.of("changes", resetToAutomatic)
        );
    }

    @Test
    void incompleteDecisionsAreRejected() {

        ApiException lock = catchThrowableOfType(ApiException.class, () -> service.openDecision(EMAIL, TRIP_ID,
                new OpenTripDecisionRequestDTO("lock", null, null, null, null, null)));
        ApiException pref = catchThrowableOfType(ApiException.class, () -> service.openDecision(EMAIL, TRIP_ID,
                new OpenTripDecisionRequestDTO("pref", null, null, null, null, null)));
        ApiException unknownReset = catchThrowableOfType(ApiException.class, () -> service.openDecision(EMAIL,
                TRIP_ID, new OpenTripDecisionRequestDTO("pref", null, null, null, null, List.of("budgetBand"))));
        ApiException changedAndReset = catchThrowableOfType(ApiException.class, () -> service.openDecision(EMAIL,
                TRIP_ID, new OpenTripDecisionRequestDTO("pref", null, null, null,
                        new TripPreferencesDTO(null, 4, null, null, null, null, null, null, null),
                        List.of("hotelMinStars"))));

        assertThat(lock.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(pref.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(unknownReset.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(changedAndReset.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mlTripClient);
    }

    // ---- voice -----------------------------------------------------------------------------------

    @Test
    void voiceStripsCodecParametersAndUsesASafeFileName() {

        signedIn(riya);
        byte[] audio = {1, 2, 3};
        when(mlTripClient.transcribe(eq(TRIP_ID), eq(7L), any(), anyString(), any()))
                .thenReturn(json("{\"text\": \"hi\"}"));

        service.transcribeVoice(EMAIL, TRIP_ID,
                new MockMultipartFile("audio", "../../etc/passwd.webm", "audio/webm;codecs=opus", audio));

        verify(mlTripClient).transcribe(TRIP_ID, 7L, audio, "voice.webm", new MediaType("audio", "webm"));
    }

    @Test
    void voiceRejectsFilesThatAreNotAudio() {

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.transcribeVoice(EMAIL, TRIP_ID,
                new MockMultipartFile("audio", "x.png", "image/png", new byte[]{1})));

        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(mlTripClient);
    }

    @Test
    void voiceRejectsRecordingsOverTenMegabytes() {

        byte[] tooBig = new byte[(int) TripServiceImpl.MAX_AUDIO_BYTES + 1];

        ApiException error = catchThrowableOfType(ApiException.class, () -> service.transcribeVoice(EMAIL, TRIP_ID,
                new MockMultipartFile("audio", "a.webm", "audio/webm", tooBig)));

        assertThat(error.getStatus().value()).isEqualTo(413);
        verifyNoInteractions(mlTripClient);
    }

    // ---- erasure ---------------------------------------------------------------------------------

    @Test
    void erasureOnlyEverTargetsTheSignedInUser() {

        signedIn(riya);
        when(mlTripClient.eraseUser(anyLong()))
                .thenReturn(json("{\"messages_deleted\": 12, \"memberships_removed\": 2}"));

        JsonNode result = service.eraseMyTripData(EMAIL);

        verify(mlTripClient).eraseUser(7L);
        assertThat(result.path("messages_deleted").asInt()).isEqualTo(12);
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private void signedIn(User user) {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
    }

    private void profileCity(User user, String city) {
        when(userProfileRepository.findByUserId(user.getId()))
                .thenReturn(Optional.of(UserProfile.builder().user(user).city(city).build()));
    }

    private static User user(Long id, String firstName) {
        return User.builder()
                .id(id)
                .email(firstName.toLowerCase().replace(' ', '.') + "@example.com")
                .userName("user" + id)
                .password("not-used")
                .firstName(firstName)
                .build();
    }

    private static JsonNode json(String text) {
        return JsonMapper.shared().readTree(text);
    }
}
