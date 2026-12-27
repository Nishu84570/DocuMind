package documind.repository;

import documind.dto.LearningDtos.TopicProgress;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AdaptiveLearningRepository {

    private final JdbcTemplate jdbc;

    public AdaptiveLearningRepository(
            JdbcTemplate jdbc
    ) {
        this.jdbc = jdbc;
    }

    // ==========================================
    // INTERNAL QUIZ RECORD
    // ==========================================

    public record QuizRow(
            UUID quizId,
            String ownerKey,
            String documentId,
            String topicKey,
            String topic,
            int difficulty,
            String questionsJson,
            String resultJson,
            Instant createdAt,
            Instant submittedAt
    ) {}

    private static Instant instant(
            Timestamp timestamp
    ) {
        return timestamp == null
                ? null
                : timestamp.toInstant();
    }

    private static final RowMapper<QuizRow> QUIZ =
            (rs, n) -> new QuizRow(

                    rs.getObject("quiz_id", UUID.class),

                    rs.getString("owner_key"),

                    rs.getString("document_id"),

                    rs.getString("topic_key"),

                    rs.getString("topic"),

                    rs.getInt("difficulty"),

                    rs.getString("questions_json"),

                    rs.getString("result_json"),

                    instant(rs.getTimestamp("created_at")),

                    instant(rs.getTimestamp("submitted_at"))
            );

    private static final RowMapper<TopicProgress> PROGRESS =
            (rs, n) -> new TopicProgress(

                    rs.getString("document_id"),

                    rs.getString("topic"),

                    rs.getInt("mastery"),

                    rs.getInt("difficulty"),

                    rs.getInt("quizzes_completed"),

                    rs.getLong("correct_answers"),

                    rs.getLong("total_answers"),

                    instant(rs.getTimestamp("last_practiced_at")),

                    instant(rs.getTimestamp("next_review_at"))
            );

    // ==========================================
    // FIND ACTIVE QUIZ
    // ==========================================

    public Optional<QuizRow> findActive(
            String owner,
            String document,
            String topicKey
    ) {

        return jdbc.query(
                """
                SELECT *
                FROM learning_quizzes
                WHERE owner_key = ?
                  AND document_id = ?
                  AND topic_key = ?
                  AND submitted_at IS NULL

                ORDER BY created_at DESC
                LIMIT 1
                """,
                QUIZ,
                owner,
                document,
                topicKey
        ).stream().findFirst();
    }

    // ==========================================
    // FIND OWNER-SCOPED QUIZ
    // ==========================================

    public Optional<QuizRow> findQuiz(
            String owner,
            UUID quizId,
            boolean lock
    ) {

        String sql = """
                SELECT *
                FROM learning_quizzes
                WHERE owner_key = ?
                  AND quiz_id = ?
                """;

        if (lock) {
            sql += " FOR UPDATE";
        }

        return jdbc.query(
                sql,
                QUIZ,
                owner,
                quizId
        ).stream().findFirst();
    }

    // ==========================================
    // CREATE QUIZ
    // ==========================================

    public void insertQuiz(
            UUID id,
            String owner,
            String document,
            String topicKey,
            String topic,
            int difficulty,
            String questionsJson
    ) {

        jdbc.update(
                """
                INSERT INTO learning_quizzes (

                    quiz_id,
                    owner_key,
                    document_id,
                    topic_key,
                    topic,
                    difficulty,
                    questions_json

                ) VALUES (?, ?, ?, ?, ?, ?, ?)

                ON CONFLICT (
                    owner_key,
                    document_id,
                    topic_key
                )
                WHERE submitted_at IS NULL
                DO NOTHING
                """,

                id,
                owner,
                document,
                topicKey,
                topic,
                difficulty,
                questionsJson
        );
    }

    // ==========================================
    // GET TOPIC PROGRESS
    // ==========================================

    public Optional<TopicProgress> findProgress(
            String owner,
            String document,
            String topicKey
    ) {

        return jdbc.query(
                """
                SELECT *
                FROM learning_topic_progress

                WHERE owner_key = ?
                  AND document_id = ?
                  AND topic_key = ?
                """,
                PROGRESS,
                owner,
                document,
                topicKey

        ).stream().findFirst();
    }

    // ==========================================
    // TRANSACTIONAL TOPIC LOCK
    // ==========================================

    public TopicProgress lockProgress(
            String owner,
            String document,
            String topicKey,
            String topic
    ) {

        jdbc.update(
                """
                INSERT INTO learning_topic_progress (
                    owner_key,
                    document_id,
                    topic_key,
                    topic
                ) VALUES (?, ?, ?, ?)

                ON CONFLICT (
                    owner_key,
                    document_id,
                    topic_key
                ) DO NOTHING
                """,

                owner,
                document,
                topicKey,
                topic
        );

        return jdbc.query(
                """
                SELECT *
                FROM learning_topic_progress

                WHERE owner_key = ?
                  AND document_id = ?
                  AND topic_key = ?

                FOR UPDATE
                """,

                PROGRESS,
                owner,
                document,
                topicKey

        ).stream().findFirst().orElseThrow();
    }

    // ==========================================
    // UPDATE STUDENT PROGRESS
    // ==========================================

    public void updateProgress(
            QuizRow quiz,
            int mastery,
            int difficulty,
            int correct,
            int total,
            Instant practiced,
            Instant nextReview
    ) {

        jdbc.update(
                """
                UPDATE learning_topic_progress

                SET mastery = ?,

                    difficulty = ?,

                    quizzes_completed =
                        quizzes_completed + 1,

                    correct_answers =
                        correct_answers + ?,

                    total_answers =
                        total_answers + ?,

                    last_practiced_at = ?,

                    next_review_at = ?

                WHERE owner_key = ?
                  AND document_id = ?
                  AND topic_key = ?
                """,

                mastery,
                difficulty,
                correct,
                total,
                Timestamp.from(practiced),
                Timestamp.from(nextReview),
                quiz.ownerKey(),
                quiz.documentId(),
                quiz.topicKey()
        );
    }

    // ==========================================
    // FINISH QUIZ
    // ==========================================

    public void finishQuiz(
            QuizRow quiz,
            String resultJson,
            Instant submitted
    ) {

        int updated = jdbc.update(
                """
                UPDATE learning_quizzes

                SET result_json = ?,
                    submitted_at = ?

                WHERE owner_key = ?
                  AND quiz_id = ?
                  AND submitted_at IS NULL
                """,

                resultJson,
                Timestamp.from(submitted),
                quiz.ownerKey(),
                quiz.quizId()
        );

        if (updated != 1) {

            throw new IllegalStateException(
                    "Quiz submission conflict."
            );
        }
    }

    // ==========================================
    // LEARNING DASHBOARD DATA
    // ==========================================

    public List<TopicProgress> listProgress(
            String owner,
            String document
    ) {

        if (document == null) {

            return jdbc.query(
                    """
                    SELECT *
                    FROM learning_topic_progress

                    WHERE owner_key = ?

                    ORDER BY
                        next_review_at NULLS LAST,
                        mastery
                    """,

                    PROGRESS,
                    owner
            );
        }

        return jdbc.query(
                """
                SELECT *
                FROM learning_topic_progress

                WHERE owner_key = ?
                  AND document_id = ?

                ORDER BY
                    next_review_at NULLS LAST,
                    mastery
                """,

                PROGRESS,
                owner,
                document
        );
    }
}