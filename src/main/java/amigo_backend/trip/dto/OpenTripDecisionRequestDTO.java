package amigo_backend.trip.dto;

import amigo_backend.trip.service.TripInputRules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Open a group decision (API reference 7.19). Which fields are needed
 * depends on {@code kind}:
 * <ul>
 *     <li>{@code variant}: nothing else (the trip must have variants)</li>
 *     <li>{@code swap}: {@code itemId} and {@code placeId}</li>
 *     <li>{@code lock} / {@code unlock}: {@code slot}</li>
 *     <li>{@code pref}: {@code changes} and/or {@code reset}</li>
 * </ul>
 */
public record OpenTripDecisionRequestDTO(

        @NotNull(message = "kind is required")
        @Pattern(regexp = "^(variant|swap|lock|unlock|pref)$",
                message = "kind must be variant, swap, lock, unlock or pref")
        String kind,

        @Pattern(regexp = TripInputRules.ID_REGEX, message = "itemId is not a valid item id")
        String itemId,

        @Pattern(regexp = TripInputRules.ID_REGEX, message = "placeId is not a valid place id")
        String placeId,

        @Pattern(regexp = TripInputRules.PLACE_SLOT_REGEX,
                message = "slot must be stay, before_show, after_show or explore")
        String slot,

        @Valid
        TripPreferencesDTO changes,

        // For "pref": preferences to set back to automatic, e.g. ["hotelMinStars"] (no star minimum).
        @Size(max = 2, message = "reset can list hotelMinStars and rooms")
        List<String> reset
) {
}
