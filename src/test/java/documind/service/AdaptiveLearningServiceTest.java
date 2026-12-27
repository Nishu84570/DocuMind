package documind.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import documind.dto.LearningDtos.*;
import documind.repository.AdaptiveLearningRepository;

import org.junit.jupiter.api.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
class AdaptiveLearningServiceTest {

    @Autowired
    private AdaptiveLearningService service;

    @Autowired
    private AdaptiveLearningRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private AiReliabilityService reliability;

    private String email;
    private String owner;
    private String document;

    @BeforeEach
    void setup() throws Exception {

        email = "learner-test-"
                + UUID.randomUUID()
                + "@example.test";

        owner = hash(email);

        document = hash(
                UUID.randomUUID().toString()
        );

        authenticate(email);
    }

    @AfterEach
    void cleanup() {

        SecurityContextHolder.clearContext();

        jdbc.update(
                "DELETE FROM learning_quizzes WHERE owner_key = ?",
                owner
        );

        jdbc.update(
                "DELETE FROM learning_topic_progress WHERE owner_key = ?",
                owner
        );
    }

    private static String hash(
            String text
    ) throws Exception {

        return HexFormat.of().formatHex(

                MessageDigest.getInstance("SHA-256")

                        .digest(
                                text.getBytes(
                                        StandardCharsets.UTF_8
                                )
                        )
        );
    }

    private void authenticate(String user) {

        var context = SecurityContextHolder
                .createEmptyContext();

        context.setAuthentication(

                new UsernamePasswordAuthenticationToken(

                        user,

                        null,

                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_USER"
                                )
                        )
                )
        );

        SecurityContextHolder.setContext(context);
    }

    private UUID createQuiz(
            int difficulty
    ) throws Exception {

        UUID id = UUID.randomUUID();

        List<StoredQuestion> questions =
                new ArrayList<>();

        for (int i = 1; i <= 5; i++) {

            questions.add(

                    new StoredQuestion(

                            i,

                            "Test question " + i,

                            List.of(
                                    "Correct",
                                    "Wrong A",
                                    "Wrong B",
                                    "Wrong C"
                            ),

                            0,

                            "Explanation for question " + i,

                            1,

                            "A source evidence sentence."
                    )
            );
        }

        repository.insertQuiz(

                id,
                owner,
                document,
                "algorithms",
                "Algorithms",
                difficulty,
                mapper.writeValueAsString(questions)
        );

        return id;
    }

    private SubmitQuizRequest answers(
            int correctCount
    ) {

        List<Answer> answers =
                new ArrayList<>();

        for (int i = 1; i <= 5; i++) {

            answers.add(
                    new Answer(
                            i,
                            i <= correctCount ? 0 : 1
                    )
            );
        }

        return new SubmitQuizRequest(answers);
    }

    // TEST 01 — ANSWER KEY SECURITY

    @Test
    void publicQuizDoesNotExposeAnswers()
            throws Exception {

        var quiz = service.getQuiz(
                createQuiz(1)
        );

        String json = mapper.writeValueAsString(
                quiz.questions()
        );

        assertFalse(json.contains("correctIndex"));

        assertFalse(json.contains("explanation"));

        assertFalse(json.contains("evidence"));

        assertEquals(5, quiz.questions().size());
    }

    // TEST 02 — DIFFICULTY INCREASE

    @Test
    void highScoreIncreasesDifficulty()
            throws Exception {

        var result = service.submitQuiz(

                createQuiz(1),

                answers(5)
        );

        assertEquals(100, result.scorePercent());
        assertEquals(100, result.mastery());
        assertEquals(2, result.nextDifficulty());
        assertEquals(5, result.correctAnswers());

        assertTrue(
                Instant.parse(result.nextReviewAt())
                        .isAfter(Instant.now())
        );
    }

    // TEST 03 — DIFFICULTY DECREASE

    @Test
    void lowScoreDecreasesDifficultyAndUpdatesMastery()
            throws Exception {

        service.submitQuiz(
                createQuiz(1),
                answers(5)
        );

        var result = service.submitQuiz(
                createQuiz(2),
                answers(0)
        );

        assertEquals(0, result.scorePercent());
        assertEquals(65, result.mastery());
        assertEquals(1, result.nextDifficulty());
    }

    // TEST 04 — IDEMPOTENT SUBMISSION

    @Test
    void repeatedSubmissionDoesNotDoubleCount()
            throws Exception {

        UUID id = createQuiz(1);

        var first = service.submitQuiz(
                id,
                answers(5)
        );

        var retry = service.submitQuiz(
                id,
                answers(0)
        );

        assertEquals(first, retry);

        assertEquals(
                1L,
                service.dashboard(document)
                        .quizzesCompleted()
        );

        assertEquals(
                5L,
                service.dashboard(document)
                        .totalAnswers()
        );
    }

    // TEST 05 — CROSS-USER SECURITY

    @Test
    void anotherUserCannotReadOrSubmitQuiz()
            throws Exception {

        UUID id = createQuiz(1);

        authenticate(
                "another-"
                        + UUID.randomUUID()
                        + "@example.test"
        );

        var readError = assertThrows(

                ResponseStatusException.class,

                () -> service.getQuiz(id)
        );

        var submitError = assertThrows(

                ResponseStatusException.class,

                () -> service.submitQuiz(
                        id,
                        answers(5)
                )
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                readError.getStatusCode()
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                submitError.getStatusCode()
        );

        assertEquals(
                0,
                service.dashboard(document)
                        .quizzesCompleted()
        );
    }

    // TEST 06 — DUPLICATE ANSWER REJECTION

    @Test
    void duplicateAnswerRejectedWithoutUpdatingProgress()
            throws Exception {

        UUID id = createQuiz(1);

        var request = new SubmitQuizRequest(

                List.of(
                        new Answer(1, 0),
                        new Answer(1, 1)
                )
        );

        var error = assertThrows(

                ResponseStatusException.class,

                () -> service.submitQuiz(
                        id,
                        request
                )
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                error.getStatusCode()
        );

        assertEquals(
                0,
                service.dashboard(document)
                        .quizzesCompleted()
        );

        assertFalse(
                service.getQuiz(id).submitted()
        );
    }

    // TEST 07 — RESULT ACCESS BEFORE SUBMISSION

    @Test
    void resultIsUnavailableBeforeSubmission()
            throws Exception {

        UUID id = createQuiz(1);

        var error = assertThrows(

                ResponseStatusException.class,

                () -> service.getResult(id)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                error.getStatusCode()
        );
    }

    // TEST 08 — UNANSWERED QUESTION EVALUATION

    @Test
    void unansweredQuestionsAreScoredAsIncorrect()
            throws Exception {

        var result = service.submitQuiz(

                createQuiz(1),

                new SubmitQuizRequest(
                        List.of()
                )
        );

        assertEquals(0, result.scorePercent());

        assertEquals(5, result.totalQuestions());

        assertTrue(

                result.feedback().stream()

                        .allMatch(
                                item -> item.selectedIndex() == -1
                        )
        );
    }

    // TEST 09 — LEARNING ANALYTICS

    @Test
    void dashboardUsesActualPerformance()
            throws Exception {

        service.submitQuiz(
                createQuiz(1),
                answers(4)
        );

        Dashboard dashboard =
                service.dashboard(document);

        assertEquals(1L, dashboard.quizzesCompleted());
        assertEquals(4L, dashboard.correctAnswers());
        assertEquals(5L, dashboard.totalAnswers());
        assertEquals(80, dashboard.accuracy());
        assertEquals(80, dashboard.averageMastery());
        assertEquals(1, dashboard.topics().size());
    }

    // TEST 10 — MOCK GEMINI GENERATION AND QUIZ REUSE

    @Test
    void generatedQuizChecksEvidenceAndReusesActiveSession()
            throws Exception {

        DocumentRetrievalService retrieval =
                mock(DocumentRetrievalService.class);

        DocumentIndexService index =
                mock(DocumentIndexService.class);

        String source =
                "Binary search uses sorted arrays. "
                        + "Backtracking explores recursive choices. "
                        + "PostgreSQL supports full text search.";

        var chunk =
                new DocumentRetrievalService.RetrievedChunk(

                        "test-chunk",
                        0,
                        1,
                        0,
                        0,
                        source.length(),
                        source,
                        source.length(),
                        1.0
                );

        var context =
                new DocumentRetrievalService.RetrievalResult(

                        document,

                        "summarize",

                        DocumentRetrievalService
                                .RetrievalStrategy
                                .DOCUMENT_OVERVIEW,

                        List.of(),

                        List.of(chunk),

                        List.of(
                                new DocumentRetrievalService
                                        .SourceReference(1, 1)
                        ),

                        source,

                        1,

                        1,

                        source.length(),

                        1,

                        1,

                        true,

                        1
                );

        when(
                retrieval.retrieve(
                        document,
                        "summarize"
                )
        ).thenReturn(context);

        List<Map<String, Object>> generated = List.of(

                generatedQuestion(
                        "What uses sorted arrays?",
                        "Binary search",
                        "Binary search uses sorted arrays."
                ),

                generatedQuestion(
                        "What explores recursive choices?",
                        "Backtracking",
                        "Backtracking explores recursive choices."
                ),

                generatedQuestion(
                        "What supports full text search?",
                        "PostgreSQL",
                        "PostgreSQL supports full text search."
                )
        );

        String generatedJson =
                mapper.writeValueAsString(
                        Map.of("questions", generated)
                );

        String responseJson =
                mapper.writeValueAsString(

                        Map.of(

                                "candidates",

                                List.of(
                                        Map.of(

                                                "finishReason",
                                                "STOP",

                                                "content",

                                                Map.of(
                                                        "parts",

                                                        List.of(
                                                                Map.of(
                                                                        "text",
                                                                        generatedJson
                                                                )
                                                        )
                                                )
                                        )
                                )
                        )
                );

        RestClient.Builder builder =
                RestClient.builder()

                        .baseUrl(
                                "https://gemini.example.test/v1beta"
                        );

        MockRestServiceServer server =
                MockRestServiceServer

                        .bindTo(builder)

                        .build();

        server.expect(

                requestTo(
                        "https://gemini.example.test/v1beta/models/test-model:generateContent"
                )

        ).andRespond(

                withSuccess(
                        responseJson,
                        MediaType.APPLICATION_JSON
                )
        );

        AdaptiveLearningService testService =
                new AdaptiveLearningService(

                        repository,
                        retrieval,
                        index,
                        reliability,
                        builder.build(),
                        mapper,
                        "test-model",
                        "fallback-model"
                );

        Quiz quiz = testService.startQuiz(

                new StartQuizRequest(
                        document,
                        null
                )
        );

        Quiz reused = testService.startQuiz(

                new StartQuizRequest(
                        document,
                        null
                )
        );

        assertEquals(
                3,
                quiz.questions().size()
        );

        assertEquals(
                quiz.quizId(),
                reused.quizId()
        );

        server.verify();
    }

    private Map<String, Object> generatedQuestion(

            String question,

            String answer,

            String evidence

    ) {

        return Map.of(

                "question",
                question,

                "options",
                List.of(
                        answer,
                        "Distractor A",
                        "Distractor B",
                        "Distractor C"
                ),

                "correctIndex",
                0,

                "explanation",
                evidence,

                "pageNumber",
                1,

                "evidence",
                evidence
        );
    }
}