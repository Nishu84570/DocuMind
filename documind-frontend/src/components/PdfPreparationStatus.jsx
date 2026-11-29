import {
  AlertCircle,
  CheckCircle2,
  Clock3,
  FileCheck2,
  LoaderCircle,
  RefreshCw,
  ShieldCheck,
  Square,
  Zap,
} from "lucide-react";

import {
  PREPARATION_STATUS,
  PROCESSING_STRATEGY,
} from "../api/preparationApi";

import "../styles/pdf-preparation.css";

const STATUS = PREPARATION_STATUS;

/* ==========================================
   FORMAT ELAPSED TIME
========================================== */

function formatDuration(milliseconds) {
  const value = Number(milliseconds);

  if (!Number.isFinite(value) || value < 0) {
    return "0.0s";
  }

  return `${(value / 1000).toFixed(1)}s`;
}

/* ==========================================
   PROCESSING STRATEGY LABEL
========================================== */

function getStrategyLabel(strategy) {
  switch (strategy) {
    case PROCESSING_STRATEGY.LOCAL_TEXT:
      return "Text processing";

    case PROCESSING_STRATEGY.REMOTE_FILE:
      return "Document processing";

    default:
      return "AI processing";
  }
}

/* ==========================================
   PREPARATION STATUS COMPONENT
========================================== */

export default function PdfPreparationStatus({
  preparation,
  disabled = false,
  purpose = "CHAT",
}) {
  if (!preparation) {
    return null;
  }

  const {
    status = STATUS.IDLE,
    result,
    error,
    elapsedMs = 0,
    start,
    retry,
    cancel,
  } = preparation;

  const isQuiz = purpose === "QUIZ";

  const activity = isQuiz
    ? "configure your quiz"
    : "write your question";

  const operation = isQuiz
    ? "quiz generation"
    : "AI analysis";

  async function handleStart() {
    if (disabled) {
      return;
    }

    try {
      await start();
    } catch {
      // The preparation hook manages error state.
    }
  }

  async function handleRetry() {
    if (disabled) {
      return;
    }

    try {
      await retry();
    } catch {
      // The preparation hook manages error state.
    }
  }

  function handleCancel() {
    if (!disabled) {
      cancel();
    }
  }

  /* ==========================================
     PREPARING STATE
  ========================================== */

  if (status === STATUS.PREPARING) {
    return (
      <section
        className="pps-card pps-preparing"
        aria-label="PDF preparation"
        aria-busy="true"
      >
        <div className="pps-main">

          <div className="pps-icon">
            <LoaderCircle
              size={21}
              className="pps-spinner"
              aria-hidden="true"
            />
          </div>

          <div
            className="pps-content"
            role="status"
          >
            <strong className="pps-title">
              Preparing your document
            </strong>

            <p className="pps-description">
              You can continue to {activity}
              {" "}while your PDF is being prepared.
            </p>
          </div>

          <div className="pps-actions">

            <span
              className="pps-timer"
              aria-label="Elapsed time"
            >
              <Clock3 size={13} />

              {formatDuration(elapsedMs)}
            </span>

            <button
              type="button"
              className="pps-button pps-stop-button"
              onClick={handleCancel}
              disabled={disabled}
              title="Cancel preparation"
              aria-label="Cancel PDF preparation"
            >
              <Square size={13} />

              <span>Cancel</span>
            </button>

          </div>

        </div>

        <div
          className="pps-progress-track"
          role="progressbar"
          aria-label="Preparing document"
        >
          <div className="pps-progress-indicator" />
        </div>

        <div className="pps-footer">
          <span>
            <Zap size={12} />
            Background preparation
          </span>

          <span>Processing document</span>
        </div>

      </section>
    );
  }

  /* ==========================================
     READY STATE
  ========================================== */

  if (status === STATUS.READY) {
    return (
      <section
        className="pps-card pps-ready"
        aria-label="PDF preparation complete"
        role="status"
      >
        <div className="pps-main">

          <div className="pps-icon">
            <CheckCircle2 size={22} />
          </div>

          <div className="pps-content">

            <strong className="pps-title">
              Document ready
            </strong>

            <p className="pps-description">
              Your PDF has been prepared for
              {" "}{operation}.
            </p>

            <div className="pps-metadata">

              {result?.pageCount > 0 && (
                <span className="pps-meta-item">
                  <FileCheck2 size={12} />

                  {result.pageCount}
                  {" "}
                  {result.pageCount === 1
                    ? "page"
                    : "pages"}
                </span>
              )}

              <span className="pps-meta-item">
                <Clock3 size={12} />

                {formatDuration(
                  result?.clientPreparationTimeMs
                    ?? elapsedMs
                )}
              </span>

              {result?.processingStrategy && (
                <span className="pps-meta-item">
                  {getStrategyLabel(
                    result.processingStrategy
                  )}
                </span>
              )}

            </div>

          </div>

          <span className="pps-ready-badge">
            <Zap size={13} />
            Ready
          </span>

        </div>
      </section>
    );
  }

  /* ==========================================
     ERROR STATE
  ========================================== */

  if (status === STATUS.ERROR) {
    return (
      <section
        className="pps-card pps-error"
        aria-label="PDF preparation failed"
      >
        <div className="pps-main">

          <div className="pps-icon">
            <AlertCircle size={22} />
          </div>

          <div
            className="pps-content"
            role="alert"
          >
            <strong className="pps-title">
              Preparation failed
            </strong>

            <p className="pps-description">
              {error ||
                "Unable to prepare your document."}
            </p>
          </div>

          <button
            type="button"
            className="pps-button"
            onClick={handleRetry}
            disabled={disabled}
          >
            <RefreshCw size={14} />

            <span>Retry</span>
          </button>

        </div>
      </section>
    );
  }

  /* ==========================================
     CANCELLED STATE
  ========================================== */

  if (status === STATUS.CANCELLED) {
    return (
      <section
        className="pps-card pps-cancelled"
        aria-label="PDF preparation cancelled"
      >
        <div className="pps-main">

          <div className="pps-icon">
            <Square size={19} />
          </div>

          <div
            className="pps-content"
            role="status"
          >
            <strong className="pps-title">
              Preparation cancelled
            </strong>

            <p className="pps-description">
              You can restart document preparation
              whenever you are ready.
            </p>
          </div>

          <button
            type="button"
            className="pps-button"
            onClick={handleRetry}
            disabled={disabled}
          >
            <RefreshCw size={14} />

            <span>Restart</span>
          </button>

        </div>
      </section>
    );
  }

  /* ==========================================
     IDLE / USER AUTHORIZATION
  ========================================== */

  return (
    <section
      className="pps-card pps-idle"
      aria-label="Prepare document for AI"
    >
      <div className="pps-main">

        <div className="pps-icon">
          <ShieldCheck size={23} />
        </div>

        <div className="pps-content">

          <strong className="pps-title">
            Prepare document for AI
          </strong>

          <p className="pps-description">
            Prepare your PDF in advance to reduce
            waiting time during {operation}.
          </p>

        </div>

        <button
          type="button"
          className="pps-button pps-primary-button"
          onClick={handleStart}
          disabled={disabled}
        >
          <Zap size={15} />

          <span>Prepare PDF</span>
        </button>

      </div>

      <div className="pps-consent">
        <ShieldCheck
          size={13}
          aria-hidden="true"
        />

        <span>
          Preparing sends your PDF to DocuMind's
          server and may send it to Google's Gemini
          AI service for processing.
        </span>
      </div>

    </section>
  );
}