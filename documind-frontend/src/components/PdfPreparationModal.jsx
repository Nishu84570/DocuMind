
import { useEffect, useRef, useState } from "react";

import {
  FileText,
  Check,
  Circle,
  LoaderCircle,
  AlertCircle,
  Clock3,
  X,
  ArrowRight,
  RefreshCw,
  ShieldCheck,
} from "lucide-react";

import { formatBytes } from "../api/api";

import "../styles/pdf-preparation-modal.css";

/* ==========================================
   FORMAT ELAPSED TIME
========================================== */

function formatTime(seconds) {
  const minutes = Math.floor(seconds / 60);

  const remainingSeconds = seconds % 60;

  return `${String(minutes).padStart(2, "0")}:${String(
    remainingSeconds
  ).padStart(2, "0")}`;
}

/* ==========================================
   TIMELINE STEP
========================================== */

function TimelineStep({
  title,
  description,
  status = "pending",
  last = false,
}) {
  return (
    <div
      className={`ppm-step ppm-step-${status} ${
        last ? "ppm-step-last" : ""
      }`}
    >
      <div className="ppm-step-track">

        <div className="ppm-step-icon">

          {status === "completed" && (
            <Check size={17} strokeWidth={2.5} />
          )}

          {status === "active" && (
            <LoaderCircle
              size={19}
              className="ppm-spin"
            />
          )}

          {status === "pending" && (
            <Circle size={13} />
          )}

          {status === "error" && (
            <AlertCircle size={19} />
          )}

        </div>

        {!last && (
          <div className="ppm-step-line" />
        )}

      </div>

      <div className="ppm-step-content">

        <div className="ppm-step-heading">

          <strong>{title}</strong>

          <span className="ppm-step-status">

            {status === "completed" && "Done"}

            {status === "active" && "Processing"}

            {status === "pending" && "Pending"}

            {status === "error" && "Failed"}

          </span>

        </div>

        <p>{description}</p>

      </div>

    </div>
  );
}

/* ==========================================
   PDF PREPARATION MODAL
========================================== */

export default function PdfPreparationModal({
  file,
  preparation,
  onStart,
  onRetry,
  onCancel,
  onReplace,
  onReady,
}) {
  const dialogRef = useRef(null);

  const readyCallbackRef = useRef(onReady);

  const [elapsedSeconds, setElapsedSeconds] =
    useState(0);

  const isPreparing = Boolean(
    preparation?.isPreparing
  );

  const isReady = Boolean(
    preparation?.isReady
  );

  const isError = Boolean(
    preparation?.isError
  );

  const isCancelled = Boolean(
    preparation?.isCancelled
  );

  const result = preparation?.result;

  const errorMessage =
    typeof preparation?.error === "string"
      ? preparation.error
      : preparation?.error?.message ||
        "Unable to prepare this document. Please try again.";

  /* ==========================================
     KEEP CALLBACK UPDATED
  ========================================== */

  useEffect(() => {
    readyCallbackRef.current = onReady;
  }, [onReady]);

  /* ==========================================
     NATIVE MODAL LIFECYCLE
  ========================================== */

  useEffect(() => {
    const dialog = dialogRef.current;

    if (!dialog || !file) {
      return;
    }

    const previousOverflow =
      document.body.style.overflow;

    document.body.style.overflow = "hidden";

    if (!dialog.open) {
      dialog.showModal();
    }

    return () => {
      document.body.style.overflow =
        previousOverflow;

      if (dialog.open) {
        dialog.close();
      }
    };
  }, [file]);

  /* ==========================================
     REAL ELAPSED TIMER
  ========================================== */

  useEffect(() => {
    if (!isPreparing) {
      return;
    }

    const startedAt = Date.now();

    setElapsedSeconds(0);

    const timer = setInterval(() => {
      setElapsedSeconds(
        Math.floor(
          (Date.now() - startedAt) / 1000
        )
      );
    }, 250);

    return () => {
      clearInterval(timer);
    };
  }, [isPreparing, file]);

  /* ==========================================
     AUTOMATIC WORKSPACE TRANSITION
  ========================================== */

  useEffect(() => {
    if (!isReady) {
      return;
    }

    const timer = setTimeout(() => {
      readyCallbackRef.current?.();
    }, 650);

    return () => {
      clearTimeout(timer);
    };
  }, [isReady, file]);

  /* ==========================================
     SAFE CALLBACK EXECUTION

     Parent component owns API requests
     and preparation error handling.
  ========================================== */

  async function handleStart() {
    if (isPreparing || isReady) {
      return;
    }

    setElapsedSeconds(0);

    try {
      if (isError || isCancelled) {
        await onRetry?.();
      } else {
        await onStart?.();
      }
    } catch {
      // Preparation errors are displayed
      // through the preparation state.
    }
  }

  function handleClose() {
    if (isReady) {
      onReady?.();
      return;
    }

    if (isPreparing) {
      onCancel?.();
      return;
    }

    onReplace?.();
  }

  /* ==========================================
     DERIVED TIMELINE STATE
  ========================================== */

  let processingStatus = "pending";

  if (isReady) {
    processingStatus = "completed";
  } else if (isPreparing) {
    processingStatus = "active";
  } else if (isError) {
    processingStatus = "error";
  }

  let processingDescription =
    "Waiting for your permission to begin.";

  if (isPreparing) {
    processingDescription =
      "Processing the PDF and preparing it for AI conversation.";
  } else if (isReady) {
    processingDescription =
      "Document preparation completed successfully.";
  } else if (isError) {
    processingDescription =
      "Preparation could not be completed.";
  } else if (isCancelled) {
    processingDescription =
      "Preparation stopped. You can try again.";
  }

  const displayedSeconds =
    isReady &&
    Number.isFinite(result?.preparationTimeMs)
      ? Math.round(result.preparationTimeMs / 1000)
      : elapsedSeconds;

  if (!file) {
    return null;
  }

  /* ==========================================
     MODAL UI
  ========================================== */

  return (
    <dialog
      ref={dialogRef}
      className="ppm-dialog"
      aria-labelledby="ppm-title"
      aria-describedby="ppm-description"
      onCancel={(event) => {
        event.preventDefault();
        handleClose();
      }}
    >
      <div className="ppm-container">

        {/* HEADER */}

        <header className="ppm-header">

          <div
            className={`ppm-header-icon ${
              isReady ? "ppm-header-success" : ""
            }`}
          >
            {isReady ? (
              <Check size={27} strokeWidth={2.5} />
            ) : (
              <FileText size={26} />
            )}
          </div>

          <button
            type="button"
            className="ppm-close-button"
            onClick={handleClose}
            aria-label={
              isPreparing
                ? "Cancel preparation"
                : "Close preparation"
            }
          >
            <X size={20} />
          </button>

        </header>

        {/* TITLE */}

        <div className="ppm-intro">

          <h2 id="ppm-title">

            {isReady
              ? "Your document is ready"
              : isPreparing
              ? "Preparing your document"
              : isError
              ? "Preparation unsuccessful"
              : isCancelled
              ? "Preparation paused"
              : "Prepare your document"}

          </h2>

          <p id="ppm-description">

            {isReady
              ? "You can now start a conversation with your PDF."
              : isPreparing
              ? "We're getting your document ready for AI-powered conversations."
              : "Prepare your PDF once to reduce processing time when asking questions."}

          </p>

        </div>

        {/* SELECTED FILE */}

        <div className="ppm-file">

          <div className="ppm-file-icon">
            <FileText size={23} />
          </div>

          <div className="ppm-file-info">

            <strong title={file.name}>
              {file.name}
            </strong>

            <span>
              PDF document
              {" · "}
              {formatBytes(file.size)}
              {result?.pageCount > 0 &&
                ` · ${result.pageCount} pages`}
            </span>

          </div>

          <div className="ppm-file-check">
            <Check size={16} strokeWidth={2.5} />
          </div>

        </div>

        {/* PROCESSING TIMELINE */}

        <section
          className="ppm-timeline"
          aria-label="Document preparation progress"
          aria-live="polite"
        >

          <TimelineStep
            title="Document selected"
            description="PDF is available for processing."
            status="completed"
          />

          <TimelineStep
            title="Document preparation"
            description={processingDescription}
            status={processingStatus}
          />

          <TimelineStep
            title="Ready for conversation"
            description={
              isReady
                ? "Opening your AI workspace."
                : "Your chat workspace will open after preparation."
            }
            status={
              isReady ? "completed" : "pending"
            }
            last
          />

        </section>

        {/* ELAPSED TIME */}

        {(isPreparing ||
          isReady ||
          isError ||
          isCancelled) && (
          <div className="ppm-timer">

            <div className="ppm-timer-label">
              <Clock3 size={17} />

              <span>
                {isReady
                  ? "Preparation time"
                  : "Elapsed time"}
              </span>
            </div>

            <strong>
              {formatTime(displayedSeconds)}
            </strong>

          </div>
        )}

        {/* INDETERMINATE PROGRESS */}

        {isPreparing && (
          <div
            className="ppm-progress"
            role="progressbar"
            aria-label="Preparing document"
          >
            <div className="ppm-progress-fill" />
          </div>
        )}

        {/* ERROR MESSAGE */}

        {isError && (
          <div
            className="ppm-error"
            role="alert"
          >
            <AlertCircle size={20} />

            <div>
              <strong>Something went wrong</strong>

              <p>{errorMessage}</p>
            </div>

          </div>
        )}

        {/* CANCELLED STATE */}

        {isCancelled && (
          <div className="ppm-cancelled">

            Preparation was cancelled. Your
            selected PDF is still available.

          </div>
        )}

        {/* PROCESSING CONSENT */}

        {!isPreparing && !isReady && (
          <div className="ppm-privacy">

            <ShieldCheck size={19} />

            <p>
              Preparing your document authorizes
              DocuMind to process it. Depending on
              the PDF, processing may involve
              Google's Gemini AI service.
            </p>

          </div>
        )}

        {/* FOOTER ACTIONS */}

        <footer className="ppm-actions">

          {isReady ? (
            <button
              type="button"
              className="ppm-primary-button ppm-ready-button"
              onClick={onReady}
            >
              <Check size={18} />

              Open conversation

              <ArrowRight size={17} />
            </button>
          ) : isPreparing ? (
            <button
              type="button"
              className="ppm-secondary-button ppm-full-button"
              onClick={onCancel}
            >
              Cancel preparation
            </button>
          ) : (
            <>

              <button
                type="button"
                className="ppm-secondary-button"
                onClick={onReplace}
              >
                Replace PDF
              </button>

              <button
                type="button"
                className="ppm-primary-button"
                onClick={handleStart}
              >

                {(isError || isCancelled) && (
                  <RefreshCw size={17} />
                )}

                {isError || isCancelled
                  ? "Try again"
                  : "Prepare document"}

                <ArrowRight size={17} />

              </button>

            </>
          )}

        </footer>

      </div>
    </dialog>
  );
}
