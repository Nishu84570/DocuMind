
package documind.controller;

import documind.service.AiReliabilityService;
import documind.service.GeminiFileService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;

import org.springframework.security.core.Authentication;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/pdf/ai")
@RequiredArgsConstructor
public class AiMetricsController {

    private final AiReliabilityService
            aiReliabilityService;

    private final GeminiFileService
            geminiFileService;

    @GetMapping("/metrics")
    public ResponseEntity<?> getMetrics(
            Authentication authentication
    ) {

        if (authentication == null ||
                !authentication.isAuthenticated()) {

            return ResponseEntity
                    .status(401)
                    .body(
                            Map.of(
                                    "message",
                                    "Authentication required."
                            )
                    );
        }

        boolean admin =
                authentication.getAuthorities()

                        .stream()

                        .anyMatch(

                                authority ->

                                        "ROLE_ADMIN".equals(
                                                authority.getAuthority()
                                        ) ||

                                        "ADMIN".equals(
                                                authority.getAuthority()
                                        )
                        );

        if (!admin) {

            return ResponseEntity
                    .status(403)
                    .body(
                            Map.of(
                                    "message",
                                    "Admin access required."
                            )
                    );
        }

        Map<String, Object> response =
                new LinkedHashMap<>();

        response.put(

                "timestamp",

                Instant.now().toString()
        );

        response.put(

                "reliability",

                aiReliabilityService.getMetrics()
        );

        response.put(

                "remotePdfCache",

                Map.of(

                        "cachedFiles",

                        geminiFileService
                                .getCachedFileCount()
                )
        );

        return ResponseEntity.ok(response);
    }
}
