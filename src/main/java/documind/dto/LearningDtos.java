package documind.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class LearningDtos {

    private LearningDtos() {}

    // ==========================================
    // CREATE QUIZ REQUEST
    // ==========================================

    public record StartQuizRequest(
            String documentId,
            String topic
    ) {}

    // ==========================================
    // PUBLIC QUESTION
    // Correct answer is never exposed here.
    // ==========================================

    public record Question(
            int id,
            String question,
            List<String> options,
            int pageNumber
    ) {}

    // ==========================================
    // INTERNAL QUESTION MODEL
    // ==========================================

    public record StoredQuestion(
            int id,
            String question,
            List<String> options,
            int correctIndex,
            String explanation,
            int pageNumber,
            String evidence
    ) {}

    // ==========================================
    // QUIZ RESPONSE
    // ==========================================

    public record Quiz(
            UUID quizId,
            String documentId,
            String topic,
            int difficulty,
            List<Question> questions,
            Instant createdAt,
            boolean submitted
    ) {}

    // ==========================================
    // STUDENT ANSWER
    // ==========================================

    public record Answer(
            int questionId,
            Integer selectedIndex
    ) {}

    public record SubmitQuizRequest(
            List<Answer> answers
    ) {}

    // ==========================================
    // QUESTION FEEDBACK
    // ==========================================

    public record Feedback(
            int questionId,
            String question,
            List<String> options,
            int selectedIndex,
            int correctIndex,
            boolean correct,
            String explanation,
            int pageNumber,
            String evidence
    ) {}

    // ==========================================
    // STUDENT TOPIC PROGRESS
    // ==========================================

    public record TopicProgress(
            String documentId,
            String topic,
            int mastery,
            int difficulty,
            int quizzesCompleted,
            long correctAnswers,
            long totalAnswers,
            Instant lastPracticedAt,
            Instant nextReviewAt
    ) {}

    // ==========================================
    // QUIZ RESULT
    // ==========================================

    public record QuizResult(
            UUID quizId,
            int correctAnswers,
            int totalQuestions,
            int scorePercent,
            int attemptedDifficulty,
            int nextDifficulty,
            int mastery,
            String nextReviewAt,
            List<Feedback> feedback
    ) {}

    // ==========================================
    // LEARNING DASHBOARD
    // ==========================================

    public record Dashboard(
            long quizzesCompleted,
            long correctAnswers,
            long totalAnswers,
            int accuracy,
            int averageMastery,
            long dueTopics,
            List<TopicProgress> topics
    ) {}
}