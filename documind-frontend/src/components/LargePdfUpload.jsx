import { useEffect, useRef, useState } from "react";

import {
  CloudUpload,
  FileText,
  CheckCircle2,
  ShieldCheck,
  Database,
  Fingerprint,
  LoaderCircle,
  Pause,
  Play,
  AlertCircle,
  X,
  ArrowRight,
} from "lucide-react";

import {
  uploadPdf,
  isUploadCancelled,
  UPLOAD_CONFIG,
} from "../api/chunkedUploadApi";

import {
  ensureDocumentReady,
  getDocumentErrorMessage,
} from "../api/documentApi";

const STAGES = [
  {
    id: "HASHING",
    title: "Document fingerprint",
    description: "Calculate SHA-256 identity",
    icon: Fingerprint,
  },
  {
    id: "UPLOADING",
    title: "Secure document upload",
    description: "Transfer and verify document",
    icon: CloudUpload,
  },
  {
    id: "INDEXING",
    title: "Document intelligence",
    description: "Extract and index searchable content",
    icon: Database,
  },
  {
    id: "READY",
    title: "Ready for conversation",
    description: "Open your AI workspace",
    icon: CheckCircle2,
  },
];

function formatSize(bytes = 0) {
  if (bytes >= 1024 ** 3) {
    return `${(bytes / 1024 ** 3).toFixed(2)} GiB`;
  }

  if (bytes >= 1024 ** 2) {
    return `${(bytes / 1024 ** 2).toFixed(2)} MB`;
  }

  return `${(bytes / 1024).toFixed(2)} KB`;
}

function stageIndex(stage) {
  if (stage === "HASHING") return 0;

  if (
    ["INITIALIZING", "UPLOADING", "VERIFYING", "COMPLETED"].includes(stage)
  ) {
    return 1;
  }

  if (["CHECKING", "INDEXING"].includes(stage)) {
    return 2;
  }

  if (stage === "READY") return 4;

  return -1;
}

export default function LargePdfUpload({
  file,
  onReady,
  onCancel,
}) {
  const [progress, setProgress] = useState({
    stage: "IDLE",
    percentage: 0,
  });

  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [paused, setPaused] = useState(false);
  const [result, setResult] = useState(null);
  const [seconds, setSeconds] = useState(0);

  const controllerRef = useRef(null);
  const mountedRef = useRef(false);
  const storedDocumentRef = useRef(null);

  useEffect(() => {
    mountedRef.current = true;

    return () => {
      mountedRef.current = false;
      controllerRef.current?.abort();
    };
  }, []);

  useEffect(() => {
    if (!busy) return;

    const start = Date.now();

    const timer = setInterval(() => {
      setSeconds(
        Math.floor((Date.now() - start) / 1000)
      );
    }, 1000);

    return () => clearInterval(timer);
  }, [busy]);

  async function startPreparation() {
    if (!file || controllerRef.current) return;

    const controller = new AbortController();

    controllerRef.current = controller;

    setBusy(true);
    setError("");
    setPaused(false);
    setSeconds(0);

    const active = () =>
      mountedRef.current &&
      controllerRef.current === controller &&
      !controller.signal.aborted;

    try {
      let uploaded = storedDocumentRef.current;

      if (!uploaded) {
        setProgress({
          stage: "HASHING",
          percentage: 0,
        });

        uploaded = await uploadPdf(file, {
          signal: controller.signal,

          onProgress: (next) => {
            if (active()) {
              setProgress(next);
            }
          },
        });

        if (!active()) return;

        storedDocumentRef.current = uploaded;
      }

      const index = await ensureDocumentReady(
        uploaded.documentId,
        {
          signal: controller.signal,

          onProgress: (next) => {
            if (active()) {
              setProgress(next);
            }
          },
        }
      );

      if (!active()) return;

      const preparedDocument = {
        ...uploaded,
        index,
        documentId: uploaded.documentId,
        totalPages: index.totalPages,
        totalChunks: index.totalChunks,
        indexCacheHit: index.cacheHit === true,
      };

      setResult(preparedDocument);

      setProgress({
        stage: "READY",
        percentage: 100,
      });
    } catch (exception) {
      if (!mountedRef.current) return;

      if (
        controller.signal.aborted ||
        isUploadCancelled(exception)
      ) {
        setPaused(true);
      } else {
        setError(
          getDocumentErrorMessage(exception)
        );
      }
    } finally {
      if (controllerRef.current === controller) {
        controllerRef.current = null;

        if (mountedRef.current) {
          setBusy(false);
        }
      }
    }
  }

  function cancelPreparation() {
    controllerRef.current?.abort();
  }

  if (!file) return null;

  const stage = progress.stage;
  const currentIndex = stageIndex(stage);

  const indeterminate = [
    "INITIALIZING",
    "VERIFYING",
    "CHECKING",
    "INDEXING",
  ].includes(stage);

  const percentage = Math.max(
    0,
    Math.min(100, Number(progress.percentage) || 0)
  );

  return (
    <section className="rag-preparation">

      <header className="rag-preparation-header">
        <div className="rag-upload-symbol">
          <CloudUpload size={27} />
        </div>

        <div>
          <h2>Prepare your document</h2>
          <p>Secure upload and intelligent indexing</p>
        </div>

        <button
          type="button"
          className="rag-icon-button"
          aria-label="Remove document"
          title="Remove document"
          onClick={() => {
            cancelPreparation();
            onCancel?.();
          }}
        >
          <X size={20} />
        </button>
      </header>

      <div className="rag-selected-file">
        <div className="rag-file-symbol">
          <FileText size={26} />
        </div>

        <div className="rag-file-details">
          <strong title={file.name}>
            {file.name}
          </strong>

          <span>
            {formatSize(file.size)} · PDF document
          </span>
        </div>

        <ShieldCheck size={21} />
      </div>

      <div className="rag-upload-metrics">
        <div>
          <span>File size</span>
          <strong>{formatSize(file.size)}</strong>
        </div>

        <div>
          <span>Upload chunks</span>
          <strong>
            {Math.ceil(
              file.size / UPLOAD_CONFIG.CHUNK_SIZE
            )}
          </strong>
        </div>

        <div>
          <span>Elapsed time</span>
          <strong>{seconds}s</strong>
        </div>
      </div>

      <div className="rag-timeline">
        {STAGES.map((item, index) => {
          const Icon = item.icon;

          const done = currentIndex > index;

          const active =
            currentIndex === index && busy;

          return (
            <div
              key={item.id}
              className={[
                "rag-timeline-item",
                done ? "is-complete" : "",
                active ? "is-active" : "",
              ].join(" ")}
            >
              <div className="rag-timeline-icon">
                {done ? (
                  <CheckCircle2 size={21} />
                ) : active ? (
                  <LoaderCircle
                    size={21}
                    className="rag-spin"
                  />
                ) : (
                  <Icon size={21} />
                )}
              </div>

              <div>
                <strong>{item.title}</strong>
                <p>{item.description}</p>
              </div>

              {done && (
                <span className="rag-stage-done">
                  Done
                </span>
              )}
            </div>
          );
        })}
      </div>

      {busy && (
        <div
          className="rag-progress-section"
          role="status"
        >
          <div className="rag-progress-label">
            <span>
              {stage === "INDEXING"
                ? "Indexing document content..."
                : stage === "CHECKING"
                ? "Checking existing index..."
                : stage === "VERIFYING"
                ? "Verifying document integrity..."
                : stage === "HASHING"
                ? "Calculating fingerprint..."
                : stage === "INITIALIZING"
                ? "Checking document cache..."
                : "Uploading document..."}
            </span>

            {!indeterminate && (
              <strong>
                {percentage.toFixed(1)}%
              </strong>
            )}
          </div>

          <div
            className="rag-progress-track"
            role="progressbar"
            aria-label="Document preparation"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={
              indeterminate ? undefined : percentage
            }
          >
            <div
              className={
                indeterminate
                  ? "rag-progress-fill rag-indeterminate"
                  : "rag-progress-fill"
              }
              style={
                indeterminate
                  ? undefined
                  : { width: `${percentage}%` }
              }
            />
          </div>
        </div>
      )}

      {error && (
        <div className="rag-error" role="alert">
          <AlertCircle size={19} />
          <span>{error}</span>
        </div>
      )}

      {paused && (
        <div className="rag-information">
          Preparation interrupted. Confirmed upload
          chunks may be reused when you retry.
          Server-side indexing may still be running.
        </div>
      )}

      {result && (
        <div className="rag-ready-result">
          <CheckCircle2 size={25} />

          <div>
            <strong>Document ready</strong>

            <p>
              {result.totalPages.toLocaleString()} pages
              {" · "}
              {result.totalChunks.toLocaleString()} indexed chunks
              {result.indexCacheHit
                ? " · Cached index"
                : ""}
            </p>
          </div>
        </div>
      )}

      <div className="rag-preparation-actions">
        {result ? (
          <button
            type="button"
            className="rag-primary-button"
            onClick={() => onReady?.(result)}
          >
            Open AI workspace
            <ArrowRight size={19} />
          </button>
        ) : busy ? (
          <button
            type="button"
            className="rag-secondary-button"
            onClick={cancelPreparation}
          >
            <Pause size={18} />
            {["INDEXING", "CHECKING"].includes(stage)
              ? "Stop waiting"
              : "Pause preparation"}
          </button>
        ) : (
          <button
            type="button"
            className="rag-primary-button"
            onClick={startPreparation}
          >
            {paused || error ? (
              <Play size={19} />
            ) : (
              <CloudUpload size={19} />
            )}

            {paused || error
              ? "Resume / Retry preparation"
              : "Upload & prepare document"}
          </button>
        )}
      </div>

      <p className="rag-preparation-note">
        Your PDF is uploaded once. Future questions
        retrieve relevant indexed content without
        uploading the entire document again.
      </p>
    </section>
  );
}