package documind.controller;

import documind.dto.LearningDtos.Dashboard;
import documind.dto.LearningDtos.Quiz;
import documind.dto.LearningDtos.QuizResult;
import documind.dto.LearningDtos.StartQuizRequest;
import documind.dto.LearningDtos.SubmitQuizRequest;

import documind.service.AdaptiveLearningService;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/learning")
public class AdaptiveLearningController {

    private final AdaptiveLearningService service;

    public AdaptiveLearningController(
            AdaptiveLearningService service
    ) {
        this.service = service;
    }

    // ==========================================
    // GENERATE ADAPTIVE QUIZ
    // ==========================================

    @PostMapping("/quizzes")
    public Quiz startQuiz(
            @RequestBody StartQuizRequest request
    ) throws IOException {

        return service.startQuiz(request);
    }

    // ==========================================
    // GET EXISTING QUIZ
    // ==========================================

    @GetMapping("/quizzes/{quizId}")
    public Quiz getQuiz(
            @PathVariable("quizId") UUID quizId
    ) {

        return service.getQuiz(quizId);
    }

    // ==========================================
    // SUBMIT QUIZ
    // ==========================================

    @PostMapping("/quizzes/{quizId}/submit")
    public QuizResult submitQuiz(

            @PathVariable("quizId") UUID quizId,

            @RequestBody SubmitQuizRequest request

    ) {

        return service.submitQuiz(
                quizId,
                request
        );
    }

    // ==========================================
    // GET QUIZ RESULT
    // ==========================================

    @GetMapping("/quizzes/{quizId}/result")
    public QuizResult getResult(
            @PathVariable("quizId") UUID quizId
    ) {

        return service.getResult(quizId);
    }

    // ==========================================
    // LEARNING PROGRESS AND ANALYTICS
    // ==========================================

    @GetMapping("/progress")
    public Dashboard progress(

            @RequestParam(
                    name = "documentId",
                    required = false
            )
            String documentId

    ) {

        return service.dashboard(documentId);
    }
}