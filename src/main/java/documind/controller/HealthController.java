package documind.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public ResponseEntity<Map<String, String>> health() {

        try {

            Integer result = jdbc.queryForObject(
                    "SELECT 1",
                    Integer.class
            );

            if (Integer.valueOf(1).equals(result)) {

                return ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(Map.of("status", "UP"));
            }

        } catch (DataAccessException ignored) {

            // Never expose database credentials
            // or internal exception details.
        }

        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .cacheControl(CacheControl.noStore())
                .body(Map.of("status", "DOWN"));
    }
}