import {
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";

import {
  Images,
  FileText,
  HardDrive,
  RotateCcw,
  FilePlus,
  Download,
  Eye,
  X,
  LoaderCircle,
  CheckCircle2,
  AlertCircle,
  Plus,
  GripVertical,
  ArrowLeft,
  ArrowRight,
  RectangleVertical,
  RectangleHorizontal,
  Check,
  Settings2,
  Layers3,
  Trash2,
  ShieldCheck,
  ChevronDown,
} from "lucide-react";

import toast from "react-hot-toast";

import {
  api,
  formatBytes,
  downloadFile,
} from "../api/api";

import FileUploader from "../components/FileUploader";

import "../styles/workspace.css";
import "../styles/image-to-pdf.css";

/* ==========================================
   CONFIGURATION
   ========================================== */

const DEFAULT_SETTINGS = {
  orientation: "PORTRAIT",
  pageSize: "A4",
  margin: "LARGE",
  merge: true,
};

const PAGE_SIZES = [
  {
    value: "A4",
    label: "A4 (210 × 297 mm)",
    width: 595.28,
    height: 841.89,
  },
  {
    value: "A3",
    label: "A3 (297 × 420 mm)",
    width: 841.89,
    height: 1190.55,
  },
  {
    value: "A5",
    label: "A5 (148 × 210 mm)",
    width: 419.53,
    height: 595.28,
  },
  {
    value: "LETTER",
    label: "US Letter",
    width: 612,
    height: 792,
  },
  {
    value: "LEGAL",
    label: "US Legal",
    width: 612,
    height: 1008,
  },
  {
    value: "FIT",
    label: "Fit to image",
  },
];

const MARGIN_OPTIONS = [
  {
    value: "NONE",
    label: "No margin",
    points: 0,
  },
  {
    value: "SMALL",
    label: "Small",
    points: 18,
  },
  {
    value: "LARGE",
    label: "Large",
    points: 36,
  },
];

const MAX_IMAGE_SIZE = 25 * 1024 * 1024;

const MAX_TOTAL_SIZE = 60 * 1024 * 1024;

/* ==========================================
   FILE HELPERS
   ========================================== */

function createImageId() {
  return globalThis.crypto?.randomUUID?.()
    || `${Date.now()}-${Math.random()}`;
}

function createImageItem(file) {
  return {
    id: createImageId(),
    file,
  };
}

function getPdfFilename(file, index) {
  const name = file.name
    .replace(/\.[^.]+$/, "")
    .replace(/[<>:"/\\|?*]/g, "_");

  return `${index + 1}-${name || "image"}.pdf`;
}

/* ==========================================
   OBJECT URL HOOK
   ========================================== */

function useObjectUrl(file) {
  const [preview, setPreview] = useState(null);

  useEffect(() => {
    if (!file) {
      setPreview(null);
      return;
    }

    const url = URL.createObjectURL(file);

    setPreview({
      file,
      url,
    });

    return () => {
      URL.revokeObjectURL(url);
    };
  }, [file]);

  return preview?.file === file
    ? preview.url
    : "";
}

/* ==========================================
   PDF RESPONSE VALIDATION
   ========================================== */

async function validatePdfResponse(response) {
  const blob =
    response instanceof Blob
      ? response
      : response?.data;

  if (!(blob instanceof Blob) || !blob.size) {
    throw new Error(
      "The server did not return a valid PDF."
    );
  }

  const signature = await blob.slice(0, 5).text();

  if (signature !== "%PDF-") {
    throw new Error(
      "The server response is not a PDF document."
    );
  }

  return blob.type === "application/pdf"
    ? blob
    : new Blob([blob], {
        type: "application/pdf",
      });
}

/* ==========================================
   CONVERSION API

   Sends all settings directly to the updated
   ImageConversionController.
   ========================================== */

async function convertImages(
  files,
  settings,
  signal
) {
  const formData = new FormData();

  files.forEach((file) => {
    formData.append("images", file);
  });

  formData.append(
    "orientation",
    settings.orientation
  );

  formData.append(
    "pageSize",
    settings.pageSize
  );

  formData.append(
    "margin",
    settings.margin
  );

  const response = await api.post(
    "/pdf/from-images",
    formData,
    {
      responseType: "blob",
      signal,
      timeout: 420000,
    }
  );

  return validatePdfResponse(response);
}

/* ==========================================
   ERROR MESSAGE EXTRACTION
   ========================================== */

async function getErrorMessage(error) {
  const responseData = error?.response?.data;

  if (responseData instanceof Blob) {
    try {
      const data = JSON.parse(
        await responseData.text()
      );

      return (
        data.message ||
        data.error ||
        error.message ||
        "Unable to generate PDF."
      );
    } catch {
      // Use fallback message.
    }
  }

  return (
    error?.message ||
    "Unable to generate PDF."
  );
}

/* ==========================================
   IMAGE ARRANGEMENT CARD
   ========================================== */

function ImageCard({
  item,
  index,
  total,
  disabled,
  dragging,
  onRemove,
  onMove,
  onPreview,
  onDragStart,
  onDragEnd,
  onDrop,
}) {
  const url = useObjectUrl(item.file);

  return (
    <article
      className={[
        "itp-image-card",
        dragging ? "is-dragging" : "",
      ].join(" ")}
      draggable={!disabled}
      onDragStart={(event) => {
        if (disabled) return;

        event.dataTransfer.effectAllowed = "move";

        event.dataTransfer.setData(
          "text/plain",
          item.id
        );

        onDragStart(item.id);
      }}
      onDragEnd={onDragEnd}
      onDragOver={(event) => {
        if (disabled) return;

        event.preventDefault();

        event.dataTransfer.dropEffect = "move";
      }}
      onDrop={(event) => {
        event.preventDefault();

        if (!disabled) {
          onDrop(item.id);
        }
      }}
    >
      <div className="itp-image-card-header">
        <span
          className="itp-drag-handle"
          title="Drag to rearrange"
        >
          <GripVertical size={19} />
        </span>

        <span className="itp-page-number">
          Page {index + 1}
        </span>

        <button
          type="button"
          className="itp-remove-image"
          onClick={() => onRemove(item.id)}
          disabled={disabled}
          aria-label={`Remove page ${index + 1}`}
          title="Remove image"
        >
          <X size={17} />
        </button>
      </div>

      <button
        type="button"
        className="itp-image-thumbnail"
        onClick={() => onPreview(item)}
        aria-label={`Preview ${item.file.name}`}
      >
        {url && (
          <img
            src={url}
            alt={item.file.name}
            loading="lazy"
            draggable={false}
          />
        )}

        <span className="itp-thumbnail-overlay">
          <Eye size={20} />
          Preview
        </span>
      </button>

      <div className="itp-image-card-info">
        <strong title={item.file.name}>
          {item.file.name}
        </strong>

        <span>
          {formatBytes(item.file.size)}
        </span>
      </div>

      <div className="itp-image-card-footer">
        <button
          type="button"
          disabled={disabled || index === 0}
          onClick={() => onMove(index, index - 1)}
          aria-label="Move image left"
          title="Move left"
        >
          <ArrowLeft size={16} />
        </button>

        <span>{index + 1} / {total}</span>

        <button
          type="button"
          disabled={
            disabled || index === total - 1
          }
          onClick={() => onMove(index, index + 1)}
          aria-label="Move image right"
          title="Move right"
        >
          <ArrowRight size={16} />
        </button>
      </div>
    </article>
  );
}

/* ==========================================
   ORIENTATION OPTION
   ========================================== */

function OrientationOption({
  orientation,
  selected,
  disabled,
  onSelect,
}) {
  const portrait =
    orientation === "PORTRAIT";

  const Icon = portrait
    ? RectangleVertical
    : RectangleHorizontal;

  return (
    <button
      type="button"
      className={[
        "itp-setting-orientation",
        selected ? "is-selected" : "",
      ].join(" ")}
      disabled={disabled}
      aria-pressed={selected}
      onClick={onSelect}
    >
      <div className="itp-setting-orientation-top">
        <Icon size={18} />

        <span className="itp-setting-radio">
          {selected && <Check size={12} />}
        </span>
      </div>

      <div className="itp-orientation-visual">
        <div
          className={[
            "itp-mini-paper",
            portrait ? "portrait" : "landscape",
          ].join(" ")}
        >
          <span />
          <span />
          <span />
          <span />
        </div>
      </div>

      <strong>
        {portrait ? "Portrait" : "Landscape"}
      </strong>
    </button>
  );
}

/* ==========================================
   MARGIN OPTION
   ========================================== */

function MarginOption({
  option,
  selected,
  disabled,
  onSelect,
}) {
  return (
    <button
      type="button"
      className={[
        "itp-margin-option",
        selected ? "is-selected" : "",
      ].join(" ")}
      disabled={disabled}
      aria-pressed={selected}
      onClick={onSelect}
    >
      <div className="itp-margin-paper">
        <div
          className="itp-margin-content"
          style={{
            inset:
              option.value === "NONE"
                ? "0%"
                : option.value === "SMALL"
                ? "9%"
                : "18%",
          }}
        >
          <span />
          <span />
          <span />
        </div>
      </div>

      <strong>{option.label}</strong>
    </button>
  );
}

/* ==========================================
   LIVE PAGE PREVIEW
   ========================================== */

function LivePagePreview({
  file,
  settings,
}) {
  const url = useObjectUrl(file);

  const [dimensions, setDimensions] =
    useState(null);

  useEffect(() => {
    setDimensions(null);

    if (!url) return;

    let active = true;

    const image = new Image();

    image.onload = () => {
      if (active) {
        setDimensions({
          width: image.naturalWidth,
          height: image.naturalHeight,
        });
      }
    };

    image.src = url;

    return () => {
      active = false;
      image.onload = null;
    };
  }, [url]);

  const margin =
    MARGIN_OPTIONS.find(
      (option) =>
        option.value === settings.margin
    )?.points ?? 36;

  const size = PAGE_SIZES.find(
    (option) =>
      option.value === settings.pageSize
  );

  let width = size?.width || 595.28;
  let height = size?.height || 841.89;

  if (settings.pageSize === "FIT") {
    if (dimensions) {
      const scale = Math.min(
        1,
        1440 / Math.max(
          dimensions.width,
          dimensions.height
        )
      );

      width =
        Math.max(1, dimensions.width * scale)
        + 2 * margin;

      height =
        Math.max(1, dimensions.height * scale)
        + 2 * margin;
    }
  } else if (
    settings.orientation === "LANDSCAPE"
  ) {
    [width, height] = [height, width];
  }

  const displayScale = Math.min(
    180 / width,
    150 / height
  );

  const previewWidth = width * displayScale;

  const previewHeight = height * displayScale;

  return (
    <div className="itp-live-preview">
      <div className="itp-live-preview-title">
        <Eye size={15} />
        Page preview
      </div>

      <div className="itp-live-preview-stage">
        <div
          className="itp-live-paper"
          style={{
            width: `${previewWidth}px`,
            height: `${previewHeight}px`,
            padding: `${margin * displayScale}px`,
          }}
        >
          {url && (
            <img
              src={url}
              alt="PDF page layout preview"
              draggable={false}
            />
          )}
        </div>
      </div>

      <span className="itp-live-preview-caption">
        Aspect ratio preserved · No cropping
      </span>
    </div>
  );
}

/* ==========================================
   PDF SETTINGS PANEL
   ========================================== */

function PdfSettings({
  settings,
  onChange,
  files,
  loading,
  seconds,
  progress,
  onGenerate,
  onCancel,
}) {
  const fitMode =
    settings.pageSize === "FIT";

  return (
    <aside className="itp-settings-panel">
      <header className="itp-settings-header">
        <div className="itp-settings-icon">
          <Settings2 size={23} />
        </div>

        <div>
          <h2>PDF settings</h2>
          <p>Customize your document.</p>
        </div>
      </header>

      <div className="itp-settings-body">

        {/* ORIENTATION */}

        <section className="itp-setting-group">
          <h3>Page orientation</h3>

          <div className="itp-setting-orientation-grid">
            <OrientationOption
              orientation="PORTRAIT"
              selected={
                !fitMode &&
                settings.orientation === "PORTRAIT"
              }
              disabled={loading || fitMode}
              onSelect={() =>
                onChange(
                  "orientation",
                  "PORTRAIT"
                )
              }
            />

            <OrientationOption
              orientation="LANDSCAPE"
              selected={
                !fitMode &&
                settings.orientation === "LANDSCAPE"
              }
              disabled={loading || fitMode}
              onSelect={() =>
                onChange(
                  "orientation",
                  "LANDSCAPE"
                )
              }
            />
          </div>

          {fitMode && (
            <small className="itp-setting-hint">
              Orientation is automatic in Fit mode.
            </small>
          )}
        </section>

        {/* PAGE SIZE */}

        <section className="itp-setting-group">
          <label htmlFor="itp-page-size">
            Page size
          </label>

          <div className="itp-select-wrapper">
            <select
              id="itp-page-size"
              value={settings.pageSize}
              disabled={loading}
              onChange={(event) =>
                onChange(
                  "pageSize",
                  event.target.value
                )
              }
            >
              {PAGE_SIZES.map((size) => (
                <option
                  key={size.value}
                  value={size.value}
                >
                  {size.label}
                </option>
              ))}
            </select>

            <ChevronDown size={17} />
          </div>
        </section>

        {/* PAGE MARGINS */}

        <section className="itp-setting-group">
          <h3>Page margin</h3>

          <div className="itp-margin-grid">
            {MARGIN_OPTIONS.map((option) => (
              <MarginOption
                key={option.value}
                option={option}
                selected={
                  settings.margin === option.value
                }
                disabled={loading}
                onSelect={() =>
                  onChange(
                    "margin",
                    option.value
                  )
                }
              />
            ))}
          </div>
        </section>

        {/* MERGE SETTING */}

        <label className="itp-merge-setting">
          <input
            type="checkbox"
            checked={settings.merge}
            disabled={loading}
            onChange={(event) =>
              onChange(
                "merge",
                event.target.checked
              )
            }
          />

          <div>
            <strong>
              Merge all images into one PDF
            </strong>

            <span>
              {settings.merge
                ? "Create a single PDF document."
                : "Create one PDF for each image."}
            </span>
          </div>
        </label>

        {/* LIVE PREVIEW */}

        <LivePagePreview
          file={files[0]?.file}
          settings={settings}
        />

        {/* CONVERSION SUMMARY */}

        <div className="itp-settings-summary">
          <Layers3 size={18} />

          <div>
            <strong>
              {files.length}{" "}
              {files.length === 1
                ? "page"
                : "pages"}
            </strong>

            <span>
              {settings.merge
                ? "1 PDF document"
                : `${files.length} PDF documents`}
              {" · "}
              {settings.pageSize}
            </span>
          </div>
        </div>
      </div>

      {/* CONVERT BUTTON */}

      <footer className="itp-settings-footer">
        <button
          type="button"
          className="itp-button itp-generate-button"
          disabled={loading || !files.length}
          onClick={onGenerate}
        >
          {loading ? (
            <>
              <LoaderCircle
                size={21}
                className="itp-spin"
              />
              Converting...
            </>
          ) : (
            <>
              <FilePlus size={21} />
              Convert to PDF
            </>
          )}
        </button>

        {loading && (
          <div
            className="itp-processing"
            role="status"
          >
            <div className="itp-progress-track">
              {settings.merge ? (
                <div />
              ) : (
                <span
                  className="itp-progress-value"
                  style={{
                    width: `${
                      progress / files.length * 100
                    }%`,
                  }}
                />
              )}
            </div>

            <span>
              {settings.merge
                ? "Creating your PDF"
                : `${progress} of ${files.length} PDFs created`}
              {" · "}
              {seconds}s
            </span>

            <button
              type="button"
              className="itp-button itp-secondary-button"
              onClick={onCancel}
            >
              Cancel
            </button>
          </div>
        )}

        <div className="itp-secure-note">
          <ShieldCheck size={15} />
          Authenticated document conversion
        </div>
      </footer>
    </aside>
  );
}

/* ==========================================
   PREVIEW MODAL
   ========================================== */

function PreviewModal({
  file,
  filename,
  isPdf,
  onClose,
  onDownload,
}) {
  const dialogRef = useRef(null);

  const url = useObjectUrl(file);

  useEffect(() => {
    const dialog = dialogRef.current;

    if (dialog && !dialog.open) {
      dialog.showModal();
    }

    const previousOverflow =
      document.body.style.overflow;

    document.body.style.overflow = "hidden";

    return () => {
      document.body.style.overflow =
        previousOverflow;

      if (dialog?.open) {
        dialog.close();
      }
    };
  }, []);

  return (
    <dialog
      ref={dialogRef}
      className="itp-viewer"
      aria-labelledby="itp-preview-title"
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClick={(event) => {
        if (
          event.target === event.currentTarget
        ) {
          onClose();
        }
      }}
    >
      <div className="itp-viewer-inner">
        <header className="itp-viewer-header">
          <div className="itp-viewer-heading">
            <div className="itp-viewer-icon">
              {isPdf ? (
                <FileText size={25} />
              ) : (
                <Images size={25} />
              )}
            </div>

            <div>
              <h2 id="itp-preview-title">
                {isPdf
                  ? "PDF preview"
                  : "Image preview"}
              </h2>

              <p>{filename}</p>
            </div>
          </div>

          <div className="itp-viewer-actions">
            {isPdf && (
              <button
                type="button"
                className="itp-button itp-download-button"
                onClick={onDownload}
              >
                <Download size={18} />
                Download
              </button>
            )}

            <button
              type="button"
              className="itp-close-button"
              onClick={onClose}
              aria-label="Close preview"
              autoFocus
            >
              <X size={23} />
            </button>
          </div>
        </header>

        <div className="itp-viewer-body">
          {!url ? (
            <div className="itp-viewer-loading">
              <LoaderCircle
                size={30}
                className="itp-spin"
              />

              Loading preview...
            </div>
          ) : isPdf ? (
            <iframe
              src={`${url}#toolbar=1&navpanes=0`}
              title={filename}
              className="itp-pdf-frame"
            />
          ) : (
            <img
              src={url}
              alt={filename}
              className="itp-modal-image"
            />
          )}
        </div>

        <footer className="itp-viewer-footer">
          <span>{formatBytes(file.size)}</span>

          <button
            type="button"
            className="itp-button itp-secondary-button"
            onClick={onClose}
          >
            Close preview
          </button>
        </footer>
      </div>
    </dialog>
  );
}

/* ==========================================
   GENERATED PDF RESULTS
   ========================================== */

function ConversionResults({
  results,
  onPreview,
}) {
  const totalPages = results.reduce(
    (sum, result) => sum + result.pages,
    0
  );

  const totalSize = results.reduce(
    (sum, result) => sum + result.blob.size,
    0
  );

  return (
    <section className="itp-result">
      <div className="itp-result-heading">
        <div className="itp-success-icon">
          <CheckCircle2 size={29} />
        </div>

        <div>
          <h2>Conversion results</h2>

          <p>
            {results.length}{" "}
            {results.length === 1
              ? "document"
              : "documents"}
            {" · "}
            {totalPages} pages
            {" · "}
            {formatBytes(totalSize)}
          </p>
        </div>
      </div>

      <div className="itp-result-list">
        {results.map((result) => (
          <article
            className="itp-result-file"
            key={result.id}
          >
            <div className="itp-result-file-icon">
              <FileText size={29} />
            </div>

            <div className="itp-result-file-info">
              <strong>{result.filename}</strong>

              <span>
                {result.pages}{" "}
                {result.pages === 1
                  ? "page"
                  : "pages"}
                {" · "}
                {formatBytes(result.blob.size)}
                {" · "}
                {result.settings.pageSize}
              </span>
            </div>

            <div className="itp-result-item-actions">
              <button
                type="button"
                className="itp-button itp-view-button"
                onClick={() =>
                  onPreview({
                    file: result.blob,
                    filename: result.filename,
                    isPdf: true,
                  })
                }
                title="View PDF"
              >
                <Eye size={18} />
                <span>View</span>
              </button>

              <button
                type="button"
                className="itp-button itp-download-button"
                onClick={() =>
                  downloadFile(
                    result.blob,
                    result.filename
                  )
                }
                title="Download PDF"
              >
                <Download size={18} />
                <span>Download</span>
              </button>
            </div>
          </article>
        ))}
      </div>
    </section>
  );
}

/* ==========================================
   MAIN IMAGE TO PDF COMPONENT
   ========================================== */

export default function ImageToPdf() {
  const [items, setItems] = useState([]);

  const [settings, setSettings] =
    useState({ ...DEFAULT_SETTINGS });

  const [results, setResults] = useState([]);

  const [loading, setLoading] = useState(false);

  const [error, setError] = useState("");

  const [preview, setPreview] = useState(null);

  const [draggingId, setDraggingId] =
    useState(null);

  const [seconds, setSeconds] = useState(0);

  const [progress, setProgress] = useState(0);

  const inputRef = useRef(null);

  const mounted = useRef(false);

  const requestLock = useRef(false);

  const requestController = useRef(null);

  const dragSourceRef = useRef(null);

  /* ========================================
     COMPONENT LIFECYCLE
     ======================================== */

  useEffect(() => {
    mounted.current = true;

    return () => {
      mounted.current = false;

      requestController.current?.abort();
    };
  }, []);

  /* ========================================
     PROCESSING TIMER
     ======================================== */

  useEffect(() => {
    if (!loading) return;

    const started = Date.now();

    const timer = window.setInterval(() => {
      setSeconds(
        Math.floor(
          (Date.now() - started) / 1000
        )
      );
    }, 1000);

    return () => {
      window.clearInterval(timer);
    };
  }, [loading]);

  /* ========================================
     DERIVED STATISTICS
     ======================================== */

  const totalSize = useMemo(() => {
    return items.reduce(
      (sum, item) => sum + item.file.size,
      0
    );
  }, [items]);

  const generatedPages = useMemo(() => {
    return results.reduce(
      (sum, result) => sum + result.pages,
      0
    );
  }, [results]);

  const allPagesGenerated =
    results.length > 0 &&
    generatedPages === items.length;

  const stats = [
    {
      label: "Images",
      value: items.length,
      icon: Images,
      tone: "amber",
    },
    {
      label: allPagesGenerated
        ? "PDF pages"
        : "Expected pages",
      value: allPagesGenerated
        ? generatedPages
        : items.length,
      icon: FileText,
      tone: "mint",
    },
    {
      label: "Input size",
      value: formatBytes(totalSize),
      icon: HardDrive,
      tone: "blue",
    },
  ];

  /* ========================================
     INVALIDATE PREVIOUS OUTPUT
     ======================================== */

  function clearResults() {
    setResults([]);
    setError("");
    setPreview(null);
    setProgress(0);
  }

  /* ========================================
     INITIAL FILE UPLOAD
     ======================================== */

  function handleInitialFiles(files) {
    if (requestLock.current) return;

    setItems(
      Array.from(files || []).map(
        createImageItem
      )
    );

    clearResults();
  }

  /* ========================================
     ADD MORE IMAGES
     ======================================== */

  function addImages(incomingFiles) {
    if (requestLock.current) return;

    const incoming = Array.from(
      incomingFiles || []
    );

    if (!incoming.length) return;

    const accepted = [];

    const rejected = [];

    let currentSize = totalSize;

    const existing = new Set(
      items.map(
        ({ file }) =>
          `${file.name}:${file.size}:${file.lastModified}`
      )
    );

    for (const file of incoming) {
      const supportedExtension =
        /\.(jpg|jpeg|png)$/i.test(file.name);

      const supportedMime =
        !file.type ||
        file.type === "image/jpeg" ||
        file.type === "image/png";

      if (
        !supportedExtension ||
        !supportedMime
      ) {
        rejected.push(
          `${file.name}: unsupported image format`
        );

        continue;
      }

      if (!file.size) {
        rejected.push(
          `${file.name}: empty image`
        );

        continue;
      }

      if (file.size > MAX_IMAGE_SIZE) {
        rejected.push(
          `${file.name}: exceeds 25 MiB`
        );

        continue;
      }

      if (
        currentSize + file.size >
        MAX_TOTAL_SIZE
      ) {
        rejected.push(
          `${file.name}: total size limit exceeded`
        );

        continue;
      }

      const key =
        `${file.name}:${file.size}:${file.lastModified}`;

      if (existing.has(key)) {
        rejected.push(
          `${file.name}: already added`
        );

        continue;
      }

      existing.add(key);

      currentSize += file.size;

      accepted.push(createImageItem(file));
    }

    if (accepted.length) {
      setItems((previous) => [
        ...previous,
        ...accepted,
      ]);

      clearResults();
    }

    if (rejected.length) {
      setError(rejected.join("\n"));

      toast.error(
        `${rejected.length} image(s) skipped`
      );
    }
  }

  /* ========================================
     REMOVE IMAGE
     ======================================== */

  function removeImage(id) {
    if (requestLock.current) return;

    setItems((previous) =>
      previous.filter(
        (item) => item.id !== id
      )
    );

    clearResults();
  }

  /* ========================================
     REARRANGE IMAGES
     ======================================== */

  function moveImage(fromIndex, toIndex) {
    if (requestLock.current) return;

    if (
      fromIndex < 0 ||
      toIndex < 0 ||
      fromIndex >= items.length ||
      toIndex >= items.length ||
      fromIndex === toIndex
    ) {
      return;
    }

    setItems((previous) => {
      const next = [...previous];

      const [moved] = next.splice(
        fromIndex,
        1
      );

      next.splice(toIndex, 0, moved);

      return next;
    });

    clearResults();
  }

  function handleDragStart(id) {
    dragSourceRef.current = id;

    setDraggingId(id);
  }

  function handleDragEnd() {
    dragSourceRef.current = null;

    setDraggingId(null);
  }

  function handleDrop(targetId) {
    const sourceId = dragSourceRef.current;

    if (
      !sourceId ||
      sourceId === targetId
    ) {
      handleDragEnd();
      return;
    }

    const fromIndex = items.findIndex(
      (item) => item.id === sourceId
    );

    const toIndex = items.findIndex(
      (item) => item.id === targetId
    );

    moveImage(fromIndex, toIndex);

    handleDragEnd();
  }

  /* ========================================
     UPDATE PDF SETTINGS
     ======================================== */

  function updateSetting(key, value) {
    if (requestLock.current) return;

    setSettings((previous) => ({
      ...previous,
      [key]: value,
    }));

    clearResults();
  }

  /* ========================================
     RESET WORKSPACE
     ======================================== */

  function resetWorkspace() {
    if (requestLock.current) return;

    setItems([]);

    setSettings({
      ...DEFAULT_SETTINGS,
    });

    setSeconds(0);

    handleDragEnd();

    clearResults();

    if (inputRef.current) {
      inputRef.current.value = "";
    }
  }

  /* ========================================
     CANCEL CONVERSION
     ======================================== */

  function cancelConversion() {
    requestController.current?.abort();
  }

  /* ========================================
     MAIN CONVERSION ENGINE
     ======================================== */

  async function generatePdf() {
    if (
      !items.length ||
      requestLock.current
    ) {
      return;
    }

    if (
      items.some(
        ({ file }) =>
          !file.size ||
          file.size > MAX_IMAGE_SIZE
      )
    ) {
      setError(
        "Each image must be non-empty and within 25 MiB."
      );

      return;
    }

    if (
      settings.merge &&
      totalSize > MAX_TOTAL_SIZE
    ) {
      setError(
        "Total input size must be within 60 MiB."
      );

      return;
    }

    requestLock.current = true;

    const controller =
      new AbortController();

    requestController.current = controller;

    const selectedItems = [...items];

    const selectedSettings = {
      ...settings,
    };

    const completedResults = [];

    setLoading(true);
    setSeconds(0);
    setProgress(0);
    setError("");
    setResults([]);
    setPreview(null);

    function isActive() {
      return (
        mounted.current &&
        requestController.current === controller &&
        !controller.signal.aborted
      );
    }

    try {
      /* ====================================
         MERGED PDF MODE
         ==================================== */

      if (selectedSettings.merge) {
        const pdf = await convertImages(
          selectedItems.map(
            (item) => item.file
          ),
          selectedSettings,
          controller.signal
        );

        if (!isActive()) return;

        completedResults.push({
          id: createImageId(),
          filename: "documind-output.pdf",
          blob: pdf,
          pages: selectedItems.length,
          settings: selectedSettings,
        });

        setProgress(selectedItems.length);

      } else {

        /* ==================================
           SEPARATE PDF MODE

           Sequential conversion prevents
           unnecessary backend concurrency.
           ================================== */

        for (
          let index = 0;
          index < selectedItems.length;
          index++
        ) {
          if (!isActive()) return;

          const item = selectedItems[index];

          const pdf = await convertImages(
            [item.file],
            selectedSettings,
            controller.signal
          );

          if (!isActive()) return;

          completedResults.push({
            id: createImageId(),
            filename: getPdfFilename(
              item.file,
              index
            ),
            blob: pdf,
            pages: 1,
            settings: selectedSettings,
          });

          setProgress(index + 1);

          // Preserve successfully generated PDFs.
          setResults([...completedResults]);
        }
      }

      if (!isActive()) return;

      setResults([...completedResults]);

      toast.success(
        selectedSettings.merge
          ? "PDF generated successfully"
          : `${completedResults.length} PDFs generated successfully`
      );

    } catch (err) {
      if (
        !mounted.current ||
        controller.signal.aborted ||
        err.code === "ERR_CANCELED"
      ) {
        return;
      }

      const message =
        await getErrorMessage(err);

      if (!isActive()) return;

      setError(message);

      toast.error(message);

    } finally {
      if (
        requestController.current === controller
      ) {
        requestController.current = null;

        requestLock.current = false;

        if (mounted.current) {
          setLoading(false);

          if (controller.signal.aborted) {
            toast(
              "Conversion cancelled"
            );
          }
        }
      }
    }
  }

  /* ========================================
     EMPTY WORKSPACE

     Preserve existing centered uploader.
     KPI cards remain hidden.
     ======================================== */

  if (!items.length) {
    return (
      <div className="itp-page itp-empty-page">
        <div className="itp-initial-upload">
          <FileUploader
            files={[]}
            setFiles={handleInitialFiles}
            mode="images"
            multiple
            accept=".jpg,.jpeg,.png"
            disabled={false}
          />
        </div>
      </div>
    );
  }

  /* ========================================
     ACTIVE CONVERSION WORKSPACE
     ======================================== */

  return (
    <div className="itp-page">

      {/* EXISTING KPI CARDS */}

      <section
        className="itp-stats"
        aria-label="Conversion statistics"
      >
        {stats.map(
          ({ label, value, icon: Icon, tone }) => (
            <article
              key={label}
              className={`itp-stat tone-${tone}`}
            >
              <div className="itp-stat-icon">
                <Icon
                  size={24}
                  strokeWidth={1.8}
                />
              </div>

              <strong>{value}</strong>

              <span>{label}</span>
            </article>
          )
        )}
      </section>

      {/* HIDDEN FILE INPUT */}

      <input
        ref={inputRef}
        type="file"
        accept=".jpg,.jpeg,.png"
        multiple
        hidden
        disabled={loading}
        onChange={(event) => {
          addImages(event.target.files);

          event.target.value = "";
        }}
      />

      {/* MAIN WORKSPACE */}

      <div className="itp-converter-workspace">

        {/* LEFT — IMAGE ARRANGEMENT */}

        <section
          className="itp-arrangement-panel"
          aria-label="Arrange images"
        >
          <header className="itp-arrangement-header">
            <div className="itp-panel-title">
              <div className="itp-panel-icon tone-amber">
                <Images size={23} />
              </div>

              <div>
                <h2>Arrange images</h2>

                <p>
                  Drag images to change their page order.
                </p>
              </div>
            </div>

            <div className="itp-arrangement-actions">
              <button
                type="button"
                className="itp-button itp-add-button"
                disabled={loading}
                onClick={() =>
                  inputRef.current?.click()
                }
              >
                <Plus size={19} />

                <span>Add images</span>
              </button>

              <button
                type="button"
                className="itp-reset-button"
                disabled={loading}
                onClick={resetWorkspace}
                title="Reset workspace"
                aria-label="Reset workspace"
              >
                <RotateCcw size={18} />
              </button>
            </div>
          </header>

          <div className="itp-arrangement-toolbar">
            <span>
              <Layers3 size={16} />

              {items.length}{" "}
              {items.length === 1
                ? "image"
                : "images"}
            </span>

            <button
              type="button"
              className="itp-clear-button"
              disabled={loading}
              onClick={resetWorkspace}
            >
              <Trash2 size={15} />
              Clear all
            </button>
          </div>

          {/* IMAGE THUMBNAIL GRID */}

          <div className="itp-arrangement-scroll">
            <div className="itp-image-grid">
              {items.map((item, index) => (
                <ImageCard
                  key={item.id}
                  item={item}
                  index={index}
                  total={items.length}
                  disabled={loading}
                  dragging={
                    draggingId === item.id
                  }
                  onRemove={removeImage}
                  onMove={moveImage}
                  onPreview={(selected) =>
                    setPreview({
                      file: selected.file,
                      filename: selected.file.name,
                      isPdf: false,
                    })
                  }
                  onDragStart={handleDragStart}
                  onDragEnd={handleDragEnd}
                  onDrop={handleDrop}
                />
              ))}

              {/* ADD MORE IMAGES TILE */}

              <button
                type="button"
                className="itp-add-image-tile"
                disabled={loading}
                onClick={() =>
                  inputRef.current?.click()
                }
                onDragOver={(event) => {
                  if (!loading) {
                    event.preventDefault();
                  }
                }}
                onDrop={(event) => {
                  event.preventDefault();

                  if (!loading) {
                    addImages(
                      event.dataTransfer.files
                    );
                  }
                }}
              >
                <div className="itp-add-tile-icon">
                  <Plus size={32} />
                </div>

                <strong>Add more images</strong>

                <span>
                  Browse or drop files here
                </span>

                <small>JPG, JPEG, PNG</small>
              </button>
            </div>
          </div>

          <footer className="itp-arrangement-footer">
            <GripVertical size={17} />

            <span>
              PDF pages follow the displayed image order.
            </span>
          </footer>
        </section>

        {/* RIGHT — PDF SETTINGS */}

        <PdfSettings
          settings={settings}
          onChange={updateSetting}
          files={items}
          loading={loading}
          seconds={seconds}
          progress={progress}
          onGenerate={generatePdf}
          onCancel={cancelConversion}
        />
      </div>

      {/* ERROR STATE */}

      {error && (
        <div
          className="itp-error"
          role="alert"
        >
          <AlertCircle size={22} />

          <span
            style={{
              whiteSpace: "pre-line",
            }}
          >
            {error}
          </span>

          <button
            type="button"
            className="itp-close-button"
            onClick={() => setError("")}
            aria-label="Dismiss error"
          >
            <X size={17} />
          </button>
        </div>
      )}

      {/* GENERATED DOCUMENTS */}

      {results.length > 0 && (
        <ConversionResults
          results={results}
          onPreview={setPreview}
        />
      )}

      {/* IMAGE / PDF PREVIEW */}

      {preview && (
        <PreviewModal
          file={preview.file}
          filename={preview.filename}
          isPdf={preview.isPdf}
          onClose={() => setPreview(null)}
          onDownload={() =>
            downloadFile(
              preview.file,
              preview.filename
            )
          }
        />
      )}
    </div>
  );
}