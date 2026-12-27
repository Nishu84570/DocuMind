import { deleteWorkspace } from "../api/workspaceStorage";
import {
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";

import { Link } from "react-router-dom";

import {
  BrainCircuit,
  MessageCircle,
  GraduationCap,
  BarChart3,
  Sparkles,
  FileText,
  Files,
  Search,
  RefreshCw,
  Send,
  Loader2,
  Trash2,
  CheckCircle2,
  ArrowRight,
  AlertCircle,
  BookOpen,
  Target,
  CalendarClock,
} from "lucide-react";

import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";

import api, { formatBytes } from "../api/api";
import { ensureDocumentReady } from "../api/documentApi";
import { loadWorkspace } from "../api/workspaceStorage";
import { getLearningProgress } from "../api/learningApi";
import { useAuth } from "../context/AuthContext";


import "../styles/ai-support.css";
import "../styles/ai-support-refined.css";

const ROOT = "/learning/support";

const TABS = [
  {
    id: "chat",
    label: "AI Chat",
    icon: MessageCircle,
  },
  {
    id: "practice",
    label: "Adaptive Practice",
    icon: GraduationCap,
  },
  {
    id: "progress",
    label: "Learning Progress",
    icon: BarChart3,
  },
];

const suggestions = [
  "How do I use DocuMind?",
  "Help me understand my current PDF.",
  "Teach me a topic step by step.",
  "Explain the important ideas from my PDFs.",
];

const asList = (value) =>
  Array.isArray(value) ? value : [];

const percent = (value) =>
  Math.min(100, Math.max(0, Number(value) || 0));

const level = (value) =>
  ({
    1: "Foundation",
    2: "Intermediate",
    3: "Advanced",
  }[value] || "Foundation");

// ==========================================
// LEARNING PROGRESS
// ==========================================

function ProgressView({
  progress,
  loading,
  error,
  onPractice,
  onRetry,
}) {
  const topics = asList(progress?.topics);

  const metrics = [
    [
      GraduationCap,
      "Quizzes completed",
      progress?.quizzesCompleted,
      "violet",
    ],
    [
      Target,
      "Answer accuracy",
      progress ? `${progress.accuracy}%` : "—",
      "blue",
    ],
    [
      BrainCircuit,
      "Average mastery",
      progress ? `${progress.averageMastery}%` : "—",
      "mint",
    ],
    [
      CalendarClock,
      "Topics due",
      progress?.dueTopics,
      "amber",
    ],
  ];

  return (
    <div className="asp-progress">

      {error && (
        <div className="asp-error" role="alert">
          <AlertCircle size={18} />
          <span>{error}</span>

          <button
            type="button"
            className="asp-action"
            onClick={onRetry}
          >
            Retry
          </button>
        </div>
      )}

      <div className="asp-metrics">
        {metrics.map(([Icon, label, value, tone]) => (
          <article
            className={`asp-metric ${tone}`}
            key={label}
          >
            <span className="asp-metric-icon">
              <Icon size={22} />
            </span>

            <span>{label}</span>
            <strong>{value ?? "—"}</strong>
          </article>
        ))}
      </div>

      <section className="asp-panel asp-topics">
        <h2 className="asp-heading">
          Topic mastery
        </h2>

        {loading ? (
          <p className="asp-muted" role="status">
            Loading learning progress...
          </p>
        ) : topics.length ? (
          <div className="asp-topic-grid">
            {topics.map((item) => (
              <article
                className="asp-topic"
                key={`${item.documentId}-${item.topic}`}
              >
                <div>
                  <strong>{item.topic}</strong>
                  <b>{percent(item.mastery)}%</b>
                </div>

                <div className="asp-track">
                  <span
                    style={{
                      width: `${percent(item.mastery)}%`,
                    }}
                  />
                </div>

                <p>
                  {level(item.difficulty)}
                  {" · "}
                  {item.quizzesCompleted} quizzes
                </p>

                <p>
                  Next review:{" "}
                  {item.nextReviewAt
                    ? new Date(
                        item.nextReviewAt
                      ).toLocaleDateString()
                    : "Not scheduled"}
                </p>
              </article>
            ))}
          </div>
        ) : (
          <div className="asp-empty">
            <Target size={29} />

            <p>
              {error
                ? "Progress unavailable."
                : "Complete a quiz to build your adaptive learning profile."}
            </p>
          </div>
        )}

        <button
          type="button"
          className="asp-primary"
          onClick={onPractice}
        >
          <GraduationCap size={17} />
          Open adaptive practice
        </button>
      </section>
    </div>
  );
}

// ==========================================
// CHAT MESSAGE
// ==========================================

function Message({ turn }) {
  return (
    <div className="asp-turn">

      <div className="asp-message asp-user-message">
        <div className="asp-user-bubble">
          {turn.question}
        </div>
      </div>

      <div className="asp-message asp-ai-message">
        <span className="asp-ai-avatar">
          <BrainCircuit size={19} />
        </span>

        <div className="asp-answer">
          <strong className="asp-assistant-label">
            DocuMind AI
          </strong>

          <div className="asp-markdown">
            <ReactMarkdown
              remarkPlugins={[remarkGfm]}
              skipHtml
              disallowedElements={["img"]}
              components={{
                a: ({ children }) => (
                  <span>{children}</span>
                ),
              }}
            >
              {turn.answer || ""}
            </ReactMarkdown>
          </div>

          {asList(turn.sources).length > 0 && (
            <div className="asp-sources">

              <strong>
                <BookOpen size={15} />
                Retrieved PDF excerpts
              </strong>

              <div className="asp-source-list">
                {turn.sources.map((source, index) => (
                  <span
                    key={`${source.documentId}-${source.pageNumber}-${index}`}
                    title={source.fileName}
                  >
                    <FileText size={13} />
                    {source.fileName}
                    {" · p. "}
                    {source.pageNumber}
                  </span>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

// ==========================================
// MAIN AI SUPPORT WORKSPACE
// ==========================================

function SupportWorkspace({ email }) {
  const [compactPanel, setCompactPanel] = useState('chat');


  const [tab, setTab] = useState("chat");
  const [practiceOpened, setPracticeOpened] =
    useState(false);

  const [documents, setDocuments] = useState([]);
  const [currentDocument, setCurrentDocument] =
    useState(null);

  const [selected, setSelected] = useState("");
  const [filter, setFilter] = useState("");

  const [turns, setTurns] = useState([]);
  const [conversations, setConversations] = useState([]);
  const [activeConversationId, setActiveConversationId] = useState("");
  const [hasEarlier, setHasEarlier] = useState(false);
  const chatKey = `documind.support.conversation:${email || "user"}`;
  const chatRef = useRef("");
  const scrollRestore = useRef(null);
  const [question, setQuestion] = useState("");
  const [pending, setPending] = useState("");

  const [busy, setBusy] = useState("");
  const [loading, setLoading] = useState(true);
  const [ready, setReady] = useState(false);

  const [error, setError] = useState("");
  const [documentError, setDocumentError] =
    useState("");

  const [refreshKey, setRefreshKey] = useState(0);

  const [progress, setProgress] = useState(null);
  const [progressLoading, setProgressLoading] =
    useState(true);

  const [progressError, setProgressError] =
    useState("");

  const [progressKey, setProgressKey] = useState(0);
  const [deleteTarget, setDeleteTarget] = useState(null);
  const deleteDialog = useRef(null);

  useEffect(() => {
    const dialog = deleteDialog.current;

    if (!dialog) return;

    if (deleteTarget && !dialog.open) {
      dialog.showModal();
    } else if (!deleteTarget && dialog.open) {
      dialog.close();
    }
  }, [deleteTarget]);

  const operation = useRef(null);
  const scroll = useRef(null);
  const composer = useRef(null);

  useEffect(
    () => () => operation.current?.abort(),
    []
  );

  // ========================================
  // LOAD DOCUMENT MEMORY AND CHAT HISTORY
  // ========================================

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;

    setLoading(true);
    setReady(false);
    setError("");
    setDocumentError("");

    async function load() {

      const [
        historyResult,
        documentResult,
        workspaceResult,
      ] = await Promise.allSettled([
        api.get(`${ROOT}/conversations`, { signal }),

        api.get(`${ROOT}/documents`, { signal }),

        email
          ? loadWorkspace(email)
          : Promise.resolve(null),
      ]);

      if (signal.aborted) return;

      if (historyResult.status === "fulfilled") {
        const list = asList(historyResult.value.data);
        setConversations(list);

        let remembered = chatRef.current;

        try {
          remembered = sessionStorage.getItem(chatKey) || remembered;
        } catch {}

        const id = remembered === "__draft__"
          ? ""
          : list.find(item => item.conversationId === remembered)?.conversationId
            || list[0]?.conversationId
            || "";


        try {
          const page = id
            ? (await api.get(`${ROOT}/conversations/${id}/history`, { signal })).data
            : [];

          if (signal.aborted) return;

          showHistoryPage(id, page);
        } catch (err) {
          if (signal.aborted) return;
          setError(err.message || "Could not restore conversation.");
        }
      } else {
        setError(historyResult.reason?.message || "Could not load chat history.");
      }

if (documentResult.status === "fulfilled") {

        let list = asList(
          documentResult.value.data
        );

        const saved =
          workspaceResult.status === "fulfilled"
            ? workspaceResult.value?.prepared
            : null;

        const existing = list.find(
          (doc) =>
            doc.documentId === saved?.documentId
        );

        if (
          existing &&
          saved?.fileName &&
          existing.fileName ===
            `PDF ${existing.documentId.slice(0, 12)}`
        ) {

          try {

            await api.post(
              `${ROOT}/documents/${existing.documentId}/name`,
              { fileName: saved.fileName },
              { signal }
            );

            list = asList(
              (
                await api.get(
                  `${ROOT}/documents`,
                  { signal }
                )
              ).data
            );

          } catch {
            // Filename restoration is optional.
          }
        }

        if (signal.aborted) return;

        setDocuments(list);

        setCurrentDocument(
          list.find(
            (doc) =>
              doc.documentId === saved?.documentId
          ) || null
        );

        setSelected((value) =>
          list.some(
            (doc) => doc.documentId === value
          )
            ? value
            : ""
        );

      } else {

        setDocumentError(
          documentResult.reason?.message ||
            "Could not load document memory."
        );
      }

      setLoading(false);
    }

    load();

    return () => controller.abort();

  }, [email, refreshKey]);

  // ========================================
  // REFRESH LEARNING PROFILE
  // ========================================

  

  useEffect(() => {
    if (scroll.current) {
      const restore = scrollRestore.current;

      if (restore) {
        scroll.current.scrollTop =
          restore.top + scroll.current.scrollHeight - restore.height;

        scrollRestore.current = null;
      } else {
        scroll.current.scrollTop = scroll.current.scrollHeight;
      }
    }
  }, [turns, pending, tab]);

  const selectedDoc = documents.find(
    (doc) => doc.documentId === selected
  );

  const visibleDocuments = useMemo(
    () => documents.filter((doc) =>
      `${doc.fileName} ${doc.documentId}`
        .toLowerCase()
        .includes(filter.trim().toLowerCase())
    ),
    [documents, filter]
  );

  const readyCount =
    documents.filter((doc) => doc.ready).length;

  function selectTab(id) {
    if (id === "practice") {
      setPracticeOpened(true);
    }

    setTab(id);
  }

  // ========================================
  // REQUEST CONCURRENCY
  // ========================================

  function startOperation(type) {

    if (operation.current || loading) return null;

    const controller = new AbortController();

    operation.current = controller;

    setBusy(type);
    setError("");
    setDeleteTarget(null);

    return controller;
  }

  function finishOperation(controller) {

    if (operation.current === controller) {

      operation.current = null;

      if (!controller.signal.aborted) {
        setBusy("");
      }
    }
  }

  // ========================================
  // SEND MESSAGE TO GEMINI
  // ========================================

  function activateConversation(id) {
    chatRef.current = id || "";
    setActiveConversationId(id || "");

    try {
      if (id) sessionStorage.setItem(chatKey, id);
      else sessionStorage.setItem(chatKey, "__draft__");
    } catch {}
  }

  function showHistoryPage(id, page) {
    scrollRestore.current = null;
    activateConversation(id);
    setTurns(asList(page));
    setHasEarlier(asList(page).length === 60);
    setReady(true);
  }

  async function openConversation(id) {
    if (!id || (id === chatRef.current && ready)) return;

    const controller = startOperation("switch");
    if (!controller) return;

    try {
      const { data } = await api.get(
        `${ROOT}/conversations/${id}/history`,
        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      showHistoryPage(id, data);
      setQuestion("");
      setSelected("");
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err.message || "Could not open conversation.");
      }
    } finally {
      finishOperation(controller);
    }
  }

  async function createConversation(controller) {
    const { data } = await api.post(
      `${ROOT}/conversations`,
      null,
      { signal: controller.signal }
    );

    if (controller.signal.aborted) return null;

    if (!data?.conversationId) {
      throw new Error("Could not create conversation.");
    }

    chatRef.current = data.conversationId;
    return data.conversationId;
  }

function newChat() {
    if (operation.current || loading) return;

    showHistoryPage("", []);
    setQuestion("");
    setError("");
    setDeleteTarget(null);

    requestAnimationFrame(() => composer.current?.focus());
  }

async function loadEarlier() {
    if (!activeConversationId || !hasEarlier || !turns.length) return;

    const controller = startOperation("earlier");
    if (!controller) return;

    try {
      const { data } = await api.get(
        `${ROOT}/conversations/${activeConversationId}/history`,
        {
          params: { before: turns[0].id },
          signal: controller.signal
        }
      );

      if (controller.signal.aborted) return;

      const older = asList(data);
      setHasEarlier(older.length === 60);

      if (older.length && scroll.current) {
        scrollRestore.current = {
          top: scroll.current.scrollTop,
          height: scroll.current.scrollHeight
        };
      }

      if (older.length) {
        setTurns(previous => [...older, ...previous]);
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err.message || "Could not load earlier messages.");
      }
    } finally {
      finishOperation(controller);
    }
  }

  async function sendMessage(event) {

    event?.preventDefault();

    const text = question.trim();

    if (
      !ready ||
      !text ||
      text.length > 4000 ||
      (selectedDoc && !selectedDoc.ready)
    ) return;

    const controller = startOperation("chat");

    if (!controller) return;

    setPending(text);
    setQuestion("");

    try {

      const conversationId =
        chatRef.current || await createConversation(controller);

      if (!conversationId || controller.signal.aborted) return;

      const { data } = await api.post(`${ROOT}/chat`,

        {
          question: text,
        conversationId,
        documentId: selected || null,

          currentDocumentId:
            currentDocument?.ready
              ? currentDocument.documentId
              : null,
        },

        {
          signal: controller.signal,
          timeout: 210000,
        }
      );

      if (controller.signal.aborted) return;

      if (!data || typeof data.answer !== "string") {
        throw new Error("Invalid AI response.");
      }

      activateConversation(conversationId);
      setTurns(previous => [...previous, data]);

      setConversations(previous => {
        const existing = previous.find(
          item => item.conversationId === conversationId
        );

        const updated = {
          ...existing,
          conversationId,
          title: !existing?.title || existing.title === "New chat"
            ? Array.from(text).slice(0, 80).join("")
            : existing.title,
          createdAt: existing?.createdAt ||
            data.createdAt || new Date().toISOString(),
          updatedAt: data.createdAt || new Date().toISOString()
        };

        return [
          updated,
          ...previous.filter(
            item => item.conversationId !== conversationId
          )
        ];
      });

    } catch (err) {

      if (!controller.signal.aborted) {

        setQuestion(text);

        setError(
          err.message ||
            "AI Support could not answer. Please retry."
        );
      }

    } finally {

      if (!controller.signal.aborted) {
        setPending("");
      }

      finishOperation(controller);
    }
  }

  // ========================================
  // PREPARE PREVIOUSLY UPLOADED PDF
  // ========================================

  async function prepare(doc) {

    const controller = startOperation(
      `prepare:${doc.documentId}`
    );

    if (!controller) return;

    try {

      await ensureDocumentReady(
        doc.documentId,
        { signal: controller.signal }
      );

      const { data } = await api.get(

        `${ROOT}/documents`,

        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      const list = asList(data);

      setDocuments(list);

      setCurrentDocument((previous) =>
        list.find(
          (item) =>
            item.documentId === previous?.documentId
        ) || null
      );

      if (
        list.some(
          (item) =>
            item.documentId === doc.documentId &&
            item.ready
        )
      ) {
        setSelected(doc.documentId);
      }

    } catch (err) {

      if (!controller.signal.aborted) {

        setError(
          err.message ||
            "Could not prepare this PDF."
        );
      }

    } finally {

      finishOperation(controller);
    }
  }

  // ========================================
  // CLEAR CHAT HISTORY
  // ========================================

  async function deletePdf() {
    const id = deleteTarget?.documentId;
    if (!id) return;

    const controller = startOperation(`delete-pdf:${id}`);
    if (!controller) return;

    try {
      await api.delete(
        `${ROOT}/documents/${id}`,
        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      setDocuments(previous =>
        previous.filter(doc => doc.documentId !== id)
      );

      setSelected(previous =>
        previous === id ? "" : previous
      );

      setCurrentDocument(previous =>
        previous?.documentId === id ? null : previous
      );

      if (email) {
        try {
          const saved = await loadWorkspace(email);

          if (saved?.prepared?.documentId === id) {
            await deleteWorkspace(email);
          }
        } catch {
          // Server deletion is complete even if local storage cleanup fails.
        }
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err.message || "Could not delete PDF.");
      }
    } finally {
      finishOperation(controller);
    }
  }

  async function clearChat() {
    const id = deleteTarget?.conversationId;
    if (!id) return;

    const controller = startOperation("clear");
    if (!controller) return;

    try {
      await api.delete(
        `${ROOT}/conversations/${id}`,
        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      setConversations(previous =>
        previous.filter(item => item.conversationId !== id)
      );

      if (chatRef.current === id) {
        showHistoryPage("", []);
        setQuestion("");
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err.message || "Could not delete conversation.");
      }
    } finally {
      finishOperation(controller);
    }
  }

return (
    <div className="asp-page">
      <dialog
  ref={deleteDialog}
  className="asp-delete-modal"
  aria-labelledby="asp-delete-title"
  onCancel={event => {
    event.preventDefault();
    setDeleteTarget(null);
  }}
>
  <div className="asp-delete-content">
    <span className="asp-delete-icon">
      <Trash2 size={26} />
    </span>

    <h2 id="asp-delete-title">
      {deleteTarget?.kind === "pdf"
        ? "Delete PDF?"
        : "Delete conversation?"}
    </h2>

    <p className="asp-delete-name">
      {deleteTarget?.kind === "pdf"
        ? deleteTarget.fileName
        : deleteTarget?.title || "Conversation"}
    </p>

    <p>
      {deleteTarget?.kind === "pdf"
        ? "This PDF and its AI search index will be permanently deleted. Your original local file and AI Chat history will remain safe."
        : "This conversation will be permanently deleted. Your PDFs and other chats will remain safe."}
    </p>

    <div className="asp-delete-actions">
      <button
        type="button"
        className="asp-cancel-delete"
        autoFocus
        onClick={() => setDeleteTarget(null)}
      >
        Cancel
      </button>

      <button
        type="button"
        className="asp-danger"
        onClick={() =>
          deleteTarget?.kind === "pdf"
            ? deletePdf()
            : clearChat()
        }
      >
        <Trash2 size={16} />

        {deleteTarget?.kind === "pdf"
          ? "Delete PDF"
          : "Delete Chat"}
      </button>
    </div>
  </div>
</dialog>

      <header className="asp-page-header">
        <h1 className="asp-heading">AI Chat</h1>
      </header>

      

      

        <div
  className="asp-workspace"
  data-compact-panel={compactPanel}
  onClick={(event) => {
    const target = event.target.closest?.(
      ".asp-history-open, .asp-new-chat, .asp-document-select, .asp-auto"
    );
    if (target && !target.disabled) setCompactPanel("chat");
  }}
>
  <nav className="asp-compact-nav" aria-label="AI workspace navigation">
    <button type="button" aria-pressed={compactPanel === "history"}
      onClick={() => setCompactPanel("history")}>
      History
    </button>
    <button type="button" aria-pressed={compactPanel === "chat"}
      onClick={() => setCompactPanel("chat")}>
      AI Chat
    </button>
    <button type="button" aria-pressed={compactPanel === "memory"}
      onClick={() => setCompactPanel("memory")}>
      PDFs
    </button>
  </nav>
<section className="asp-panel asp-history">
  <div className="asp-panel-header">
    <MessageCircle size={22} />

    <div className="asp-chat-title">
      <h2 className="asp-heading">Chat History</h2>
      <p>{conversations.length} conversations</p>
    </div>

    <button
      type="button"
      className="asp-icon-button"
      aria-label="Refresh chat history"
      disabled={Boolean(busy) || loading}
      onClick={() => setRefreshKey(key => key + 1)}
    >
      <RefreshCw size={16} />
    </button>
  </div>

  <button
    type="button"
    className="asp-primary asp-new-chat"
    disabled={Boolean(busy) || loading || !ready}
    onClick={newChat}
  >
    <MessageCircle size={18} /> New Chat
  </button>

  <div className="asp-history-list">
    {!conversations.length && (
      <div className="asp-history-empty">
        <MessageCircle size={27} />
        <p>Your conversations will appear here.</p>
      </div>
    )}

    {conversations.map(item => (
      <div
        key={item.conversationId}
        className={`asp-history-item ${
          activeConversationId === item.conversationId
            ? "selected" : ""
        }`}
      >
        <button
          type="button"
          className="asp-history-open"
          aria-pressed={activeConversationId === item.conversationId}
          disabled={Boolean(busy) || loading}
          onClick={() => openConversation(item.conversationId)}
        >
          <MessageCircle size={17} />

          <span className="asp-history-info">
            <strong title={item.title}>
              {item.title || "Conversation"}
            </strong>

            <small>
              {item.updatedAt
                ? new Date(item.updatedAt).toLocaleDateString()
                : ""}
            </small>
          </span>
        </button>

        <button
          type="button"
          className="asp-history-delete"
          title="Delete conversation"
          aria-label={`Delete ${item.title || "conversation"}`}
          disabled={Boolean(busy) || loading}
          onClick={() => setDeleteTarget(item)}
        >
          <Trash2 size={16} />
        </button>
      </div>
    ))}
  </div>
</section>

          {/* AI CHAT PANEL */}

          <section className="asp-panel asp-chat">

            <header className="asp-chat-header">

              <span className="asp-ai-avatar">
                <BrainCircuit size={22} />
              </span>

              <div className="asp-chat-title">
                <h2 className="asp-heading">
                  Your AI Assistant
                </h2>

                <p>{conversations.find(item => item.conversationId === activeConversationId)?.title || "Gemini - Adaptive tutor"}</p>
              </div>

              <span aria-hidden="true" />
            </header>

            

            <div
              className="asp-chat-scroll"
              ref={scroll}
              role="log"
              aria-label="AI conversation"
            >

              {loading ? (

                <div className="asp-empty">

                  <Loader2
                    className="asp-spin"
                    size={29}
                  />

                  <p>Restoring your conversation...</p>

                </div>

              ) : !turns.length && !pending ? (

                <div className="asp-welcome">

                  <span className="asp-welcome-icon">
                    <BrainCircuit
                      size={41}
                      strokeWidth={1.5}
                    />
                  </span>

                  <h2 className="asp-heading">
                    How can I help you?
                  </h2>

                  <p>
                    Ask anything, discuss a PDF,
                    or learn a topic at your pace.
                  </p>

                  <div className="asp-suggestions">

                    {suggestions.map((text) => (

                      <button
                        type="button"
                        key={text}

                        onClick={() => {
                          setQuestion(text);
                          composer.current?.focus();
                        }}

                        disabled={
                          Boolean(busy) || !ready
                        }
                      >
                        <Sparkles size={16} />

                        <span>{text}</span>

                        <ArrowRight size={15} />
                      </button>
                    ))}
                  </div>
                </div>

              ) : (

                <>

                  {hasEarlier && (
                    <button
                      type="button"
                      className="asp-earlier"
                      disabled={Boolean(busy)}
                      onClick={loadEarlier}
                    >
                      {busy === "earlier"
                        ? "Loading..."
                        : "Load earlier messages"}
                    </button>
                  )}
                  {turns.map((turn) => (
                    <Message
                      key={turn.id}
                      turn={turn}
                    />
                  ))}

                  {pending && (

                    <div className="asp-turn">

                      <div className="asp-message asp-user-message">

                        <div className="asp-user-bubble">
                          {pending}
                        </div>

                      </div>

                      <div className="asp-message asp-ai-message">

                        <span className="asp-ai-avatar">
                          <BrainCircuit size={19} />
                        </span>

                        <div
                          className="asp-thinking"
                          role="status"
                        >

                          <Loader2
                            className="asp-spin"
                            size={17}
                          />

                          Preparing your answer...

                        </div>

                      </div>

                    </div>
                  )}

                </>
              )}

            </div>

            {error && (

              <div className="asp-error" role="alert">

                <AlertCircle size={18} />

                <span>{error}</span>

                {!ready && (

                  <button
                    type="button"
                    className="asp-action"
                    onClick={() =>
                      setRefreshKey((key) => key + 1)
                    }
                  >
                    Retry
                  </button>
                )}

              </div>
            )}

            {/* CHAT COMPOSER */}

            <form
              className="asp-composer"
              onSubmit={sendMessage}
            >

              <div className="asp-context">

                <FileText size={15} />

                <span>
                  {selectedDoc

                    ? selectedDoc.fileName

                    : "Automatic document context"}
                </span>

              </div>

              {selectedDoc && !selectedDoc.ready && (

                <p className="asp-muted">
                  Prepare this PDF in Document Memory
                  before asking about it.
                </p>
              )}

              <div className="asp-input-row">
  <textarea
    ref={composer}
    rows={1}
    maxLength={4000}
    value={question}
    placeholder="Ask AI anything..."
    aria-label="Your message"
    disabled={Boolean(busy) || !ready || loading}
    onChange={event => setQuestion(event.target.value)}
    onKeyDown={event => {
      if (
        event.key === "Enter" &&
        !event.shiftKey &&
        !event.nativeEvent.isComposing
      ) {
        event.preventDefault();
        sendMessage();
      }
    }}
  />

  <button
    className="asp-send"
    type="submit"
    aria-label="Send message"
    disabled={
      !question.trim() ||
      Boolean(busy) ||
      !ready ||
      loading ||
      (selectedDoc && !selectedDoc.ready)
    }
  >
    {busy === "chat"
      ? <Loader2 className="asp-spin" size={18} />
      : <Send size={18} />}
  </button>
</div>

<div className="asp-composer-count">
  {question.length}/4000 - Shift + Enter for a new line
</div>
</form>

            <p className="asp-chat-note">
              AI can make mistakes.
              Verify important answers against the source.
            </p>

          </section>

          {/* DOCUMENT MEMORY SIDEBAR */}

          

            <section className="asp-panel asp-memory">
  <div className="asp-panel-header">
    <Files size={22} />

    <div className="asp-chat-title">
      <h2 className="asp-heading">Document Memory</h2>
      <p>{documents.length} PDFs / {readyCount} ready</p>
    </div>

    <button
      type="button"
      className="asp-icon-button"
      aria-label="Refresh documents"
      disabled={Boolean(busy) || loading}
      onClick={() => setRefreshKey(key => key + 1)}
    >
      <RefreshCw size={16} className={loading ? "asp-spin" : ""} />
    </button>
  </div>

              

              {documentError && (

                <p className="asp-error" role="alert">
                  {documentError}
                </p>
              )}

              <button
                type="button"

                className={`asp-auto ${
                  !selected ? "selected" : ""
                }`}

                aria-pressed={!selected}

                disabled={
                  Boolean(busy) || loading
                }

                onClick={() => setSelected("")}
              >

                <Sparkles size={18} />

                <span>Automatic / General</span>

                {!selected && (
                  <CheckCircle2 size={16} />
                )}

              </button>

              <div className="asp-filter">

                <Search size={16} />

                <input
                  aria-label="Search your PDFs"
                  placeholder="Search your PDFs"
                  value={filter}
                  onChange={(event) =>
                    setFilter(event.target.value)
                  }
                />

              </div>

              <div className="asp-documents">

                {!visibleDocuments.length && (

                  <p className="asp-muted">

                    {loading

                      ? "Loading documents..."

                      : filter

                        ? "No matching PDFs."

                        : "Upload a PDF in AI Studio to add it to your memory."}

                  </p>

                )}

                {visibleDocuments.map((doc) => (

                  <article

                    key={doc.documentId}

                    className={`asp-document ${
                      selected === doc.documentId
                        ? "selected"
                        : ""
                    }`}
                  >

                    <button
                      className="asp-document-select"
                      type="button"

                      aria-pressed={
                        selected === doc.documentId
                      }

                      disabled={Boolean(busy)}

                      onClick={() =>
                        setSelected(doc.documentId)
                      }
                    >

                      <span className="asp-doc-icon">
                        <FileText size={20} />
                      </span>

                      <span className="asp-doc-info">

                        <strong title={doc.fileName}>
                          {doc.fileName}
                        </strong>

                        <small>

                          {formatBytes(doc.fileSizeBytes)}

                          {doc.ready

                            ? ` · ${doc.totalPages} pages`

                            : ""}

                        </small>

                        <small
                          className={
                            doc.ready
                              ? "asp-ready"
                              : "asp-unready"
                          }
                        >

                          {doc.documentId ===
                            currentDocument?.documentId

                              ? "Current · "

                              : ""}

                          {doc.ready

                            ? "Ready"

                            : "Needs preparation"}

                        </small>

                      </span>

                      {selected === doc.documentId && (
                        <CheckCircle2 size={17} />
                      )}

                    </button>

                    <button
  type="button"
  className="asp-pdf-delete"
  title="Delete PDF"
  aria-label={`Delete ${doc.fileName}`}
  disabled={Boolean(busy) || loading}
  onClick={() => setDeleteTarget({
    kind: "pdf",
    documentId: doc.documentId,
    fileName: doc.fileName
  })}
>
  <Trash2 size={16} />
</button>

{!doc.ready && (

                      <button
                        type="button"
                        className="asp-prepare"

                        disabled={Boolean(busy)}

                        onClick={() => prepare(doc)}
                      >

                        {busy ===
                          `prepare:${doc.documentId}`

                          ? (
                            <>
                              <Loader2
                                size={14}
                                className="asp-spin"
                              />

                              Preparing...
                            </>
                          )

                          : "Prepare PDF"}

                      </button>

                    )}

                  </article>

                ))}

              </div>

              <Link
                className="asp-primary"
                to="/analyze"
              >

                <FileText size={17} />

                Upload PDF

                <ArrowRight size={16} />

              </Link>

            </section>

            {/* LEARNING PROFILE */}

            

          

        </div>

      

    </div>
  );
}

export default function AiSupportPage() {

  const { user } = useAuth();

  return (
    <SupportWorkspace
      key={user?.email || "user"}
      email={user?.email}
    />
  );
}