
package documind.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class GeminiPerformanceConfig {

    private final String chatThinkingLevel;

    private final String quizThinkingLevel;

    private final String hardQuizThinkingLevel;

    private final int legacyThinkingBudget;

    public GeminiPerformanceConfig(

            @Value("${gemini.performance.chat-thinking:LOW}")
            String chatThinkingLevel,

            @Value("${gemini.performance.quiz-thinking:LOW}")
            String quizThinkingLevel,

            @Value("${gemini.performance.hard-quiz-thinking:MEDIUM}")
            String hardQuizThinkingLevel,

            @Value("${gemini.thinking-budget:-1}")
            int legacyThinkingBudget

    ) {

        this.chatThinkingLevel =
                normalizeLevel(chatThinkingLevel);

        this.quizThinkingLevel =
                normalizeLevel(quizThinkingLevel);

        this.hardQuizThinkingLevel =
                normalizeLevel(hardQuizThinkingLevel);

        this.legacyThinkingBudget =
                legacyThinkingBudget;
    }

    public Map<String, Object> configure(

            String model,

            Map<String, Object> originalConfig,

            boolean quiz,

            boolean hardQuiz

    ) {

        Map<String, Object> config =
                new LinkedHashMap<>(originalConfig);

        config.remove("thinkingConfig");

        if (model == null || model.isBlank()) {

            return config;
        }

        String normalizedModel =
                model.toLowerCase(Locale.ROOT);

        String level = quiz

                ? hardQuiz

                    ? hardQuizThinkingLevel

                    : quizThinkingLevel

                : chatThinkingLevel;

        /*
         * New generation Gemini models
         */

        if (normalizedModel.startsWith("gemini-3.") ||

                normalizedModel.startsWith("gemini-4-")) {

            if ("MINIMAL".equals(level) &&

                    (normalizedModel.startsWith("gemini-4-") ||

                     normalizedModel.startsWith("gemini-3.8-") ||

                     normalizedModel.contains("pro"))) {

                level = "LOW";
            }

            config.put(

                    "thinkingConfig",

                    Map.of(
                            "thinkingLevel",
                            level
                    )
            );

            return config;
        }

        /*
         * Legacy Gemini Flash models.
         *
         * Avoid obsolete thinking budgets after
         * provider-side model migration.
         */

        if (normalizedModel.startsWith("gemini-2.5-flash") &&

                legacyThinkingBudget >= 0 &&

                java.time.Instant.now().isBefore(

                        java.time.Instant.parse(
                                "2026-12-01T00:00:00Z"
                        )
                )) {

            int budget = hardQuiz

                    ? Math.max(
                            1024,
                            legacyThinkingBudget
                    )

                    : legacyThinkingBudget;

            config.put(

                    "thinkingConfig",

                    Map.of(
                            "thinkingBudget",
                            budget
                    )
            );
        }

        /*
         * Unknown aliases retain provider defaults.
         */

        return config;
    }

    private String normalizeLevel(
            String value
    ) {

        String normalized =

                value == null

                        ? "LOW"

                        : value.trim()
                                .toUpperCase(Locale.ROOT);

        if (!Set.of(

                "MINIMAL",

                "LOW",

                "MEDIUM",

                "HIGH"

        ).contains(normalized)) {

            throw new IllegalArgumentException(

                    "Invalid Gemini thinking level: " +

                    normalized
            );
        }

        return normalized;
    }
}
