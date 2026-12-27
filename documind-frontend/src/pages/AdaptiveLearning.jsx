import {
  useEffect,
  useMemo,
  useState,
} from "react";

import { Link } from "react-router-dom";

import {
  ArrowRight, BookOpen, CalendarClock,
  CheckCircle2, ChevronLeft, ChevronRight,
  CircleAlert, FileText, GraduationCap,
  Loader2, RefreshCw, Sparkles, Target,
  Trophy, XCircle,
} from "lucide-react";

import { useAuth } from "../context/AuthContext";

import {
  getLearningProgress,
  getLearningQuiz,
  getLearningResult,
  startLearningQuiz,
  submitLearningQuiz,
} from "../api/learningApi";

import "../styles/learning.css";

const EMPTY = [];

const level = value =>
  ({
    1: "Foundation",
    2: "Intermediate",
    3: "Advanced",
  }[value] || "Foundation");

const clamp = value =>
  Math.min(100, Math.max(0, Number(value) || 0));

const date = value =>
  value && !Number.isNaN(new Date(value).getTime())
    ? new Date(value).toLocaleDateString()
    : "Not scheduled";

function readDraft(key) {

  try {

    return JSON.parse(
      sessionStorage.getItem(key) || "{}"
    ) || {};

  } catch {

    return {};

  }

}

// ==========================================
// KPI COMPONENT
// ==========================================

function Metric({ icon: Icon, label, value, color }) {

  return (
    <div className="learn-metric">

      <div className={`learn-metric-icon ${color}`}>

        <Icon size={22} />

      </div>

      <div>
        <span>{label}</span>
        <strong>{value ?? "—"}</strong>
      </div>

    </div>
  );

}

// ==========================================
// EQUAL PANEL HEADERS
// ==========================================

function PanelHeader({ icon: Icon, title, action }) {

  return (
    <header className="asp-quiz-header">

      <span className="asp-quiz-icon">
        <Icon size={21} />
      </span>

      <h2 className="asp-heading">
        {title}
      </h2>

      <div className="asp-quiz-header-action">
        {action}
      </div>

    </header>
  );

}

// ==========================================
// ADAPTIVE PRACTICE ENGINE
// ==========================================

export default function AdaptiveLearning({

  catalog = EMPTY,
  catalogLoading = false,
  catalogError = "",
  currentDocumentId,
  onOpenChat,

}) {

  const { user } = useAuth();

  const key =
    `documind.practice:${user?.email || "user"}`;

  const [draft] = useState(() => readDraft(key));

  const [documentId, setDocumentId] =
    useState(draft.documentId || "");

  const [topic, setTopic] =
    useState(draft.topic || "");

  const [quiz, setQuiz] = useState(null);
  const [answers, setAnswers] = useState({});
  const [activeIndex, setActiveIndex] = useState(0);
  const [result, setResult] = useState(null);

  const [restoring, setRestoring] =
    useState(Boolean(draft.quizId));

  const [progress, setProgress] = useState(null);

  const [progressLoading, setProgressLoading] =
    useState(true);

  const [progressError, setProgressError] =
    useState("");

  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");

  const documents = useMemo(
    () => catalog.filter(doc => doc.ready),
    [catalog]
  );

  const readyIds = useMemo(
    () => new Set(
      documents.map(doc => doc.documentId)
    ),
    [documents]
  );

  const topics =
    Array.isArray(progress?.topics)
      ? progress.topics
      : EMPTY;

  // ========================================
  // REMEMBER SELECTED PDF
  // ========================================

  useEffect(() => {

    if (catalogLoading || catalogError) return;

    setDocumentId(value =>

      readyIds.has(value)
        ? value

        : readyIds.has(currentDocumentId)
          ? currentDocumentId

          : documents[0]?.documentId || ""

    );

  }, [
    catalogLoading,
    catalogError,
    documents,
    readyIds,
    currentDocumentId,
  ]);

  // ========================================
  // RESTORE RUNNING QUIZ AFTER REFRESH
  // ========================================

  useEffect(() => {

    let active = true;

    if (!draft.quizId) return;

    async function restore() {

      try {

        const saved = await getLearningQuiz(draft.quizId);

        if (!saved?.questions?.length) {

          throw new Error("Saved quiz is unavailable.");

        }

        const savedResult =
          saved.submitted
            ? await getLearningResult(saved.quizId)
            : null;

        if (!active) return;

        const restoredAnswers = {};

        for (const q of saved.questions) {

          const index = draft.answers?.[q.id];

          if (
            Number.isInteger(index) &&
            index >= 0 &&
            index < q.options.length
          ) {

            restoredAnswers[q.id] = index;

          }

        }

        setQuiz(saved);
        setDocumentId(saved.documentId);
        setTopic(saved.topic);

        setAnswers(restoredAnswers);

        setActiveIndex(
          Math.min(
            saved.questions.length - 1,
            Math.max(
              0,
              Number(draft.activeIndex) || 0
            )
          )
        );

        setResult(savedResult);

      } catch {

        if (active) {

          setError(
            "Could not restore the quiz. Choose its document and topic to resume."
          );

        }

      } finally {

        if (active) {

          setRestoring(false);

        }

      }

    }

    restore();

    return () => {
      active = false;
    };

  }, [draft]);

  // ========================================
  // SAVE QUIZ STATE
  // ========================================

  useEffect(() => {

    if (restoring) return;

    try {

      sessionStorage.setItem(
        key,

        JSON.stringify({
          documentId,
          topic,
          quizId: quiz?.quizId || null,
          answers,
          activeIndex,
        })
      );

    } catch {
      // Browser storage may be disabled.
    }

  }, [
    key,
    documentId,
    topic,
    quiz,
    answers,
    activeIndex,
    restoring,
  ]);

  // ========================================
  // LEARNING ANALYTICS
  // ========================================

  useEffect(() => {

    const controller = new AbortController();

    getLearningProgress(
      undefined,
      controller.signal
    )

      .then(data => {

        if (!controller.signal.aborted) {
          setProgress(data);
        }

      })

      .catch(err => {

        if (!controller.signal.aborted) {
          setProgressError(err.message);
        }

      })

      .finally(() => {

        if (!controller.signal.aborted) {
          setProgressLoading(false);
        }

      });

    return () => controller.abort();

  }, []);

  const orderedTopics = [...topics].sort((a, b) =>

    Number(new Date(a.nextReviewAt) > new Date()) -

    Number(new Date(b.nextReviewAt) > new Date()) ||

    a.mastery - b.mastery
  );

  const recommended = orderedTopics.find(
    item => readyIds.has(item.documentId)
  );

  const locked = Boolean(busy) || restoring;

  const learningActive = Boolean(quiz && !result);

  const count = quiz?.questions?.length || 0;

  const answered = quiz?.questions?.filter(
    q => answers[q.id] !== undefined
  ).length || 0;

  const question = quiz?.questions?.[activeIndex];

  async function refreshProgress() {

    setProgressLoading(true);
    setProgressError("");

    try {

      setProgress(await getLearningProgress());

    } catch (err) {

      setProgressError(
        err.message ||
          "Unable to load learning progress."
      );

    } finally {

      setProgressLoading(false);

    }

  }

  // ========================================
  // START OR RESUME ADAPTIVE QUIZ
  // ========================================

  async function begin(
    doc = documentId,
    subject = topic
  ) {

    if (
      !readyIds.has(doc) ||
      locked ||
      learningActive
    ) return;

    setError("");
    setBusy("generate");

    try {

      const data = await startLearningQuiz(
        doc,
        subject
      );

      if (!data?.questions?.length) {

        throw new Error("No valid quiz was returned.");

      }

      const saved =
        data.submitted
          ? await getLearningResult(data.quizId)
          : null;

      setQuiz(data);
      setDocumentId(doc);
      setTopic(data.topic);

      setAnswers({});
      setActiveIndex(0);
      setResult(saved);

    } catch (err) {

      setError(
        err.message || "Unable to generate a quiz."
      );

    } finally {

      setBusy("");

    }

  }

  // ========================================
  // SUBMIT AND GRADE QUIZ
  // ========================================

  async function submit() {

    if (
      !quiz ||
      locked ||
      result ||
      answered !== count
    ) return;

    setError("");
    setBusy("submit");

    try {

      const result = await submitLearningQuiz(

        quiz.quizId,

        quiz.questions.map(q => ({
          questionId: q.id,
          selectedIndex: answers[q.id],
        }))

      );

      setResult(result);

      await refreshProgress();

    } catch (err) {

      setError(
        err.message || "Unable to submit the quiz."
      );

    } finally {

      setBusy("");

    }

  }

  function leaveQuiz() {

    setQuiz(null);
    setResult(null);

    setAnswers({});
    setActiveIndex(0);

    setError("");

  }

  // ========================================
  // PREMIUM PRACTICE UI
  // ========================================

  return (
    <div className="learning-page">

      <section
        className="learn-metrics"
        aria-label="Quiz statistics"
      >

        <Metric
          icon={GraduationCap}
          color="violet"
          label="Completed quizzes"
          value={progress?.quizzesCompleted}
        />

        <Metric
          icon={Target}
          color="blue"
          label="Answer accuracy"
          value={progress ? `${progress.accuracy}%` : "—"}
        />

        <Metric
          icon={Trophy}
          color="green"
          label="Correct answers"
          value={progress?.correctAnswers}
        />

        <Metric
          icon={CalendarClock}
          color="amber"
          label="Topics due"
          value={progress?.dueTopics}
        />

      </section>

      {progressError && (

        <div className="learn-error" role="alert">

          <CircleAlert size={18} />

          <span>{progressError}</span>

          <button
            type="button"
            onClick={refreshProgress}
            className="learn-link-button"
          >
            Retry
          </button>

        </div>

      )}

      <div className="learn-columns">

        <section className="learn-panel">

          <PanelHeader
            icon={BookOpen}
            title="Practice studio"
            action={quiz && (

              <button
                type="button"
                className="learn-link-button"
                disabled={locked}
                onClick={leaveQuiz}
              >
                Setup
              </button>

            )}
          />

          {error && (

            <div className="learn-error" role="alert">

              <CircleAlert size={18} />
              <span>{error}</span>

            </div>

          )}

          {restoring ? (

            <div className="learn-empty">

              <Loader2 className="learn-spin" size={24} />

              <p>Restoring your quiz...</p>

            </div>

          ) : !quiz ? (

            <form
              className="learn-form"
              onSubmit={event => {
                event.preventDefault();
                begin();
              }}
            >

              <label htmlFor="learning-document">
                Study document
              </label>

              {catalogLoading ? (

                <div className="learn-document">
                  Loading your PDFs...
                </div>

              ) : documents.length ? (

                <select
                  id="learning-document"
                  value={documentId}
                  disabled={locked}
                  onChange={event =>
                    setDocumentId(event.target.value)
                  }
                >

                  {documents.map(doc => (

                    <option
                      key={doc.documentId}
                      value={doc.documentId}
                    >
                      {doc.fileName}
                    </option>

                  ))}

                </select>

              ) : (

                <div className="learn-empty">

                  <FileText size={26} />

                  <strong>

                    {catalogError
                      ? "Document memory unavailable"
                      : "No prepared PDFs"}

                  </strong>

                  <p>

                    {catalogError ||
                      "Upload or prepare a PDF before starting a quiz."}

                  </p>

                  {onOpenChat && (

                    <button
                      type="button"
                      onClick={onOpenChat}
                      className="learn-button learn-button-secondary"
                    >
                      Open Document Memory
                    </button>

                  )}

                  <Link
                    to="/analyze"
                    className="learn-button learn-button-primary"
                  >
                    Open AI Studio
                    <ArrowRight size={16} />
                  </Link>

                </div>

              )}

              {documents.length > 0 && (

                <p className="learn-hint">
                  {documents.length} prepared PDFs available
                </p>

              )}

              <label htmlFor="learning-topic">
                Topic to practice
              </label>

              <input
                id="learning-topic"
                value={topic}
                maxLength={150}
                disabled={locked}
                placeholder="e.g. Dynamic programming"
                onChange={event =>
                  setTopic(event.target.value)
                }
              />

              <p className="learn-hint">
                Leave blank for a general review.
              </p>

              <button
                className="learn-button learn-button-primary"
                type="submit"
                disabled={
                  !readyIds.has(documentId) ||
                  locked ||
                  catalogLoading
                }
              >

                {busy === "generate" ? (

                  <>
                    <Loader2 className="learn-spin" size={18} />
                    Preparing questions...
                  </>

                ) : (

                  <>
                    <Sparkles size={18} />
                    Start adaptive quiz
                    <ArrowRight size={18} />
                  </>

                )}

              </button>

              <p className="learn-hint">
                Unfinished quizzes resume on the same topic.
              </p>

            </form>

          ) : !result && question ? (

            <div className="learn-quiz">

              <div className="learn-quiz-top">

                <div>

                  <span className="learn-difficulty">
                    {level(quiz.difficulty)}
                  </span>

                  <h3>{quiz.topic}</h3>

                </div>

                <span>{answered}/{count} answered</span>

              </div>

              <div className="learn-track">

                <span style={{
                  width: `${100 * answered / count}%`,
                }} />

              </div>

              <div className="learn-question-number">

                Question {activeIndex + 1} of {count}
                {" · Page "}
                {question.pageNumber}

              </div>

              <h3 className="learn-question-text">
                {question.question}
              </h3>

              <div className="learn-options">

                {question.options.map((option, index) => (

                  <button
                    type="button"
                    key={index}
                    disabled={locked}

                    aria-pressed={
                      answers[question.id] === index
                    }

                    className={`learn-option ${
                      answers[question.id] === index
                        ? "selected"
                        : ""
                    }`}

                    onClick={() =>
                      setAnswers(previous => ({
                        ...previous,
                        [question.id]: index,
                      }))
                    }
                  >

                    <span className="learn-option-letter">
                      {String.fromCharCode(65 + index)}
                    </span>

                    <span>{option}</span>

                    {answers[question.id] === index && (
                      <CheckCircle2 size={20} />
                    )}

                  </button>

                ))}

              </div>

              <div className="learn-question-navigation">

                <button
                  type="button"
                  className="learn-button learn-button-secondary"
                  disabled={!activeIndex || locked}
                  onClick={() => setActiveIndex(i => i - 1)}
                >
                  <ChevronLeft size={18} />
                  Previous
                </button>

                <div className="learn-question-dots">

                  {quiz.questions.map((q, i) => (

                    <button
                      type="button"
                      key={q.id}

                      className={`${
                        answers[q.id] !== undefined
                          ? "answered"
                          : ""
                      } ${
                        i === activeIndex ? "current" : ""
                      }`}

                      aria-label={`Question ${i + 1}`}

                      aria-current={
                        i === activeIndex ? "step" : undefined
                      }

                      disabled={locked}

                      onClick={() => setActiveIndex(i)}
                    >
                      {i + 1}
                    </button>

                  ))}

                </div>

                <button
                  type="button"
                  className="learn-button learn-button-secondary"
                  disabled={activeIndex >= count - 1 || locked}
                  onClick={() => setActiveIndex(i => i + 1)}
                >
                  Next
                  <ChevronRight size={18} />
                </button>

              </div>

              <button
                type="button"
                className="learn-button learn-button-primary learn-submit"
                disabled={answered !== count || locked}
                onClick={submit}
              >

                {busy === "submit" ? (

                  <>
                    <Loader2 className="learn-spin" size={18} />
                    Evaluating...
                  </>

                ) : (

                  <>
                    <CheckCircle2 size={18} />
                    Submit quiz
                  </>

                )}

              </button>

              {answered !== count && (

                <p className="learn-hint">
                  Answer all questions to submit.
                </p>

              )}

              <p className="learn-hint">
                Your current question and selections survive
                a refresh in this browser tab.
              </p>

            </div>

          ) : result && (

            <div className="learn-result">

              <div className="learn-result-banner">

                <div>

                  <span>Quiz completed</span>

                  <strong>{result.scorePercent}%</strong>

                  <p>
                    {result.correctAnswers} of{" "}
                    {result.totalQuestions} correct
                  </p>

                </div>

                <Trophy size={46} />

              </div>

              <div className="learn-result-stats">

                <div>
                  <span>Topic mastery</span>
                  <strong>{result.mastery}%</strong>
                </div>

                <div>
                  <span>Next difficulty</span>
                  <strong>{level(result.nextDifficulty)}</strong>
                </div>

                <div>
                  <span>Next review</span>
                  <strong>{date(result.nextReviewAt)}</strong>
                </div>

              </div>

              <h3 className="asp-heading">
                Answer review
              </h3>

              {(result.feedback || []).map(item => (

                <article
                  key={item.questionId}
                  className={`learn-feedback ${
                    item.correct ? "correct" : "incorrect"
                  }`}
                >

                  <div className="learn-feedback-title">

                    {item.correct
                      ? <CheckCircle2 size={19} />
                      : <XCircle size={19} />}

                    <strong>{item.question}</strong>

                  </div>

                  <p>
                    Your answer:{" "}
                    {item.options[item.selectedIndex] ||
                      "Not answered"}
                  </p>

                  <p>
                    <strong>Correct answer:</strong>{" "}
                    {item.options[item.correctIndex]}
                  </p>

                  <p>{item.explanation}</p>

                  <blockquote>

                    {item.evidence}

                    <cite>PDF page {item.pageNumber}</cite>

                  </blockquote>

                </article>

              ))}

              <button
                type="button"
                className="learn-button learn-button-primary"
                disabled={
                  locked ||
                  !readyIds.has(quiz.documentId)
                }
                onClick={() =>
                  begin(quiz.documentId, quiz.topic)
                }
              >

                {busy === "generate"
                  ? <Loader2 className="learn-spin" size={18} />
                  : <RefreshCw size={18} />}

                Practice again

              </button>

            </div>

          )}

        </section>

        {/* ADAPTIVE RECOMMENDATIONS */}

        <aside className="learn-sidebar">

          <section className="learn-panel learn-recommendation">

            <PanelHeader
              icon={CalendarClock}
              title="Recommended review"
            />

            {recommended ? (

              <>

                <h3>{recommended.topic}</h3>

                <p>

                  {recommended.mastery}% mastery
                  {" · "}
                  {level(recommended.difficulty)}

                </p>

                <p>
                  Scheduled review:{" "}
                  {date(recommended.nextReviewAt)}
                </p>

                <button
                  type="button"
                  className="learn-button learn-button-primary"
                  disabled={locked || learningActive}
                  onClick={() =>
                    begin(
                      recommended.documentId,
                      recommended.topic
                    )
                  }
                >

                  Practice topic

                  <ArrowRight size={16} />

                </button>

              </>

            ) : (

              <div className="learn-empty">

                <CalendarClock size={25} />

                <p>
                  Complete a quiz to receive a personalized
                  review recommendation for your prepared PDFs.
                </p>

              </div>

            )}

          </section>

          <section className="learn-panel asp-mastery-panel">

            <PanelHeader
              icon={Target}
              title="Topic mastery"
              action={

                <button
                  type="button"
                  className="learn-icon-button"
                  aria-label="Refresh progress"
                  disabled={progressLoading}
                  onClick={refreshProgress}
                >

                  <RefreshCw
                    size={17}
                    className={
                      progressLoading ? "learn-spin" : ""
                    }
                  />

                </button>

              }
            />

            {progressLoading && !progress ? (

              <p className="learn-hint">
                Loading progress...
              </p>

            ) : !topics.length ? (

              <div className="learn-empty">

                <Target size={24} />

                <p>
                  Your topic progress will appear
                  after your first quiz.
                </p>

              </div>

            ) : (

              <div className="learn-topic-list">

                {orderedTopics.map(item => (

                  <article
                    className="learn-topic"
                    key={`${item.documentId}-${item.topic}`}
                  >

                    <div className="learn-topic-heading">

                      <strong>{item.topic}</strong>

                      <span>{item.mastery}%</span>

                    </div>

                    <div className="learn-track">

                      <span style={{
                        width: `${clamp(item.mastery)}%`,
                      }} />

                    </div>

                    <p>
                      {level(item.difficulty)}
                      {" · "}
                      {item.quizzesCompleted} quizzes
                    </p>

                    <button
                      type="button"
                      className="learn-link-button"

                      disabled={
                        locked ||
                        learningActive ||
                        !readyIds.has(item.documentId)
                      }

                      onClick={() =>
                        begin(item.documentId, item.topic)
                      }
                    >

                      {readyIds.has(item.documentId)
                        ? "Review"
                        : "PDF not ready"}

                      <ChevronRight size={15} />

                    </button>

                  </article>

                ))}

              </div>

            )}

          </section>

        </aside>

      </div>

    </div>
  );

}