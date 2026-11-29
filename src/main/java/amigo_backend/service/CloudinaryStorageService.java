package amigo_backend.service;

import amigo_backend.common.exception.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

@Slf4j
@Service
public class CloudinaryStorageService {

    private static final long MAX_IMAGE_BYTES = 5 * 1024 * 1024L;

    private final String cloudName;
    private final String apiKey;
    private final String apiSecret;

    public CloudinaryStorageService(
            @Value("${cloudinary.cloud-name:}") String cloudName,
            @Value("${cloudinary.api-key:}") String apiKey,
            @Value("${cloudinary.api-secret:}") String apiSecret
    ) {
        this.cloudName = cloudName;
        this.apiKey = apiKey;
        this.apiSecret = apiSecret;
    }

    public record UploadResult(String secureUrl, String publicId) {
    }

    public UploadResult uploadImage(MultipartFile file, String folder, String publicId) {
        validateImageFile(file);

        if (cloudName.isBlank() || apiKey.isBlank() || apiSecret.isBlank()) {
            throw new IllegalStateException("Cloudinary image storage is not configured");
        }

        long timestamp = Instant.now().getEpochSecond();
        String toSign = "folder=" + folder + "&public_id=" + publicId + "&timestamp=" + timestamp + apiSecret;
        String signature = sha1Hex(toSign);

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw ApiException.badRequest("Failed to read uploaded image");
        }

        String originalFilename = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "image.jpg"
                : file.getOriginalFilename();

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return originalFilename;
            }
        });
        body.add("api_key", apiKey);
        body.add("timestamp", String.valueOf(timestamp));
        body.add("folder", folder);
        body.add("public_id", publicId);
        body.add("signature", signature);

        JsonNode response = RestClient.create()
                .post()
                .uri("https://api.cloudinary.com/v1_1/" + cloudName + "/image/upload")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        if (response == null || response.path("secure_url").asText("").isBlank()) {
            throw new IllegalStateException("Cloudinary did not return a secure_url");
        }

        return new UploadResult(
                response.path("secure_url").asText(),
                response.path("public_id").asText(folder + "/" + publicId)
        );
    }

    public void deleteImage(String publicId) {
        if (publicId == null || publicId.isBlank()
                || cloudName.isBlank() || apiKey.isBlank() || apiSecret.isBlank()) {
            return;
        }

        try {
            long timestamp = Instant.now().getEpochSecond();
            String toSign = "public_id=" + publicId + "&timestamp=" + timestamp + apiSecret;
            String signature = sha1Hex(toSign);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("public_id", publicId);
            body.add("api_key", apiKey);
            body.add("timestamp", String.valueOf(timestamp));
            body.add("signature", signature);

            RestClient.create()
                    .post()
                    .uri("https://api.cloudinary.com/v1_1/" + cloudName + "/image/destroy")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RuntimeException ex) {
            log.warn("Failed to delete Cloudinary image publicId={}: {}", publicId, ex.getMessage());
        }
    }

    public static void validateImageFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Image file is required");
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw ApiException.badRequest("Image file must be at most 5 MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw ApiException.badRequest("Only image files are allowed");
        }
    }

    private static String sha1Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-1 unavailable", ex);
        }
    }
}
