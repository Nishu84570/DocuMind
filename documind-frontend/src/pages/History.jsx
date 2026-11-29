
import { useEffect, useMemo, useState } from "react";

import {
  FileText,
  Sparkles,
  Images,
  Layers3,
  Search,
  LayoutGrid,
  List,
  RefreshCw,
  ArrowUpRight,
  ArrowUpDown,
  CalendarDays,
  HardDrive,
  Copy,
  Download,
  Trash2,
  X,
  Check,
  AlertCircle,
  LoaderCircle,
  FolderOpen,
  ChevronLeft,
  ChevronRight,
  SlidersHorizontal,
  Cpu,
} from "lucide-react";

import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import toast from "react-hot-toast";

import { pdfApi } from "../api/api";
import LibraryAnalytics from "../components/LibraryAnalytics";

import "../styles/library.css";

/* ==========================================
   OPERATION CONFIGURATION
   ========================================== */

const OPERATIONS = {
  PDF_ANALYSIS: {
    label: "AI Analysis",
    icon: Sparkles,
    tone: "mint",
    description: "AI-generated document insights",
  },

  IMAGE_TO_PDF: {
    label: "PDF Conversion",
    icon: Images,
    tone: "peach",
    description: "Images converted into a PDF",
  },

  CONVERT_AND_ANALYZE: {
    label: "Convert & Analyze",
    icon: Layers3,
    tone: "purple",
    description: "PDF conversion with AI insights",
  },
};

const FILTERS = [
  { value: "all", label: "All documents" },
  { value: "PDF_ANALYSIS", label: "AI Analysis" },
  { value: "IMAGE_TO_PDF", label: "Conversions" },
  { value: "CONVERT_AND_ANALYZE", label: "Combined" },
];

const PAGE_SIZE = 9;

function getOperation(type) {
  return (
    OPERATIONS[type] || {
      label: "Other operation",
      icon: FileText,
      tone: "purple",
      description: "Previously saved document operation",
    }
  );
}

/* ==========================================
   FORMAT UTILITIES
   ========================================== */

function formatBytes(bytes) {
  const value = Number(bytes);

  if (!Number.isFinite(value) || value <= 0) {
    return "0 B";
  }

  const units = ["B", "KB", "MB", "GB", "TB"];

  const index = Math.min(
    Math.max(
      0,
      Math.floor(Math.log(value) / Math.log(1024))
    ),
    units.length - 1
  );

  return `${Number(
    (value / Math.pow(1024, index)).toFixed(1)
  )} ${units[index]}`;
}

function formatDate(value, includeTime = false) {
  if (!value) return "Unknown date";

  const date = new Date(value);

  if (Number.isNaN(date.getTime())) {
    return "Unknown date";
  }

  return new Intl.DateTimeFormat("en-IN", {
    day: "2-digit",
    month: "short",
    year: "numeric",

    ...(includeTime
      ? {
          hour: "2-digit",
          minute: "2-digit",
        }
      : {}),
  }).format(date);
}

function dateValue(value) {
  return new Date(value).getTime() || 0;
}

function exportText(
  content,
  filename,
  type = "text/plain"
) {
  const blob = new Blob([content], {
    type: `${type};charset=utf-8`,
  });

  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");

  anchor.href = url;
  anchor.download = filename;

  document.body.appendChild(anchor);

  anchor.click();
  anchor.remove();

  window.setTimeout(() => {
    URL.revokeObjectURL(url);
  }, 1000);
}

/* ==========================================
   ICON BUTTON
   ========================================== */

function IconButton({
  icon: Icon,
  label,
  onClick,
  danger = false,
  disabled = false,
}) {
  return (
    <button
      type="button"
      className={`dl-icon-button ${
        danger ? "dl-delete-icon" : ""
      }`}
      title={label}
      aria-label={label}
      onClick={onClick}
      disabled={disabled}
    >
      <Icon size={18} />
    </button>
  );
}

/* ==========================================
   DOCUMENT KPI
   ========================================== */

function LibraryKpi({
  icon: Icon,
  label,
  value,
  tone,
}) {
  return (
    <article className={`dl-kpi dl-tone-${tone}`}>
      <div className="dl-kpi-icon">
        <Icon size={23} strokeWidth={1.7} />
      </div>

      <strong>{value}</strong>
      <span>{label}</span>
    </article>
  );
}

/* ==========================================
   DOCUMENT CARD
   ========================================== */

function DocumentCard({
  document,
  onOpen,
  onDelete,
}) {
  const operation = getOperation(
    document.operationType
  );

  const Icon = operation.icon;

  return (
    <article
      className={`dl-document-card dl-tone-${operation.tone}`}
    >
      <div className="dl-document-top">
        <div className="dl-document-icon">
          <Icon size={28} strokeWidth={1.7} />
        </div>

        <IconButton
          icon={Trash2}
          label="Delete document record"
          danger
          onClick={() => onDelete(document)}
        />
      </div>

      <span className="dl-operation-label">
        {operation.label}
      </span>

      <h3 title={document.sourceName}>
        {document.sourceName || "Untitled document"}
      </h3>

      <p className="dl-document-description">
        {operation.description}
      </p>

      <div className="dl-document-meta">
        <span>
          <FileText size={15} />
          {document.pageCount || 0} pages
        </span>

        <span>
          <HardDrive size={15} />
          {formatBytes(document.pdfSizeBytes)}
        </span>
      </div>

      <div className="dl-document-footer">
        <span className="dl-document-date">
          <CalendarDays size={14} />
          {formatDate(document.createdAt)}
        </span>

        <button
          type="button"
          className="dl-open-button"
          onClick={() => onOpen(document)}
        >
          Open
          <ArrowUpRight size={17} />
        </button>
      </div>
    </article>
  );
}

/* ==========================================
   DOCUMENT LIST
   ========================================== */

function DocumentList({
  documents,
  onOpen,
  onDelete,
}) {
  return (
    <div className="dl-table-container">
      <table className="dl-table">
        <thead>
          <tr>
            <th>Document name</th>
            <th>Operation</th>
            <th>Pages</th>
            <th>Size</th>
            <th>Created</th>
            <th>Actions</th>
          </tr>
        </thead>

        <tbody>
          {documents.map((document) => {
            const operation = getOperation(
              document.operationType
            );

            const Icon = operation.icon;

            return (
              <tr key={document.id}>
                <td>
                  <button
                    type="button"
                    className="dl-table-document"
                    onClick={() => onOpen(document)}
                  >
                    <div
                      className={`dl-table-icon dl-tone-${operation.tone}`}
                    >
                      <Icon size={21} />
                    </div>

                    <div>
                      <strong>
                        {document.sourceName ||
                          "Untitled document"}
                      </strong>

                      <small>
                        {operation.description}
                      </small>
                    </div>
                  </button>
                </td>

                <td>
                  <span
                    className={`dl-type-pill dl-tone-${operation.tone}`}
                  >
                    {operation.label}
                  </span>
                </td>

                <td>{document.pageCount || 0}</td>

                <td>
                  {formatBytes(document.pdfSizeBytes)}
                </td>

                <td>
                  {formatDate(document.createdAt)}
                </td>

                <td>
                  <div className="dl-table-actions">
                    <IconButton
                      icon={ArrowUpRight}
                      label="Open document"
                      onClick={() => onOpen(document)}
                    />

                    <IconButton
                      icon={Trash2}
                      label="Delete document"
                      danger
                      onClick={() => onDelete(document)}
                    />
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/* ==========================================
   DOCUMENT DETAILS DRAWER
   ========================================== */

function DocumentDrawer({
  document,
  loading,
  error,
  onClose,
  onRetry,
  onDelete,
}) {
  const [tab, setTab] = useState("overview");
  const [copied, setCopied] = useState(false);

  const operation = getOperation(
    document.operationType
  );

  const Icon = operation.icon;

  const hasAnalysis =
    typeof document.analysisResult === "string" &&
    document.analysisResult.trim().length > 0;

  useEffect(() => {
    function handleEscape(event) {
      if (event.key === "Escape") {
        onClose();
      }
    }

    const previousOverflow =
      window.document.body.style.overflow;

    window.document.body.style.overflow = "hidden";

    window.addEventListener(
      "keydown",
      handleEscape
    );

    return () => {
      window.removeEventListener(
        "keydown",
        handleEscape
      );

      window.document.body.style.overflow =
        previousOverflow;
    };
  }, [onClose]);

  useEffect(() => {
    if (!copied) return;

    const timer = window.setTimeout(
      () => setCopied(false),
      1800
    );

    return () => window.clearTimeout(timer);
  }, [copied]);

  async function copyAnalysis() {
    try {
      await navigator.clipboard.writeText(
        document.analysisResult
      );

      setCopied(true);

      toast.success("Content copied");
    } catch {
      toast.error("Unable to copy content");
    }
  }

  function downloadAnalysis() {
    const filename = (
      document.sourceName || "document"
    )
      .replace(/\.[^.]+$/, "")
      .replace(/[<>:"/\\|?*]/g, "_");

    exportText(
      document.analysisResult,
      `${filename}-analysis.md`,
      "text/markdown"
    );

    toast.success("Export started");
  }

  function downloadMetadata() {
    exportText(
      JSON.stringify(document, null, 2),
      `documind-record-${document.id}.json`,
      "application/json"
    );

    toast.success("Record export started");
  }

  const tabs = [
    ["overview", "Overview"],
    ["analysis", "AI content"],
    ["metadata", "Metadata"],
  ];

  return (
    <div
      className="dl-drawer-backdrop"
      onClick={onClose}
    >
      <aside
        className="dl-drawer"
        role="dialog"
        aria-modal="true"
        aria-labelledby="dl-drawer-title"
        onClick={(event) => event.stopPropagation()}
      >
        {/* DRAWER HEADER */}

        <div className="dl-drawer-header">
          <span>Document details</span>

          <button
            type="button"
            className="dl-icon-button"
            onClick={onClose}
            aria-label="Close document details"
            autoFocus
          >
            <X size={22} />
          </button>
        </div>

        <div className="dl-drawer-body">

          {/* DOCUMENT INFORMATION */}

          <div
            className={`dl-drawer-document dl-tone-${operation.tone}`}
          >
            <div className="dl-drawer-file-icon">
              <Icon size={35} strokeWidth={1.6} />
            </div>

            <span className="dl-operation-label">
              {operation.label}
            </span>

            <h2 id="dl-drawer-title">
              {document.sourceName ||
                "Untitled document"}
            </h2>

            <p>{operation.description}</p>
          </div>

          {/* DRAWER TABS */}

          <div className="dl-drawer-tabs">
            {tabs.map(([value, label]) => (
              <button
                type="button"
                key={value}
                className={
                  tab === value ? "active" : ""
                }
                aria-pressed={tab === value}
                onClick={() => setTab(value)}
              >
                {label}
              </button>
            ))}
          </div>

          {/* LOADING AND ERROR STATES */}

          {loading ? (
            <div
              className="dl-drawer-loading"
              role="status"
            >
              <LoaderCircle
                size={30}
                className="dl-spin"
              />

              <p>Loading document details...</p>
            </div>
          ) : error ? (
            <div
              className="dl-inline-error"
              role="alert"
            >
              <AlertCircle size={24} />

              <p>{error}</p>

              <button
                type="button"
                className="dl-primary"
                onClick={onRetry}
              >
                Try again
              </button>
            </div>
          ) : (
            <>
              {/* OVERVIEW TAB */}

              {tab === "overview" && (
                <div className="dl-tab-content">
                  <div className="dl-drawer-kpis">
                    <LibraryKpi
                      icon={FileText}
                      label="Pages"
                      value={document.pageCount || 0}
                      tone="purple"
                    />

                    <LibraryKpi
                      icon={HardDrive}
                      label="PDF size"
                      value={formatBytes(
                        document.pdfSizeBytes
                      )}
                      tone="peach"
                    />
                  </div>

                  <section className="dl-info-panel">
                    <h3>Document information</h3>

                    <div className="dl-info-row">
                      <CalendarDays size={18} />

                      <div>
                        <span>Created at</span>

                        <strong>
                          {formatDate(
                            document.createdAt,
                            true
                          )}
                        </strong>
                      </div>
                    </div>

                    <div className="dl-info-row">
                      <Cpu size={18} />

                      <div>
                        <span>AI model</span>

                        <strong>
                          {document.modelUsed ||
                            "Not applicable"}
                        </strong>
                      </div>
                    </div>

                    <div className="dl-info-row">
                      <Layers3 size={18} />

                      <div>
                        <span>Operation</span>

                        <strong>
                          {operation.label}
                        </strong>
                      </div>
                    </div>
                  </section>

                  {document.promptUsed && (
                    <section className="dl-prompt-panel">
                      <h3>
                        <Sparkles size={18} />
                        Prompt used
                      </h3>

                      <p>{document.promptUsed}</p>
                    </section>
                  )}

                  {hasAnalysis && (
                    <button
                      type="button"
                      className="dl-primary dl-full-button"
                      onClick={() => setTab("analysis")}
                    >
                      <Sparkles size={18} />

                      View saved AI content

                      <ArrowUpRight size={17} />
                    </button>
                  )}
                </div>
              )}

              {/* AI CONTENT TAB */}

              {tab === "analysis" && (
                <div className="dl-tab-content">
                  {hasAnalysis ? (
                    <>
                      <div className="dl-content-toolbar">
                        <h3>Saved AI content</h3>

                        <div>
                          <button
                            type="button"
                            className="dl-secondary"
                            onClick={copyAnalysis}
                          >
                            {copied ? (
                              <Check size={16} />
                            ) : (
                              <Copy size={16} />
                            )}

                            {copied ? "Copied" : "Copy"}
                          </button>

                          <button
                            type="button"
                            className="dl-secondary"
                            onClick={downloadAnalysis}
                          >
                            <Download size={16} />
                            Export
                          </button>
                        </div>
                      </div>

                      <article className="dl-markdown">
                        <ReactMarkdown
                          remarkPlugins={[remarkGfm]}
                        >
                          {document.analysisResult}
                        </ReactMarkdown>
                      </article>
                    </>
                  ) : (
                    <div className="dl-empty-content">
                      <FileText size={36} />

                      <h3>No saved AI content</h3>

                      <p>
                        This operation does not contain
                        a stored analysis result.
                      </p>
                    </div>
                  )}
                </div>
              )}

              {/* METADATA TAB */}

              {tab === "metadata" && (
                <div className="dl-tab-content">
                  <div className="dl-content-toolbar">
                    <h3>Document metadata</h3>

                    <button
                      type="button"
                      className="dl-secondary"
                      onClick={downloadMetadata}
                    >
                      <Download size={16} />
                      JSON
                    </button>
                  </div>

                  <div className="dl-metadata-panel">
                    {[
                      ["Record ID", document.id],
                      ["Source name", document.sourceName],
                      ["Operation type", document.operationType],
                      ["Page count", document.pageCount],
                      ["PDF size (bytes)", document.pdfSizeBytes],
                      ["Model used", document.modelUsed],
                      ["Created at", document.createdAt],
                    ].map(([label, value]) => (
                      <div key={label}>
                        <span>{label}</span>

                        <strong>{value ?? "—"}</strong>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </>
          )}

          <p className="dl-note">
            The library stores operation records
            and saved AI content. Original uploaded
            files and converted PDF binaries are
            not available for re-download from this library.
          </p>
        </div>

        {/* DRAWER FOOTER */}

        <div className="dl-drawer-footer">
          <button
            type="button"
            className="dl-secondary"
            onClick={onClose}
          >
            Close
          </button>

          <button
            type="button"
            className="dl-danger"
            disabled={loading}
            onClick={() => onDelete(document)}
          >
            <Trash2 size={17} />
            Delete record
          </button>
        </div>
      </aside>
    </div>
  );
}

/* ==========================================
   DELETE CONFIRMATION MODAL
   ========================================== */

function DeleteDialog({
  document,
  deleting,
  onCancel,
  onConfirm,
}) {
  useEffect(() => {
    function handleEscape(event) {
      if (event.key === "Escape" && !deleting) {
        onCancel();
      }
    }

    const previousOverflow =
      window.document.body.style.overflow;

    window.document.body.style.overflow = "hidden";

    window.addEventListener(
      "keydown",
      handleEscape
    );

    return () => {
      window.removeEventListener(
        "keydown",
        handleEscape
      );

      window.document.body.style.overflow =
        previousOverflow;
    };
  }, [deleting, onCancel]);

  return (
    <div
      className="dl-modal-backdrop"
      onClick={deleting ? undefined : onCancel}
    >
      <section
        className="dl-delete-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="dl-delete-title"
        onClick={(event) => event.stopPropagation()}
      >
        <div className="dl-delete-symbol">
          <Trash2 size={30} strokeWidth={1.7} />
        </div>

        <h2 id="dl-delete-title">
          Delete document record?
        </h2>

        <p>
          You are about to permanently remove
          this record and its saved AI content.
        </p>

        <div className="dl-delete-filename">
          <FileText size={21} />

          <strong>
            {document.sourceName ||
              "Untitled document"}
          </strong>
        </div>

        <div className="dl-delete-warning">
          <AlertCircle size={17} />

          This action cannot be undone.
        </div>

        <div className="dl-modal-actions">
          <button
            type="button"
            className="dl-secondary"
            disabled={deleting}
            onClick={onCancel}
            autoFocus
          >
            Cancel
          </button>

          <button
            type="button"
            className="dl-danger"
            disabled={deleting}
            onClick={onConfirm}
          >
            {deleting ? (
              <>
                <LoaderCircle
                  size={17}
                  className="dl-spin"
                />
                Deleting...
              </>
            ) : (
              <>
                <Trash2 size={17} />
                Delete permanently
              </>
            )}
          </button>
        </div>
      </section>
    </div>
  );
}

/* ==========================================
   LOADING SKELETON
   ========================================== */

function LibrarySkeleton() {
  return (
    <div
      className="dl-document-grid"
      aria-label="Loading documents"
      aria-busy="true"
    >
      {Array.from({ length: 6 }).map(
        (_, index) => (
          <div
            className="dl-skeleton-card"
            key={index}
          >
            <div className="dl-skeleton-icon" />
            <div className="dl-skeleton-line short" />
            <div className="dl-skeleton-line" />
            <div className="dl-skeleton-line medium" />
            <div className="dl-skeleton-footer" />
          </div>
        )
      )}
    </div>
  );
}

/* ==========================================
   MAIN LIBRARY COMPONENT
   ========================================== */

export default function History() {
  const [documents, setDocuments] = useState([]);

  const [loading, setLoading] = useState(true);

  const [error, setError] = useState("");

  const [refreshKey, setRefreshKey] = useState(0);

  const [search, setSearch] = useState("");

  const [filter, setFilter] = useState("all");

  const [sort, setSort] = useState("newest");

  const [page, setPage] = useState(1);

  const [view, setView] = useState(() => {
    try {
      return localStorage.getItem(
        "documind_library_view"
      ) === "list"
        ? "list"
        : "grid";
    } catch {
      return "grid";
    }
  });

  const [selected, setSelected] = useState(null);

  const [detailLoading, setDetailLoading] =
    useState(false);

  const [detailError, setDetailError] =
    useState("");

  const [detailRefresh, setDetailRefresh] =
    useState(0);

  const [deleteTarget, setDeleteTarget] =
    useState(null);

  const [deleting, setDeleting] =
    useState(false);

  /* ========================================
     LOAD HISTORY
     ======================================== */

  function loadDocuments() {
    setRefreshKey((previous) => previous + 1);
  }

  useEffect(() => {
    let active = true;

    async function fetchDocuments() {
      setLoading(true);
      setError("");

      try {
        const response = await pdfApi.history();

        const data = response?.data ?? response;

        if (!Array.isArray(data)) {
          throw new Error(
            "Invalid document history response."
          );
        }

        if (active) {
          setDocuments(data);
        }
      } catch (err) {
        if (active) {
          setError(
            err.message ||
              "Unable to load your library."
          );
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    fetchDocuments();

    return () => {
      active = false;
    };
  }, [refreshKey]);

  /* ========================================
     SAVE VIEW PREFERENCE
     ======================================== */

  useEffect(() => {
    try {
      localStorage.setItem(
        "documind_library_view",
        view
      );
    } catch {
      // Storage is optional.
    }
  }, [view]);

  /* ========================================
     CATEGORY COUNTS
     ======================================== */

  const categoryCounts = useMemo(() => {
    const counts = {
      all: documents.length,
    };

    documents.forEach((document) => {
      const type = document.operationType;

      counts[type] = (counts[type] || 0) + 1;
    });

    return counts;
  }, [documents]);

  /* ========================================
     SEARCH, FILTER AND SORT
     ======================================== */

  const filteredDocuments = useMemo(() => {
    const query = search.trim().toLowerCase();

    const result = documents.filter((item) => {
      const matchesFilter =
        filter === "all" ||
        item.operationType === filter;

      const searchableText = [
        item.sourceName,
        item.operationType,
        getOperation(item.operationType).label,
        item.modelUsed,
        item.promptUsed,
      ]
        .filter(Boolean)
        .join(" ")
        .toLowerCase();

      return (
        matchesFilter &&
        searchableText.includes(query)
      );
    });

    result.sort((a, b) => {
      switch (sort) {
        case "oldest":
          return (
            dateValue(a.createdAt) -
            dateValue(b.createdAt)
          );

        case "name":
          return String(
            a.sourceName || ""
          ).localeCompare(
            String(b.sourceName || "")
          );

        case "pages":
          return (
            (Number(b.pageCount) || 0) -
            (Number(a.pageCount) || 0)
          );

        case "size":
          return (
            (Number(b.pdfSizeBytes) || 0) -
            (Number(a.pdfSizeBytes) || 0)
          );

        default:
          return (
            dateValue(b.createdAt) -
            dateValue(a.createdAt)
          );
      }
    });

    return result;
  }, [documents, search, filter, sort]);

  /* ========================================
     PAGINATION
     ======================================== */

  const totalPages = Math.max(
    1,
    Math.ceil(filteredDocuments.length / PAGE_SIZE)
  );

  const currentPage = Math.min(page, totalPages);

  const visibleDocuments =
    filteredDocuments.slice(
      (currentPage - 1) * PAGE_SIZE,
      currentPage * PAGE_SIZE
    );

  function clearFilters() {
    setSearch("");
    setFilter("all");
    setSort("newest");
    setPage(1);
  }

  /* ========================================
     LOAD DOCUMENT DETAILS
     ======================================== */

  const selectedId = selected?.id;

  useEffect(() => {
    if (selectedId == null) return;

    let active = true;

    async function loadDetails() {
      setDetailLoading(true);
      setDetailError("");

      try {
        const response =
          await pdfApi.historyById(selectedId);

        const data = response?.data ?? response;

        if (!data || data.id == null) {
          throw new Error(
            "Invalid document details response."
          );
        }

        if (active) {
          setSelected((previous) =>
            previous?.id === selectedId
              ? data
              : previous
          );
        }
      } catch (err) {
        if (active) {
          setDetailError(
            err.message ||
              "Unable to load document details."
          );
        }
      } finally {
        if (active) {
          setDetailLoading(false);
        }
      }
    }

    loadDetails();

    return () => {
      active = false;
    };
  }, [selectedId, detailRefresh]);

  function openDocument(document) {
    setDetailError("");
    setDetailLoading(true);
    setSelected(document);

    setDetailRefresh(
      (previous) => previous + 1
    );
  }

  function retryDetails() {
    setDetailRefresh(
      (previous) => previous + 1
    );
  }

  /* ========================================
     DELETE DOCUMENT RECORD
     ======================================== */

  async function confirmDelete() {
    if (!deleteTarget || deleting) return;

    const id = deleteTarget.id;

    setDeleting(true);

    try {
      await pdfApi.deleteHistory(id);

      setDocuments((previous) =>
        previous.filter((item) => item.id !== id)
      );

      setSelected((previous) =>
        previous?.id === id ? null : previous
      );

      setDeleteTarget(null);

      toast.success("Document record deleted");
    } catch (err) {
      toast.error(
        err.message || "Unable to delete document."
      );
    } finally {
      setDeleting(false);
    }
  }

  /* ========================================
     MAIN RENDER
     ======================================== */

  return (
    <div className="dl-page">

      {/* ANALYTICS */}

      {!loading && !error && (
        <LibraryAnalytics records={documents} />
      )}

      {/* DOCUMENT COLLECTION */}

      <section
        className="dl-collection"
        aria-label="Saved documents"
      >
        <div className="dl-results-heading">
          <div>
            <h2>
              {filter === "all"
                ? "Your documents"
                : getOperation(filter).label}
            </h2>

            <p>
              Search, organize and revisit
              your saved documents.
            </p>
          </div>

          {!loading && !error && (
            <span>
              {filteredDocuments.length} records
            </span>
          )}
        </div>

        {/* SEARCH TOOLBAR */}

        <div className="dl-toolbar">
          <div className="dl-search">
            <Search size={19} />

            <input
              type="search"
              value={search}
              aria-label="Search documents"
              placeholder="Search documents, models, prompts..."
              onChange={(event) => {
                setSearch(event.target.value);
                setPage(1);
              }}
            />

            {search && (
              <button
                type="button"
                aria-label="Clear search"
                onClick={() => {
                  setSearch("");
                  setPage(1);
                }}
              >
                <X size={17} />
              </button>
            )}
          </div>

          <div className="dl-toolbar-right">
            <div className="dl-sort">
              <ArrowUpDown size={17} />

              <select
                aria-label="Sort documents"
                value={sort}
                onChange={(event) => {
                  setSort(event.target.value);
                  setPage(1);
                }}
              >
                <option value="newest">
                  Newest first
                </option>

                <option value="oldest">
                  Oldest first
                </option>

                <option value="name">
                  Name A–Z
                </option>

                <option value="pages">
                  Most pages
                </option>

                <option value="size">
                  Largest size
                </option>
              </select>
            </div>

            <div className="dl-view-switch">
              <button
                type="button"
                className={
                  view === "grid" ? "active" : ""
                }
                aria-label="Grid view"
                aria-pressed={view === "grid"}
                onClick={() => setView("grid")}
              >
                <LayoutGrid size={19} />
              </button>

              <button
                type="button"
                className={
                  view === "list" ? "active" : ""
                }
                aria-label="List view"
                aria-pressed={view === "list"}
                onClick={() => setView("list")}
              >
                <List size={21} />
              </button>
            </div>
          </div>
        </div>

        {/* CATEGORY FILTERS */}

        <div className="dl-filter-bar">
          <div className="dl-filter-tabs">
            {FILTERS.map((item) => (
              <button
                type="button"
                key={item.value}
                className={
                  filter === item.value ? "active" : ""
                }
                aria-pressed={filter === item.value}
                onClick={() => {
                  setFilter(item.value);
                  setPage(1);
                }}
              >
                {item.label}

                <span>
                  {loading || error
                    ? "—"
                    : categoryCounts[item.value] || 0}
                </span>
              </button>
            ))}
          </div>

          {(search ||
            filter !== "all" ||
            sort !== "newest") && (
            <button
              type="button"
              className="dl-clear-filters"
              onClick={clearFilters}
            >
              <SlidersHorizontal size={16} />
              Reset filters
            </button>
          )}
        </div>

        {/* DOCUMENT RESULTS */}

        {loading ? (
          <LibrarySkeleton />
        ) : error ? (
          <div
            className="dl-empty-state dl-error-state"
            role="alert"
          >
            <AlertCircle
              size={40}
              strokeWidth={1.5}
            />

            <h2>Unable to load library</h2>

            <p>{error}</p>

            <button
              type="button"
              className="dl-primary"
              onClick={loadDocuments}
            >
              <RefreshCw size={17} />
              Try again
            </button>
          </div>
        ) : !filteredDocuments.length ? (
          <div className="dl-empty-state">
            <div className="dl-empty-icon">
              {documents.length ? (
                <Search size={38} strokeWidth={1.5} />
              ) : (
                <FolderOpen size={38} strokeWidth={1.5} />
              )}
            </div>

            <h2>
              {documents.length
                ? "No matching documents"
                : "Your library is empty"}
            </h2>

            <p>
              {documents.length
                ? "Try a different search or reset your filters."
                : "Analyze a document or convert images to create saved document records."}
            </p>

            {documents.length > 0 && (
              <button
                type="button"
                className="dl-primary"
                onClick={clearFilters}
              >
                Clear filters
              </button>
            )}
          </div>
        ) : view === "grid" ? (
          <div className="dl-document-grid">
            {visibleDocuments.map((document) => (
              <DocumentCard
                key={document.id}
                document={document}
                onOpen={openDocument}
                onDelete={setDeleteTarget}
              />
            ))}
          </div>
        ) : (
          <DocumentList
            documents={visibleDocuments}
            onOpen={openDocument}
            onDelete={setDeleteTarget}
          />
        )}

        {/* PAGINATION */}

        {!loading &&
          !error &&
          filteredDocuments.length > 0 && (
            <footer className="dl-pagination">
              <span>
                Showing{" "}
                {(currentPage - 1) * PAGE_SIZE + 1}
                {"–"}
                {Math.min(
                  currentPage * PAGE_SIZE,
                  filteredDocuments.length
                )}
                {" of "}
                {filteredDocuments.length} records
              </span>

              <div className="dl-pagination-controls">
                <button
                  type="button"
                  className="dl-secondary"
                  disabled={currentPage === 1}
                  aria-label="Previous page"
                  onClick={() =>
                    setPage(currentPage - 1)
                  }
                >
                  <ChevronLeft size={18} />
                </button>

                <span className="dl-page-number">
                  {currentPage} / {totalPages}
                </span>

                <button
                  type="button"
                  className="dl-secondary"
                  disabled={currentPage === totalPages}
                  aria-label="Next page"
                  onClick={() =>
                    setPage(currentPage + 1)
                  }
                >
                  <ChevronRight size={18} />
                </button>
              </div>
            </footer>
          )}
      </section>

      {/* DOCUMENT DETAILS DRAWER */}

      {selected && !deleteTarget && (
        <DocumentDrawer
          key={selected.id}
          document={selected}
          loading={detailLoading}
          error={detailError}
          onClose={() => setSelected(null)}
          onRetry={retryDetails}
          onDelete={setDeleteTarget}
        />
      )}

      {/* DELETE CONFIRMATION */}

      {deleteTarget && (
        <DeleteDialog
          document={deleteTarget}
          deleting={deleting}
          onCancel={() => setDeleteTarget(null)}
          onConfirm={confirmDelete}
        />
      )}
    </div>
  );
}
