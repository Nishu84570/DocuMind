import { useEffect, useRef, useState } from "react";

import {
  getDocument,
  GlobalWorkerOptions,
} from "pdfjs-dist";

import workerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url";

import {
  ChevronLeft,
  ChevronRight,
  ZoomIn,
  ZoomOut,
  RotateCw,
  Maximize,
  Minimize,
  LoaderCircle,
  AlertCircle,
  RefreshCw,
} from "lucide-react";

import {
  getDocumentPreviewConfig,
} from "../api/documentApi";

import { useAuth } from "../context/AuthContext";

/* ==========================================
   PDF.JS CONFIGURATION
========================================== */

GlobalWorkerOptions.workerSrc = workerUrl;

const MAX_CANVAS_PIXELS = 12_000_000;

const MIN_ZOOM = 0.5;
const MAX_ZOOM = 3;
const ZOOM_STEP = 0.25;

const VIEWER_STORAGE_PREFIX =
  "documind_pdf_viewer_v1";

/* ==========================================
   VIEWER STORAGE UTILITIES
========================================== */

function createStorageKey(email, documentId) {
  const owner = String(email || "")
    .trim()
    .toLowerCase();

  if (
    !owner ||
    !/^[a-f0-9]{64}$/.test(
      String(documentId || "")
    )
  ) {
    return null;
  }

  return [
    VIEWER_STORAGE_PREFIX,
    encodeURIComponent(owner),
    documentId,
  ].join(":");
}

function normalizeZoom(value) {
  const number = Number(value);

  if (!Number.isFinite(number)) {
    return 1;
  }

  return Math.max(
    MIN_ZOOM,
    Math.min(MAX_ZOOM, number)
  );
}

function normalizeRotation(value) {
  const number = Number(value);

  if (!Number.isFinite(number)) {
    return 0;
  }

  const normalized =
    ((number % 360) + 360) % 360;

  return [0, 90, 180, 270].includes(normalized)
    ? normalized
    : 0;
}

/* ==========================================
   RESTORE VIEWER SETTINGS
========================================== */

function loadViewerSettings(storageKey) {
  const defaults = {
    zoom: 1,
    rotation: 0,
  };

  if (!storageKey) {
    return defaults;
  }

  try {
    const stored =
      localStorage.getItem(storageKey);

    if (!stored) {
      return defaults;
    }

    const settings = JSON.parse(stored);

    if (!settings || settings.version !== 1) {
      return defaults;
    }

    return {
      zoom: normalizeZoom(settings.zoom),

      rotation: normalizeRotation(
        settings.rotation
      ),
    };

  } catch {
    return defaults;
  }
}

/* ==========================================
   SAVE VIEWER SETTINGS
========================================== */

function saveViewerSettings(
  storageKey,
  zoom,
  rotation
) {
  if (!storageKey) return;

  try {
    localStorage.setItem(
      storageKey,

      JSON.stringify({
        version: 1,

        zoom: normalizeZoom(zoom),

        rotation: normalizeRotation(rotation),

        updatedAt: Date.now(),
      })
    );

  } catch (exception) {
    console.warn(
      "Unable to persist PDF viewer settings:",
      exception
    );
  }
}

/* ==========================================
   AUTHENTICATED VIEWER WRAPPER
========================================== */

export default function DocumentPdfViewer(props) {
  const { user } = useAuth();

  const storageKey = createStorageKey(
    user?.email,
    props.documentId
  );

  return (
    <PersistentPdfViewer
      key={
        storageKey ||
        props.documentId ||
        "pdf-viewer"
      }
      {...props}
      storageKey={storageKey}
    />
  );
}

/* ==========================================
   PERSISTENT PDF VIEWER
========================================== */

function PersistentPdfViewer({
  documentId,
  page,
  onPageChange,
  expectedPages = 0,
  storageKey,
}) {

  /* ========================================
     PDF DOCUMENT STATE
  ======================================== */

  const [pdf, setPdf] = useState(null);

  const [totalPages, setTotalPages] =
    useState(0);

  /* ========================================
     PERSISTENT VIEWER STATE
  ======================================== */

  const [initialSettings] = useState(() =>
    loadViewerSettings(storageKey)
  );

  const [zoom, setZoom] = useState(
    initialSettings.zoom
  );

  const [rotation, setRotation] = useState(
    initialSettings.rotation
  );

  /* ========================================
     RUNTIME STATE
  ======================================== */

  const [loading, setLoading] =
    useState(true);

  const [rendering, setRendering] =
    useState(false);

  const [error, setError] = useState("");

  const [retry, setRetry] = useState(0);

  const [fullscreen, setFullscreen] =
    useState(false);

  const [pageInput, setPageInput] =
    useState(String(page));

  const [containerWidth, setContainerWidth] =
    useState(600);

  /* ========================================
     REFERENCES
  ======================================== */

  const viewerRef = useRef(null);

  const scrollRef = useRef(null);

  const canvasRef = useRef(null);

  const renderQueueRef = useRef(
    Promise.resolve()
  );

  /* ========================================
     AUTOMATIC VIEWER PERSISTENCE
  ======================================== */

  useEffect(() => {

    saveViewerSettings(
      storageKey,
      zoom,
      rotation
    );

  }, [
    storageKey,
    zoom,
    rotation,
  ]);

  /* ========================================
     RESPONSIVE CONTAINER OBSERVER
  ======================================== */

  useEffect(() => {

    const element = scrollRef.current;

    if (!element) return;

    function updateWidth(width) {
      if (width > 0) {
        setContainerWidth(
          Math.round(width)
        );
      }
    }

    updateWidth(element.clientWidth);

    if (
      typeof ResizeObserver === "undefined"
    ) {
      function handleResize() {
        updateWidth(element.clientWidth);
      }

      window.addEventListener(
        "resize",
        handleResize
      );

      return () => {
        window.removeEventListener(
          "resize",
          handleResize
        );
      };
    }

    const observer = new ResizeObserver(
      (entries) => {

        const width =
          entries[0]?.contentRect.width;

        updateWidth(width);

      }
    );

    observer.observe(element);

    return () => observer.disconnect();

  }, []);

  /* ========================================
     LOAD AUTHENTICATED PDF
  ======================================== */

  useEffect(() => {

    let disposed = false;

    let task;

    setPdf(null);

    setTotalPages(0);

    setLoading(true);

    setRendering(false);

    setError("");

    async function loadPdf() {

      try {

        task = getDocument({

          ...getDocumentPreviewConfig(
            documentId
          ),

          isEvalSupported: false,

        });

        const document = await task.promise;

        if (disposed) return;

        if (
          expectedPages > 0 &&
          document.numPages !== expectedPages
        ) {

          throw new Error(
            "Preview page count differs from the document index."
          );

        }

        setPdf(document);

        setTotalPages(document.numPages);

      } catch (exception) {

        if (!disposed) {

          setError(
            exception.message ||
            "Unable to load PDF preview."
          );

        }

      } finally {

        if (!disposed) {

          setLoading(false);

        }
      }
    }

    loadPdf();

    return () => {

      disposed = true;

      task?.destroy().catch(() => {});

    };

  }, [
    documentId,
    retry,
    expectedPages,
  ]);

  /* ========================================
     SYNCHRONIZE CURRENT PAGE
  ======================================== */

  useEffect(() => {

    setPageInput(String(page));

  }, [page]);

  /* ========================================
     MEMORY-OPTIMIZED PAGE RENDERING
  ======================================== */

  useEffect(() => {

    if (!pdf || !canvasRef.current) {
      return;
    }

    let cancelled = false;

    let renderTask = null;

    const canvas = canvasRef.current;

    setRendering(true);

    setError("");

    async function renderPage() {

      if (cancelled) return;

      try {

        const safePage = Math.min(

          pdf.numPages,

          Math.max(
            1,
            Math.trunc(Number(page) || 1)
          )

        );

        const pdfPage = await pdf.getPage(
          safePage
        );

        if (cancelled) return;

        /* ==================================
           ROTATION
        ================================== */

        const angle =
          (pdfPage.rotate + rotation) % 360;

        const original =
          pdfPage.getViewport({

            scale: 1,

            rotation: angle,

          });

        /* ==================================
           FIT-TO-WIDTH + ZOOM
        ================================== */

        const fitScale =

          Math.max(
            100,
            containerWidth - 32
          ) /

          original.width;

        const viewport =
          pdfPage.getViewport({

            scale: fitScale * zoom,

            rotation: angle,

          });

        /* ==================================
           CANVAS MEMORY PROTECTION
        ================================== */

        const pixelRatio = Math.min(

          window.devicePixelRatio || 1,

          2,

          Math.sqrt(

            MAX_CANVAS_PIXELS /

            Math.max(
              1,
              viewport.width *
              viewport.height
            )

          )

        );

        canvas.width = Math.max(

          1,

          Math.floor(
            viewport.width * pixelRatio
          )

        );

        canvas.height = Math.max(

          1,

          Math.floor(
            viewport.height * pixelRatio
          )

        );

        canvas.style.width =
          `${viewport.width}px`;

        canvas.style.height =
          `${viewport.height}px`;

        const context = canvas.getContext(
          "2d",
          {
            alpha: false,
          }
        );

        if (!context) {

          throw new Error(
            "Canvas rendering is unavailable."
          );

        }

        /* ==================================
           RENDER CURRENT PDF PAGE
        ================================== */

        renderTask = pdfPage.render({

          canvasContext: context,

          canvas,

          viewport,

          transform: [

            pixelRatio,
            0,
            0,
            pixelRatio,
            0,
            0,

          ],

        });

        await renderTask.promise;

        if (!cancelled) {

          setRendering(false);

        }

      } catch (exception) {

        if (!cancelled) {

          setRendering(false);

          if (
            exception.name !==
            "RenderingCancelledException"
          ) {

            setError(

              exception.message ||

              "Unable to render this PDF page."

            );

          }

        }

      }

    }

    /* ======================================
       SERIALIZED RENDER QUEUE
    ====================================== */

    renderQueueRef.current =

      renderQueueRef.current

        .catch(() => {})

        .then(renderPage);

    return () => {

      cancelled = true;

      renderTask?.cancel();

    };

  }, [

    pdf,

    page,

    zoom,

    rotation,

    containerWidth,

  ]);

  /* ========================================
     RESET SCROLL ON PAGE CHANGE
  ======================================== */

  useEffect(() => {

    scrollRef.current?.scrollTo({

      top: 0,

      left: 0,

    });

  }, [page]);

  /* ========================================
     FULLSCREEN TRACKING
  ======================================== */

  useEffect(() => {

    function handleFullscreenChange() {

      setFullscreen(

        document.fullscreenElement ===

        viewerRef.current

      );

    }

    document.addEventListener(

      "fullscreenchange",

      handleFullscreenChange

    );

    return () => {

      document.removeEventListener(

        "fullscreenchange",

        handleFullscreenChange

      );

    };

  }, []);

  /* ========================================
     PAGE NAVIGATION
  ======================================== */

  function changePage(value) {

    if (!totalPages) return;

    const rawValue = String(value).trim();

    if (!rawValue) {

      setPageInput(String(page));

      return;

    }

    const number = Number(rawValue);

    if (!Number.isFinite(number)) {

      setPageInput(String(page));

      return;

    }

    const next = Math.min(

      totalPages,

      Math.max(
        1,
        Math.trunc(number)
      )

    );

    setPageInput(String(next));

    onPageChange(next);

  }

  /* ========================================
     ZOOM CONTROLS
  ======================================== */

  function zoomIn() {

    setZoom((value) =>

      normalizeZoom(value + ZOOM_STEP)

    );

  }

  function zoomOut() {

    setZoom((value) =>

      normalizeZoom(value - ZOOM_STEP)

    );

  }

  function resetZoom() {

    setZoom(1);

  }

  /* ========================================
     ROTATION CONTROL
  ======================================== */

  function rotateClockwise() {

    setRotation((value) =>

      (value + 90) % 360

    );

  }

  /* ========================================
     FULLSCREEN CONTROL
  ======================================== */

  async function toggleFullscreen() {

    try {

      if (

        document.fullscreenElement ===

        viewerRef.current

      ) {

        await document.exitFullscreen();

      } else {

        if (
          !viewerRef.current?.requestFullscreen
        ) {
          throw new Error(
            "Fullscreen is unavailable."
          );
        }

        await viewerRef.current.requestFullscreen();

      }

    } catch (exception) {

      console.warn(

        "Fullscreen is unavailable:",

        exception

      );

    }

  }

  /* ========================================
     VIEWER INTERFACE
  ======================================== */

  return (

    <section

      className="rag-pdf-panel"

      ref={viewerRef}

    >

      {/* ==================================
          VIEWER HEADER
      ================================== */}

      <header className="rag-panel-header">

        <strong>Document preview</strong>

        <span>

          {totalPages

            ? `${totalPages.toLocaleString()} pages`

            : "PDF"}

        </span>

      </header>

      {/* ==================================
          PDF CONTROL TOOLBAR
      ================================== */}

      <div className="rag-pdf-controls">

        {/* PAGE NAVIGATION */}

        <div className="rag-control-group">

          <button

            type="button"

            className="rag-icon-button"

            title="Previous page"

            aria-label="Previous page"

            disabled={!pdf || page <= 1}

            onClick={() =>
              changePage(page - 1)
            }

          >

            <ChevronLeft size={19} />

          </button>

          <form

            className="rag-page-form"

            onSubmit={(event) => {

              event.preventDefault();

              changePage(pageInput);

            }}

          >

            <input

              aria-label="PDF page number"

              type="text"

              inputMode="numeric"

              value={pageInput}

              disabled={!pdf}

              onChange={(event) =>

                setPageInput(
                  event.target.value
                )

              }

              onBlur={() =>
                changePage(pageInput)
              }

            />

            <span>

              / {totalPages || "—"}

            </span>

          </form>

          <button

            type="button"

            className="rag-icon-button"

            title="Next page"

            aria-label="Next page"

            disabled={
              !pdf || page >= totalPages
            }

            onClick={() =>
              changePage(page + 1)
            }

          >

            <ChevronRight size={19} />

          </button>

        </div>

        {/* ZOOM AND ROTATION CONTROLS */}

        <div className="rag-control-group">

          <button

            type="button"

            className="rag-icon-button"

            title="Zoom out"

            aria-label="Zoom out"

            disabled={
              !pdf || zoom <= MIN_ZOOM
            }

            onClick={zoomOut}

          >

            <ZoomOut size={18} />

          </button>

          <button

            type="button"

            className="rag-zoom-value"

            title="Reset to fit width"

            aria-label="Reset zoom to fit width"

            disabled={!pdf}

            onClick={resetZoom}

          >

            {Math.round(zoom * 100)}%

          </button>

          <button

            type="button"

            className="rag-icon-button"

            title="Zoom in"

            aria-label="Zoom in"

            disabled={
              !pdf || zoom >= MAX_ZOOM
            }

            onClick={zoomIn}

          >

            <ZoomIn size={18} />

          </button>

          <button

            type="button"

            className="rag-icon-button"

            title={`Rotate clockwise (${rotation}°)`}

            aria-label="Rotate clockwise"

            disabled={!pdf}

            onClick={rotateClockwise}

          >

            <RotateCw size={17} />

          </button>

          <button

            type="button"

            className="rag-icon-button"

            title={
              fullscreen
                ? "Exit fullscreen"
                : "Enter fullscreen"
            }

            aria-label={
              fullscreen
                ? "Exit fullscreen"
                : "Enter fullscreen"
            }

            onClick={toggleFullscreen}

          >

            {fullscreen ? (

              <Minimize size={18} />

            ) : (

              <Maximize size={18} />

            )}

          </button>

        </div>

      </div>

      {/* ==================================
          PDF RENDERING WORKSPACE
      ================================== */}

      <div

        className="rag-pdf-scroll"

        ref={scrollRef}

        aria-busy={loading || rendering}

      >

        {/* LOADING INDICATOR */}

        {(loading || rendering) && !error && (

          <div

            className="rag-pdf-loading"

            role="status"

          >

            <LoaderCircle

              size={22}

              className="rag-spin"

            />

            <span>

              {loading

                ? "Loading document..."

                : "Rendering page..."}

            </span>

          </div>

        )}

        {/* ERROR STATE */}

        {error && (

          <div className="rag-preview-error">

            <AlertCircle size={30} />

            <strong>

              Preview unavailable

            </strong>

            <p>{error}</p>

            <button

              type="button"

              className="rag-secondary-button"

              onClick={() =>

                setRetry(
                  (value) => value + 1
                )

              }

            >

              <RefreshCw size={16} />

              Retry preview

            </button>

          </div>

        )}

        {/* PDF CANVAS */}

        <canvas

          ref={canvasRef}

          className="rag-pdf-canvas"

          aria-label={`PDF page ${page}`}

          style={{

            display:

              loading || error || !pdf

                ? "none"

                : "block",

          }}

        />

      </div>

    </section>

  );
}