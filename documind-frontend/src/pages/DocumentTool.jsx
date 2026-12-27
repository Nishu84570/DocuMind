import SavedPdfPicker from "../components/SavedPdfPicker";
import { useEffect, useRef, useState } from "react";

import {
  FileText,
  ArrowUp,
  RefreshCw,
  RotateCcw,
  Copy,
  Check,
  LoaderCircle,
  AlertCircle,
  PanelLeftClose,
  PanelLeftOpen,
  Square,
  BookOpen,
  CheckCircle2,
  Database,
  X,
} from "lucide-react";

import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import toast from "react-hot-toast";

import {
  formatBytes,
  getToken,
} from "../api/api";

import {
  streamDocumentChat,
} from "../api/streamingApi";

import {
  UPLOAD_CONFIG,
} from "../api/chunkedUploadApi";

import {
  DOCUMENT_CONFIG,
  getDocumentErrorMessage,
} from "../api/documentApi";

import {
  saveWorkspace,
  loadWorkspace,
  deleteWorkspace,
} from "../api/workspaceStorage";

import { useAuth } from "../context/AuthContext";

import FileUploader from "../components/FileUploader";
import LargePdfUpload from "../components/LargePdfUpload";
import DocumentPdfViewer from "../components/DocumentPdfViewer";

import "../styles/workspace.css";
import "../styles/ai-studio.css";

/* ==========================================
   CONFIGURATION
========================================== */

const MAX_QUESTION_LENGTH =
  DOCUMENT_CONFIG.MAX_QUESTION_LENGTH;

/* ==========================================
   UTILITIES
========================================== */

function createId() {
  return crypto.randomUUID();
}

/* ==========================================
   MARKDOWN RENDERER
========================================== */

function Markdown({ content }) {
  return (
    <ReactMarkdown
      remarkPlugins={[remarkGfm]}
      components={{
        img: () => null,

        a: ({ node, ...props }) => (
          <a
            {...props}
            target="_blank"
            rel="noopener noreferrer"
          />
        ),
      }}
    >
      {content || ""}
    </ReactMarkdown>
  );
}

/* ==========================================
   CONFIRMATION DIALOG
========================================== */

function ConfirmDialog({
  title,
  description,
  confirmLabel,
  onCancel,
  onConfirm,
}) {
  const ref = useRef(null);

  useEffect(() => {
    const dialog = ref.current;

    if (dialog && !dialog.open) {
      dialog.showModal();
    }

    return () => {
      if (dialog?.open) {
        dialog.close();
      }
    };
  }, []);

  return (
    <dialog
      ref={ref}
      className="rag-confirm-dialog"
      aria-label={title}
      onCancel={(event) => {
        event.preventDefault();
        onCancel();
      }}
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          onCancel();
        }
      }}
    >
      <div className="rag-confirm-content">

        <button
          type="button"
          className="rag-dialog-close rag-icon-button"
          onClick={onCancel}
          aria-label="Close confirmation"
        >
          <X size={20} />
        </button>

        <h2>{title}</h2>

        <p>{description}</p>

        <div className="rag-confirm-actions">

          <button
            type="button"
            className="rag-secondary-button"
            onClick={onCancel}
            autoFocus
          >
            Cancel
          </button>

          <button
            type="button"
            className="rag-danger-button"
            onClick={onConfirm}
          >
            {confirmLabel}
          </button>

        </div>
      </div>
    </dialog>
  );
}

/* ==========================================
   CHAT MESSAGE COMPONENT
========================================== */

function ChatMessage({
  message,
  loading,
  canRegenerate,
  onRegenerate,
  onSourceClick,
}) {
  const [copied, setCopied] = useState(false);

  const timerRef = useRef(null);

  useEffect(() => {
    return () => clearTimeout(timerRef.current);
  }, []);

  async function copyAnswer() {
    try {
      await navigator.clipboard.writeText(
        message.content
      );

      setCopied(true);

      clearTimeout(timerRef.current);

      timerRef.current = setTimeout(() => {
        setCopied(false);
      }, 1800);

    } catch {
      toast.error("Unable to copy response.");
    }
  }

  if (message.role === "user") {
    return (
      <div className="rag-message rag-user-message">

        <div className="rag-user-bubble">
          {message.content}
        </div>

      </div>
    );
  }

  const sources = Array.isArray(message.sources)
    ? message.sources
    : [];

  return (
    <article className="rag-message rag-assistant-message">

      {message.content && (
        <div className="rag-markdown">

          <Markdown content={message.content} />

          {message.streaming && (
            <span className="rag-stream-cursor" />
          )}

        </div>
      )}

      {!message.content && message.streaming && (
        <div className="rag-thinking">

          <span className="rag-thinking-dot" />
          <span className="rag-thinking-dot" />
          <span className="rag-thinking-dot" />

          <span>
            {message.metadata
              ? "Preparing answer..."
              : "Searching document..."}
          </span>

        </div>
      )}

      {!message.streaming && sources.length > 0 && (
        <div className="rag-sources">

          <div className="rag-sources-heading">
            <BookOpen size={15} />
            <span>Retrieved source pages</span>
          </div>

          <div className="rag-source-list">

            {sources.map((source) => (
              <button
                key={source.pageNumber}
                type="button"
                className="rag-source-button"
                title={
                  `${source.selectedChunks || 1} retrieved chunks`
                }
                onClick={() =>
                  onSourceClick(source.pageNumber)
                }
              >
                <FileText size={13} />
                Page {source.pageNumber}
              </button>
            ))}

          </div>

        </div>
      )}

      {!message.streaming &&
        message.result?.aiInvoked === false && (
          <div className="rag-response-status">

            <Database size={14} />

            No matching document context

          </div>
        )}

      {message.stopped && (
        <div className="rag-response-status">

          <Square size={12} />

          Generation stopped

        </div>
      )}

      {message.incomplete && (
        <div className="rag-response-status rag-text-danger">

          <AlertCircle size={14} />

          Response interrupted. You can regenerate it.

        </div>
      )}

      {!message.streaming && (
        <div className="rag-message-actions">

          <button
            type="button"
            className="rag-icon-button"
            title="Copy response"
            aria-label="Copy response"
            disabled={!message.content}
            onClick={copyAnswer}
          >
            {copied ? (
              <Check size={16} />
            ) : (
              <Copy size={16} />
            )}
          </button>

          {canRegenerate && (
            <button
              type="button"
              className="rag-icon-button"
              title="Regenerate response"
              aria-label="Regenerate response"
              disabled={loading}
              onClick={onRegenerate}
            >
              <RefreshCw size={16} />
            </button>
          )}

          {Number.isFinite(
            message.result?.totalTimeMs
          ) && (
            <span className="rag-answer-time">
              {(message.result.totalTimeMs / 1000)
                .toFixed(2)}s
            </span>
          )}

        </div>
      )}

    </article>
  );
}

/* ==========================================
   AUTHENTICATED WORKSPACE WRAPPER
========================================== */

export default function DocumentTool() {
  const { user } = useAuth();

  const owner = String(user?.email || "")
    .trim()
    .toLowerCase();

  if (!owner) {
    return (
      <main className="rag-root rag-upload-screen">

        <div className="rag-upload-container">

          <div className="rag-upload-card">

            <AlertCircle size={24} />

            <p>Please sign in to access your workspace.</p>

          </div>

        </div>

      </main>
    );
  }

  return (
    <DocumentWorkspace
      key={owner}
      owner={owner}
    />
  );
}

/* ==========================================
   MAIN DOCUMENT WORKSPACE
========================================== */

function DocumentWorkspace({ owner }) {

  /* ========================================
     DOCUMENT STATE
  ======================================== */

  const [files, setFiles] = useState([]);

  const [fileVersion, setFileVersion] =
    useState(0);

  const [prepared, setPrepared] =
    useState(null);

  /* ========================================
     CHAT STATE
  ======================================== */

  const [messages, setMessages] =
    useState([]);

  const [input, setInput] = useState("");

  const [loading, setLoading] =
    useState(false);

  const [error, setError] = useState("");

  const [seconds, setSeconds] = useState(0);

  /* ========================================
     VIEWER STATE
  ======================================== */

  const [page, setPage] = useState(1);

  const [previewHidden, setPreviewHidden] =
    useState(false);

  const [confirmation, setConfirmation] =
    useState(null);

  /* ========================================
     PERSISTENCE STATE
  ======================================== */

  const [restoring, setRestoring] =
    useState(true);

  const [storageStatus, setStorageStatus] =
    useState("idle");

  const [storageEnabled, setStorageEnabled] =
    useState(true);

  /* ========================================
     REFERENCES
  ======================================== */

  const controllerRef = useRef(null);

  const requestVersionRef = useRef(0);

  const mountedRef = useRef(false);

  const chatRef = useRef(null);

  const inputRef = useRef(null);

  const autoScrollRef = useRef(true);

  const storageQueueRef = useRef(
    Promise.resolve()
  );

  const storageRevisionRef = useRef(0);

  const storageWarningRef = useRef(false);

  const file = files[0] || null;

  /* ========================================
     COMPONENT LIFECYCLE
  ======================================== */

  useEffect(() => {
    mountedRef.current = true;

    return () => {
      mountedRef.current = false;

      requestVersionRef.current += 1;

      controllerRef.current?.abort();
      controllerRef.current = null;
    };
  }, []);

  /* ========================================
     RESTORE SAVED WORKSPACE
  ======================================== */

  useEffect(() => {
    let active = true;

    async function restoreWorkspace() {
      setRestoring(true);

      try {
        const saved = await loadWorkspace(owner);

        if (!active) return;

        if (saved?.prepared) {

          setPrepared(saved.prepared);

          setMessages(saved.messages || []);

          setInput(saved.input || "");

          setPage(saved.page || 1);

          setPreviewHidden(
            Boolean(saved.previewHidden)
          );

          setStorageStatus("saved");

          setLoading(false);

          setSeconds(0);

          setError("");

          autoScrollRef.current = true;
        }

      } catch (exception) {
        if (!active) return;

        console.error(
          "Workspace restoration failed:",
          exception
        );

        setStorageEnabled(false);

        setStorageStatus("error");

        toast.error(
          "Saved workspace could not be restored. Chat is still available."
        );

      } finally {
        if (active) {
          setRestoring(false);
        }
      }
    }

    restoreWorkspace();

    return () => {
      active = false;
    };

  }, [owner]);

  /* ========================================
     SERIALIZED STORAGE OPERATIONS
  ======================================== */

  function enqueueStorage(operation) {

    const task = storageQueueRef.current
      .catch(() => {})
      .then(operation);

    storageQueueRef.current = task.catch(
      () => {}
    );

    return task;
  }

  function reportStorageError(exception) {

    console.error(
      "Workspace storage failed:",
      exception
    );

    if (!mountedRef.current) return;

    setStorageStatus("error");

    if (!storageWarningRef.current) {

      storageWarningRef.current = true;

      toast.error(
        "Workspace could not be saved locally."
      );
    }
  }

  /* ========================================
     AUTOMATIC WORKSPACE PERSISTENCE
  ======================================== */

  useEffect(() => {

    if (
      restoring ||
      !storageEnabled ||
      !prepared
    ) {
      return;
    }

    const revision =
      ++storageRevisionRef.current;

    const snapshot = {
      prepared,
      messages,
      input,
      page,
      previewHidden,
    };

    setStorageStatus("saving");

    enqueueStorage(async () => {

      // Skip outdated snapshots waiting in queue.

      if (
        revision !== storageRevisionRef.current
      ) {
        return false;
      }

      await saveWorkspace(owner, snapshot);

      return true;

    })
      .then((saved) => {

        if (
          saved &&
          mountedRef.current &&
          revision === storageRevisionRef.current
        ) {
          setStorageStatus("saved");

          storageWarningRef.current = false;
        }

      })
      .catch((exception) => {

        if (
          revision === storageRevisionRef.current
        ) {
          reportStorageError(exception);
        }

      });

  }, [
    owner,
    restoring,
    storageEnabled,
    prepared,
    messages,
    input,
    page,
    previewHidden,
  ]);

  /* ========================================
     REMOVE SAVED WORKSPACE
  ======================================== */

  function removeSavedWorkspace() {

    storageRevisionRef.current += 1;

    const revision =
      storageRevisionRef.current;

    setStorageStatus("saving");

    enqueueStorage(async () => {

      await deleteWorkspace(owner);

    })
      .then(() => {

        if (
          mountedRef.current &&
          revision === storageRevisionRef.current
        ) {
          setStorageStatus("idle");
        }

      })
      .catch(reportStorageError);
  }

  /* ========================================
     GENERATION TIMER
  ======================================== */

  useEffect(() => {

    if (!loading) return;

    const started = Date.now();

    const timer = setInterval(() => {

      setSeconds(
        Math.floor(
          (Date.now() - started) / 1000
        )
      );

    }, 1000);

    return () => clearInterval(timer);

  }, [loading]);

  /* ========================================
     AUTOMATIC CHAT SCROLL
  ======================================== */

  useEffect(() => {

    if (
      chatRef.current &&
      autoScrollRef.current
    ) {
      chatRef.current.scrollTop =
        chatRef.current.scrollHeight;
    }

  }, [messages, loading, error]);

  /* ========================================
     AUTO RESIZE TEXTAREA
  ======================================== */

  useEffect(() => {

    const textarea = inputRef.current;

    if (!textarea) return;

    textarea.style.height = "auto";

    textarea.style.height =
      `${Math.min(
        textarea.scrollHeight,
        150
      )}px`;

  }, [input, prepared]);

  useEffect(() => {

    if (prepared && !restoring) {
      inputRef.current?.focus();
    }

  }, [prepared, restoring]);

  /* ========================================
     CANCEL ACTIVE AI REQUEST
  ======================================== */

  function invalidateRequest() {

    requestVersionRef.current += 1;

    controllerRef.current?.abort();

    controllerRef.current = null;

    setLoading(false);

    setSeconds(0);
  }

  /* ========================================
     CLEAR CONVERSATION
  ======================================== */

  function clearConversation() {

    invalidateRequest();

    setMessages([]);

    setInput("");

    setError("");

    autoScrollRef.current = true;
  }

  /* ========================================
     RESET DOCUMENT
  ======================================== */

  function resetDocument() {

    clearConversation();

    removeSavedWorkspace();

    setPrepared(null);

    setFiles([]);

    setPage(1);

    setPreviewHidden(false);

    setConfirmation(null);

    setFileVersion(
      (value) => value + 1
    );
  }

  /* ========================================
     FILE SELECTION
  ======================================== */

  function handleFiles(nextFiles) {

    const selected = Array.isArray(nextFiles)
      ? nextFiles[0]
      : null;

    if (!selected) {
      resetDocument();
      return;
    }

    if (!/\.pdf$/i.test(selected.name)) {

      toast.error(
        "Select a valid PDF document."
      );

      return;
    }

    if (
      selected.size < 5 ||
      selected.size > UPLOAD_CONFIG.MAX_FILE_SIZE
    ) {

      toast.error(
        `PDF must be valid and no larger than ${UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}.`
      );

      return;
    }

    clearConversation();

    removeSavedWorkspace();

    setPrepared(null);

    setPage(1);

    setPreviewHidden(false);

    setFiles([selected]);

    setFileVersion(
      (value) => value + 1
    );
  }

  /* ========================================
     OPEN PREPARED DOCUMENT
  ======================================== */

  function openWorkspace(document) {

    if (
      !document?.documentId ||
      !document.totalPages
    ) {

      toast.error("Document is not ready.");

      return;
    }

    setPrepared({
      ...document,

      fileName:
        file?.name ||
        document.fileName ||
        "Document.pdf",
    });

    setPage(1);

    setError("");

    setStorageEnabled(true);

    autoScrollRef.current = true;
  }

  /* ========================================
     SOURCE PAGE NAVIGATION
  ======================================== */

  function handleSourceClick(pageNumber) {

    if (
      !prepared ||
      !Number.isInteger(pageNumber) ||
      pageNumber < 1 ||
      pageNumber > prepared.totalPages
    ) {
      return;
    }

    setPreviewHidden(false);

    setPage(pageNumber);
  }

  /* ========================================
     UPDATE INDIVIDUAL MESSAGE
  ======================================== */

  function updateMessage(id, patch) {

    setMessages((previous) =>

      previous.map((message) =>

        message.id === id
          ? { ...message, ...patch }
          : message

      )

    );
  }

  /* ========================================
     STREAM AI RESPONSE
  ======================================== */

  async function requestAnswer(
    rawQuestion,
    replaceAnswerId = null
  ) {

    const question = String(
      rawQuestion || ""
    ).trim();

    if (
      !question ||
      !prepared ||
      restoring ||
      controllerRef.current
    ) {
      return;
    }

    if (
      question.length > MAX_QUESTION_LENGTH
    ) {

      setError(
        `Question must not exceed ${MAX_QUESTION_LENGTH} characters.`
      );

      return;
    }

    if (!getToken()) {

      toast.error("Please sign in again.");

      return;
    }

    const controller = new AbortController();

    controllerRef.current = controller;

    const version =
      ++requestVersionRef.current;

    const assistantId = createId();

    const assistant = {
      id: assistantId,
      role: "assistant",
      content: "",
      question,
      streaming: true,
      sources: [],
      metadata: null,
      result: null,
      stopped: false,
      incomplete: false,
    };

    let timedOut = false;

    let partialAnswer = "";

    const active = () =>

      mountedRef.current &&

      requestVersionRef.current === version;

    setError("");

    setSeconds(0);

    setLoading(true);

    autoScrollRef.current = true;

    if (replaceAnswerId) {

      setMessages((previous) =>

        previous.map((message) =>

          message.id === replaceAnswerId
            ? assistant
            : message

        )

      );

    } else {

      setMessages((previous) => [
        ...previous,

        {
          id: createId(),
          role: "user",
          content: question,
        },

        assistant,
      ]);

      setInput("");
    }

    const timeout = setTimeout(() => {

      timedOut = true;

      controller.abort();

    }, DOCUMENT_CONFIG.CHAT_TIMEOUT + 10000);

    try {

      const result = await streamDocumentChat({

        documentId: prepared.documentId,

        question,

        signal: controller.signal,

        onMetadata: (metadata) => {

          if (!active()) return;

          updateMessage(assistantId, {
            metadata,
            sources: metadata.sources || [],
          });

        },

        onChunk: (_, completeAnswer) => {

          if (!active()) return;

          partialAnswer = completeAnswer;

          updateMessage(assistantId, {
            content: completeAnswer,
          });

        },

      });

      if (!active()) return;

      updateMessage(assistantId, {
        content: result.analysis,
        sources: result.sources || [],
        result,
        streaming: false,
        incomplete: false,
        stopped: false,
      });

    } catch (exception) {

      if (!active()) return;

      const stopped =
        controller.signal.aborted &&
        !timedOut;

      updateMessage(assistantId, {

        content:
          exception.partialAnswer ||
          partialAnswer,

        streaming: false,

        stopped,

        incomplete: !stopped,

      });

      if (!stopped) {

        setError(

          timedOut

            ? "The AI request timed out. Please retry."

            : getDocumentErrorMessage(exception)

        );
      }

    } finally {

      clearTimeout(timeout);

      if (active()) {

        controllerRef.current = null;

        setLoading(false);

        inputRef.current?.focus();
      }
    }
  }

  /* ========================================
     STOP GENERATION
  ======================================== */

  function stopGeneration() {

    controllerRef.current?.abort();
  }

  /* ========================================
     SUBMIT QUESTION
  ======================================== */

  function submitQuestion(event) {

    event.preventDefault();

    requestAnswer(input);
  }

  function handleInputKeyDown(event) {

    if (
      event.key === "Enter" &&
      !event.shiftKey &&
      !event.nativeEvent.isComposing
    ) {

      event.preventDefault();

      if (!loading) {

        requestAnswer(input);
      }
    }
  }

  /* ========================================
     CHAT SCROLL TRACKING
  ======================================== */

  function handleChatScroll() {

    const element = chatRef.current;

    if (!element) return;

    autoScrollRef.current =

      element.scrollHeight -

      element.scrollTop -

      element.clientHeight < 100;
  }

  /* ========================================
     WORKSPACE RESTORATION SCREEN
  ======================================== */

  if (restoring) {

    return (
      <main className="rag-root rag-upload-screen">

        <div className="rag-upload-container">

          <div
            className="rag-upload-card"
            role="status"
            aria-live="polite"
            style={{
              display: "flex",
              flexDirection: "column",
              alignItems: "center",
              justifyContent: "center",
              minHeight: "280px",
              gap: "18px",
              textAlign: "center",
            }}
          >

            <div className="rag-file-symbol">

              <Database size={28} />

            </div>

            <h2>Restoring your workspace</h2>

            <p className="rag-upload-note">

              Loading your saved document and conversation...

            </p>

            <LoaderCircle
              size={25}
              className="rag-spin"
            />

          </div>

        </div>

      </main>
    );
  }

  /* ========================================
     UPLOAD AND PREPARATION SCREEN
  ======================================== */

  if (!prepared) {

    return (
      <main className="rag-root rag-upload-screen">

        <div className="rag-upload-container">

          {!file ? (

            <div className="rag-upload-card">

              <SavedPdfPicker onOpen={openWorkspace} />
              <FileUploader
                files={files}
                setFiles={handleFiles}
                mode="pdf"
                multiple={false}
                accept="application/pdf,.pdf"
                maxPdfSize={
                  UPLOAD_CONFIG.MAX_FILE_SIZE
                }
                disabled={false}
              />

              <p className="rag-upload-note">

                PDF documents up to {UPLOAD_CONFIG.MAX_FILE_SIZE_LABEL}.

                Searchable text is required for AI chat.

              </p>

            </div>

          ) : (

            <LargePdfUpload
              key={fileVersion}
              file={file}
              onReady={openWorkspace}
              onCancel={resetDocument}
            />

          )}

        </div>

      </main>
    );
  }

  /* ========================================
     DOCUMENT CHAT WORKSPACE
  ======================================== */

  return (
    <main className="rag-root rag-workspace">

      {/* DOCUMENT TOOLBAR */}

      <header className="rag-document-toolbar">

        <div className="rag-document-identity">

          <div className="rag-file-symbol">

            <FileText size={23} />

          </div>

          <div className="rag-file-details">

            <strong
              title={
                file?.name ||
                prepared.fileName
              }
            >
              {file?.name || prepared.fileName}
            </strong>

            <span>

              {formatBytes(
                prepared.fileSizeBytes
              )}

              {" · "}

              {Number(
                prepared.totalPages || 0
              ).toLocaleString()} pages

              {" · "}

              {Number(
                prepared.totalChunks || 0
              ).toLocaleString()} chunks

            </span>

          </div>

        </div>

        <div className="rag-toolbar-actions">

          <span className="rag-ready-badge">

            <CheckCircle2 size={14} />

            Ready

          </span>

          <button
            type="button"
            className="rag-icon-button"
            title={
              previewHidden
                ? "Show PDF preview"
                : "Hide PDF preview"
            }
            aria-label="Toggle PDF preview"
            onClick={() =>
              setPreviewHidden(
                (value) => !value
              )
            }
          >
            {previewHidden ? (

              <PanelLeftOpen size={20} />

            ) : (

              <PanelLeftClose size={20} />

            )}
          </button>

          <button
            type="button"
            className="rag-secondary-button"
            onClick={() =>
              setConfirmation("replace")
            }
          >

            <RefreshCw size={15} />

            Replace PDF

          </button>

        </div>

      </header>

      {/* SPLIT WORKSPACE */}

      <div
        className={[
          "rag-split-layout",
          previewHidden
            ? "rag-preview-hidden"
            : "",
        ].join(" ")}
      >

        {/* PDF VIEWER */}

        {!previewHidden && (

          <DocumentPdfViewer
            key={prepared.documentId}
            documentId={prepared.documentId}
            expectedPages={prepared.totalPages}
            page={page}
            onPageChange={setPage}
          />

        )}

        {/* AI CHAT PANEL */}

        <section className="rag-chat-panel">

          <header className="rag-panel-header">

            <div
              style={{
                display: "flex",
                alignItems: "center",
                gap: "12px",
                flexWrap: "wrap",
              }}
            >

              <strong>Conversation</strong>

              {/* STORAGE STATUS */}

              <span
                role="status"
                aria-live="polite"
                style={{
                  display: "inline-flex",
                  alignItems: "center",
                  gap: "5px",
                  fontSize: "11px",
                  fontWeight: 500,

                  color:
                    storageStatus === "error"
                      ? "#ef4444"
                      : storageStatus === "saved"
                      ? "#10b981"
                      : "var(--dm-muted, #94a3b8)",
                }}
              >

                {storageStatus === "saving" && (
                  <>
                    <LoaderCircle
                      size={12}
                      className="rag-spin"
                    />
                    Saving...
                  </>
                )}

                {storageStatus === "saved" && (
                  <>
                    <CheckCircle2 size={13} />
                    Saved locally
                  </>
                )}

                {storageStatus === "error" && (
                  <>
                    <AlertCircle size={13} />
                    Not saved
                  </>
                )}

              </span>

            </div>

            <button
              type="button"
              className="rag-icon-button"
              title="Clear conversation"
              aria-label="Clear conversation"
              disabled={
                !messages.length &&
                !input &&
                !loading
              }
              onClick={() =>
                setConfirmation("clear")
              }
            >

              <RotateCcw size={17} />

            </button>

          </header>

          {/* CHAT MESSAGES */}

          <div
            ref={chatRef}
            className={[
              "rag-chat-scroll",
              !messages.length
                ? "rag-empty-chat"
                : "",
            ].join(" ")}
            onScroll={handleChatScroll}
          >

            {!messages.length && (

              <div className="rag-welcome">

                <h1>How can I help you?</h1>

                <p>
                  Ask anything about your document.
                </p>

              </div>

            )}

            {messages.map((message, index) => (

              <ChatMessage
                key={message.id}
                message={message}
                loading={loading}
                canRegenerate={
                  message.role === "assistant" &&
                  Boolean(message.question) &&
                  index === messages.length - 1
                }
                onRegenerate={() =>
                  requestAnswer(
                    message.question,
                    message.id
                  )
                }
                onSourceClick={handleSourceClick}
              />

            ))}

            {error && (

              <div
                className="rag-error"
                role="alert"
              >

                <AlertCircle size={18} />

                <span>{error}</span>

                <button
                  type="button"
                  className="rag-icon-button"
                  aria-label="Dismiss error"
                  onClick={() => setError("")}
                >

                  <X size={16} />

                </button>

              </div>

            )}

          </div>

          {/* CHAT COMPOSER */}

          <footer className="rag-composer-area">

            {loading && (

              <div className="rag-generation-status">

                <LoaderCircle
                  size={14}
                  className="rag-spin"
                />

                <span>

                  Generating response · {seconds}s

                </span>

              </div>

            )}

            <form
              className="rag-composer"
              onSubmit={submitQuestion}
            >

              <textarea
                ref={inputRef}
                value={input}
                placeholder="Ask your PDF..."
                aria-label="Question about document"
                rows={1}
                maxLength={MAX_QUESTION_LENGTH}
                onChange={(event) =>
                  setInput(event.target.value)
                }
                onKeyDown={handleInputKeyDown}
              />

              <div className="rag-composer-bottom">

                <span className="rag-character-count">

                  {input.length.toLocaleString()}

                  {" / "}

                  {MAX_QUESTION_LENGTH.toLocaleString()}

                </span>

                {loading ? (

                  <button
                    type="button"
                    className="rag-send-button"
                    aria-label="Stop generation"
                    title="Stop generation"
                    onClick={stopGeneration}
                  >

                    <Square
                      size={16}
                      fill="currentColor"
                    />

                  </button>

                ) : (

                  <button
                    type="submit"
                    className="rag-send-button"
                    aria-label="Send question"
                    title="Send question"
                    disabled={!input.trim()}
                  >

                    <ArrowUp size={23} />

                  </button>

                )}

              </div>

            </form>

            <p className="rag-composer-note">

              Answers use retrieved document excerpts.

              Verify important information against the PDF.

            </p>

          </footer>

        </section>

      </div>

      {/* CONFIRMATION DIALOG */}

      {confirmation && (

        <ConfirmDialog

          title={
            confirmation === "replace"
              ? "Replace document?"
              : "Clear conversation?"
          }

          description={
            confirmation === "replace"

              ? "Your current conversation and saved workspace will be cleared. The stored PDF and its index will remain available in the backend cache."

              : "This will clear the current conversation and its locally saved messages without deleting your PDF or its index."
          }

          confirmLabel={
            confirmation === "replace"
              ? "Replace PDF"
              : "Clear chat"
          }

          onCancel={() =>
            setConfirmation(null)
          }

          onConfirm={() => {

            if (confirmation === "replace") {

              resetDocument();

            } else {

              clearConversation();

              setConfirmation(null);
            }
          }}

        />

      )}

    </main>
  );
}