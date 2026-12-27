import api from "./api";

const ROOT = "/learning";

// ==========================================
// LEARNING PROGRESS
// ==========================================

export async function getLearningProgress(
  documentId,
  signal
) {

  const { data } = await api.get(
    `${ROOT}/progress`,
    {
      params: documentId
        ? { documentId }
        : {},

      signal,
    }
  );

  return data;
}

// ==========================================
// GENERATE QUIZ
// ==========================================

export async function startLearningQuiz(
  documentId,
  topic
) {

  const { data } = await api.post(

    `${ROOT}/quizzes`,

    {
      documentId,

      topic: topic.trim() || "General review",
    },

    {
      timeout: 210000,
    }
  );

  return data;
}

// ==========================================
// GET EXISTING QUIZ
// ==========================================

export async function getLearningQuiz(quizId) {

  const { data } = await api.get(
    `${ROOT}/quizzes/${quizId}`
  );

  return data;
}

// ==========================================
// SUBMIT QUIZ
// ==========================================

export async function submitLearningQuiz(
  quizId,
  answers
) {

  const { data } = await api.post(

    `${ROOT}/quizzes/${quizId}/submit`,

    { answers }
  );

  return data;
}

// ==========================================
// GET RESULT
// ==========================================

export async function getLearningResult(
  quizId
) {

  const { data } = await api.get(
    `${ROOT}/quizzes/${quizId}/result`
  );

  return data;
}