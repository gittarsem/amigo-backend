package amigo_backend.recommendation.controller;

import amigo_backend.recommendation.dto.BuddyRecommendationRequestDTO;
import amigo_backend.recommendation.dto.BuddyRecommendationResponseDTO;
import amigo_backend.recommendation.service.RecommendationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService recommendationService;

    @PostMapping({
            "/api/recommendations/buddies",
            "/api/match/buddies"
    })
    public ResponseEntity<BuddyRecommendationResponseDTO> recommend(
            Authentication authentication,
            @Valid @RequestBody BuddyRecommendationRequestDTO request
    ) {

        System.out.println("API called"+request.eventId());
        return ResponseEntity.ok(
                recommendationService.recommendBuddies(
                        authentication.getName(),
                        request
                )
        );
    }
}