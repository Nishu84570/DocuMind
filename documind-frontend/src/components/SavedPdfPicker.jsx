import { useCallback, useEffect, useRef, useState } from "react";
import { Database, RefreshCw, FileText, ArrowRight, Loader2 } from "lucide-react";
import api, { formatBytes } from "../api/api";
import { ensureDocumentReady } from "../api/documentApi";
import "../styles/saved-pdfs.css";

export default function SavedPdfPicker({ onOpen }) {
  const [docs, setDocs] = useState([]);
  const [loading, setLoading] = useState(true);
  const [opening, setOpening] = useState(null);
  const [error, setError] = useState("");
  const listRequest = useRef(null);
  const openRequest = useRef(null);

  const refresh = useCallback(async () => {
    if (openRequest.current) return;

    listRequest.current?.abort();
    const controller = new AbortController();
    listRequest.current = controller;

    setLoading(true);
    setError("");

    try {
      const { data } = await api.get("/learning/support/documents", {
        signal: controller.signal,
        timeout: 30000
      });

      if (!controller.signal.aborted) {
        setDocs(Array.isArray(data) ? data : []);
      }
    } catch {
      if (!controller.signal.aborted) {
        setError("Unable to load saved PDFs. Please refresh.");
      }
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }, []);

  useEffect(() => {
    refresh();

    const onVisible = () => {
      if (document.visibilityState === "visible") refresh();
    };

    document.addEventListener("visibilitychange", onVisible);

    return () => {
      document.removeEventListener("visibilitychange", onVisible);
      listRequest.current?.abort();
      openRequest.current?.abort();
      openRequest.current = null;
    };
  }, [refresh]);

  async function openDocument(doc) {
    if (openRequest.current) return;

    const controller = new AbortController();
    openRequest.current = controller;

    setOpening(doc.documentId);
    setError("");

    try {
      const prepared = await ensureDocumentReady(doc.documentId, {
        signal: controller.signal
      });

      if (!controller.signal.aborted) {
        onOpen({
          ...prepared,
          fileName: doc.fileName,
          fileSizeBytes: doc.fileSizeBytes
        });
      }
    } catch (err) {
      if (!controller.signal.aborted) {
        setError(err.message || "Unable to open this PDF.");
      }
    } finally {
      if (openRequest.current === controller) {
        openRequest.current = null;
        if (!controller.signal.aborted) setOpening(null);
      }
    }
  }

  return (
    <section className="dm-saved-pdfs" aria-label="Saved PDFs">
      <div className="dm-saved-header">
        <Database size={20} />
        <h2>Saved PDFs</h2>
        <button type="button" onClick={refresh}
          disabled={loading || Boolean(opening)}
          aria-label="Refresh saved PDFs">
          <RefreshCw size={18} className={loading ? "rag-spin" : ""} />
        </button>
      </div>

      {error && <p role="alert" className="dm-saved-error">{error}</p>}

      {loading && !docs.length && (
        <p role="status">Loading your saved documents...</p>
      )}

      {!loading && !error && !docs.length && (
        <p>No saved PDFs yet.</p>
      )}

      <div className="dm-saved-list">
        {docs.map(doc => (
          <button
            type="button"
            className="dm-saved-document"
            key={doc.documentId}
            disabled={Boolean(opening)}
            onClick={() => openDocument(doc)}
          >
            <FileText size={22} />
            <span className="dm-saved-details">
              <strong>{doc.fileName || "Saved PDF"}</strong>
              <small>
                {formatBytes(doc.fileSizeBytes)}
                {doc.ready ? ` · ${doc.totalPages} pages` : " · Needs preparation"}
              </small>
            </span>
            <span className="dm-saved-open">
              {opening === doc.documentId
                ? <Loader2 size={18} className="rag-spin" />
                : <ArrowRight size={18} />}
            </span>
          </button>
        ))}
      </div>
    </section>
  );
}