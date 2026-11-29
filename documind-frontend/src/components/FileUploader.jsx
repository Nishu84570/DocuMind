
import { useEffect, useRef, useState } from "react";

import {
  UploadCloud,
  FileText,
  Image as ImageIcon,
  X,
  Plus,
  ArrowUp,
  ArrowDown,
  GripVertical,
  AlertCircle,
  HardDrive,
} from "lucide-react";

import { motion, AnimatePresence } from "framer-motion";

import { UPLOAD_CONFIG } from "../api/chunkedUploadApi";

/* ==========================================
   DOCUMIND — FILE UPLOAD CONFIGURATION
========================================== */

const MIB = 1024 * 1024;

const MAX_PDF_SIZE = UPLOAD_CONFIG.MAX_FILE_SIZE;

const MAX_IMAGE_SIZE = 25 * MIB;

const MAX_TOTAL_IMAGE_SIZE = 60 * MIB;

/* ==========================================
   FILE SIZE FORMATTER
========================================== */

function formatSize(bytes) {
  if (!bytes) return "0 B";

  const units = ["B", "KB", "MB", "GB"];

  const index = Math.min(
    Math.floor(Math.log(bytes) / Math.log(1024)),
    units.length - 1
  );

  return `${(bytes / Math.pow(1024, index)).toFixed(
    index === 0 ? 0 : 1
  )} ${units[index]}`;
}

/* ==========================================
   IMAGE THUMBNAIL
========================================== */

function ImageThumbnail({ file }) {
  const [url, setUrl] = useState("");

  useEffect(() => {
    const objectUrl = URL.createObjectURL(file);

    setUrl(objectUrl);

    return () => URL.revokeObjectURL(objectUrl);
  }, [file]);

  return url ? (
    <img
      src={url}
      alt={file.name}
      className="dm-upload-thumbnail"
    />
  ) : (
    <ImageIcon size={24} />
  );
}

/* ==========================================
   MAIN FILE UPLOADER
========================================== */

export default function FileUploader({
  files = [],
  setFiles,
  onChange,
  mode = "pdf",
  multiple = false,
  accept,
  disabled = false,
  maxPdfSize = MAX_PDF_SIZE,
}) {
  const inputRef = useRef(null);

  const dragIndex = useRef(null);

  const [dragging, setDragging] = useState(false);

  const [error, setError] = useState("");

  /* ========================================
     UPLOAD MODE
  ======================================== */

  const imageMode =
    mode === "images" ||
    mode === "image" ||
    multiple ||
    Boolean(accept?.includes("image"));

  const updateFiles = setFiles || onChange;

  const effectivePdfLimit =
    Number.isFinite(maxPdfSize) && maxPdfSize > 0
      ? Math.min(maxPdfSize, MAX_PDF_SIZE)
      : MAX_PDF_SIZE;

  const maxFileSize = imageMode
    ? MAX_IMAGE_SIZE
    : effectivePdfLimit;

  const maxTotalSize = imageMode
    ? MAX_TOTAL_IMAGE_SIZE
    : effectivePdfLimit;

  const fileLimitLabel =
    maxFileSize === MAX_PDF_SIZE
      ? "1 GB"
      : `${maxFileSize / MIB} MB`;

  const totalSize = files.reduce(
    (sum, file) => sum + file.size,
    0
  );

  /* ========================================
     FILE TYPE VALIDATION
  ======================================== */

  function validType(file) {
    if (imageMode) {
      return /\.(jpe?g|png)$/i.test(file.name);
    }

    return /\.pdf$/i.test(file.name);
  }

  /* ========================================
     ADD FILES
  ======================================== */

  function addFiles(incoming) {
    if (disabled || !updateFiles) return;

    setError("");

    const selected = Array.from(incoming || []);

    if (!selected.length) return;

    const nextFiles = imageMode ? [...files] : [];

    const errors = [];

    for (const file of selected) {
      /* File format validation */

      if (!validType(file)) {
        errors.push(
          `${file.name}: unsupported file format.`
        );

        continue;
      }

      /* Empty file validation */

      if (file.size === 0) {
        errors.push(
          `${file.name}: file is empty.`
        );

        continue;
      }

      /* Minimum PDF header size */

      if (!imageMode && file.size < 5) {
        errors.push(
          `${file.name}: invalid PDF file.`
        );

        continue;
      }

      /* Separate PDF and image limits */

      if (file.size > maxFileSize) {
        errors.push(
          `${file.name}: exceeds ${fileLimitLabel}.`
        );

        continue;
      }

      /* Duplicate file prevention */

      const duplicate = nextFiles.some(
        (item) =>
          item.name === file.name &&
          item.size === file.size &&
          item.lastModified === file.lastModified
      );

      if (duplicate) continue;

      /* Combined image size validation */

      const nextSize =
        nextFiles.reduce(
          (sum, item) => sum + item.size,
          0
        ) + file.size;

      if (
        imageMode &&
        nextSize >= MAX_TOTAL_IMAGE_SIZE
      ) {
        errors.push(
          "Combined image size must be below 60 MB."
        );

        continue;
      }

      nextFiles.push(file);

      /* Only one PDF is allowed */

      if (!imageMode) break;
    }

    if (imageMode || nextFiles.length > 0) {
      updateFiles(nextFiles);
    }

    if (errors.length) {
      setError(errors.join(" "));
    }

    if (inputRef.current) {
      inputRef.current.value = "";
    }
  }

  /* ========================================
     REMOVE FILE
  ======================================== */

  function removeFile(index) {
    if (disabled || !updateFiles) return;

    updateFiles(
      files.filter(
        (_, position) => position !== index
      )
    );

    setError("");
  }

  /* ========================================
     REORDER IMAGES
  ======================================== */

  function moveFile(from, to) {
    if (
      disabled ||
      !updateFiles ||
      from === to ||
      from < 0 ||
      to < 0 ||
      from >= files.length ||
      to >= files.length
    ) {
      return;
    }

    const updated = [...files];

    const [selected] = updated.splice(from, 1);

    updated.splice(to, 0, selected);

    updateFiles(updated);
  }

  /* ========================================
     DRAG AND DROP
  ======================================== */

  function handleDrop(event) {
    event.preventDefault();

    setDragging(false);

    if (disabled) return;

    addFiles(event.dataTransfer.files);
  }

  /* ========================================
     RENDER
  ======================================== */

  return (
    <div className="dm-uploader">

      {/* Hidden file input */}

      <input
        ref={inputRef}
        type="file"
        accept={
          accept ||
          (imageMode
            ? "image/jpeg,image/png,.jpg,.jpeg,.png"
            : "application/pdf,.pdf")
        }
        multiple={imageMode}
        disabled={disabled}
        onChange={(event) =>
          addFiles(event.target.files)
        }
        hidden
      />

      {/* Upload dropzone */}

      <div
        className={[
          "dm-dropzone",
          dragging ? "dragging" : "",
          disabled ? "disabled" : "",
          files.length ? "compact" : "",
        ].join(" ")}
        onDragOver={(event) => {
          event.preventDefault();

          if (!disabled) {
            setDragging(true);
          }
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={handleDrop}
      >
        <div className="dm-upload-symbol">
          <UploadCloud
            size={32}
            strokeWidth={1.6}
          />
        </div>

        <h3>
          {dragging
            ? "Drop your files here"
            : imageMode
            ? "Upload your images"
            : "Upload your document"}
        </h3>

        <p>
          {imageMode
            ? "Drag and drop JPG or PNG images"
            : "Drag and drop a PDF document"}
        </p>

        <button
          type="button"
          className="dm-work-button"
          disabled={disabled}
          onClick={() => inputRef.current?.click()}
        >
          {files.length ? (
            <Plus size={17} />
          ) : (
            <UploadCloud size={17} />
          )}

          {files.length
            ? imageMode
              ? "Add more images"
              : "Replace PDF"
            : "Browse files"}
        </button>

        <small>
          {imageMode
            ? "Maximum 25 MB per image"
            : `Maximum ${fileLimitLabel} per PDF`}
        </small>
      </div>

      {/* Validation error */}

      {error && (
        <div
          className="dm-upload-error"
          role="alert"
        >
          <AlertCircle size={17} />

          <span>{error}</span>
        </div>
      )}

      {/* Selected files */}

      {files.length > 0 && (
        <div className="dm-upload-list">

          <div className="dm-upload-list-heading">
            <strong>
              {files.length}{" "}
              {files.length === 1 ? "file" : "files"}{" "}
              selected
            </strong>

            <button
              type="button"
              disabled={disabled}
              onClick={() => {
                updateFiles?.([]);

                setError("");
              }}
            >
              Clear all
            </button>
          </div>

          {imageMode && files.length > 1 && (
            <p className="dm-reorder-hint">
              Drag images or use the arrows to
              change page order.
            </p>
          )}

          <AnimatePresence initial={false}>
            {files.map((file, index) => (
              <motion.div
                layout
                key={`${file.name}-${file.size}-${file.lastModified}`}
                initial={{
                  opacity: 0,
                  y: 6,
                }}
                animate={{
                  opacity: 1,
                  y: 0,
                }}
                exit={{
                  opacity: 0,
                  scale: 0.97,
                }}
                className="dm-upload-row"
                draggable={imageMode && !disabled}
                onDragStart={(event) => {
                  dragIndex.current = index;

                  event.dataTransfer.effectAllowed =
                    "move";

                  event.dataTransfer.setData(
                    "text/plain",
                    String(index)
                  );
                }}
                onDragOver={(event) => {
                  if (imageMode) {
                    event.preventDefault();
                  }
                }}
                onDrop={(event) => {
                  event.preventDefault();

                  event.stopPropagation();

                  if (dragIndex.current !== null) {
                    moveFile(
                      dragIndex.current,
                      index
                    );
                  }

                  dragIndex.current = null;
                }}
                onDragEnd={() => {
                  dragIndex.current = null;
                }}
              >
                {imageMode && (
                  <GripVertical
                    size={17}
                    className="dm-drag-handle"
                  />
                )}

                {/* File icon */}

                <div className="dm-upload-file-icon">
                  {imageMode ? (
                    <ImageThumbnail file={file} />
                  ) : (
                    <FileText
                      size={25}
                      strokeWidth={1.6}
                    />
                  )}
                </div>

                {/* File information */}

                <div className="dm-upload-file-info">
                  <strong title={file.name}>
                    {file.name}
                  </strong>

                  <span>
                    {imageMode &&
                      `Page ${index + 1} · `}

                    {formatSize(file.size)}
                  </span>

                  {!imageMode &&
                    file.size > 25 * MIB && (
                      <small>
                        Large PDF · Chunked upload required
                      </small>
                    )}
                </div>

                {/* File actions */}

                <div className="dm-upload-row-actions">
                  {imageMode && (
                    <>
                      <button
                        type="button"
                        disabled={
                          disabled || index === 0
                        }
                        onClick={() =>
                          moveFile(index, index - 1)
                        }
                        aria-label="Move image up"
                        title="Move up"
                      >
                        <ArrowUp size={15} />
                      </button>

                      <button
                        type="button"
                        disabled={
                          disabled ||
                          index === files.length - 1
                        }
                        onClick={() =>
                          moveFile(index, index + 1)
                        }
                        aria-label="Move image down"
                        title="Move down"
                      >
                        <ArrowDown size={15} />
                      </button>
                    </>
                  )}

                  <button
                    type="button"
                    disabled={disabled}
                    className="dm-remove-file"
                    onClick={() => removeFile(index)}
                    aria-label={`Remove ${file.name}`}
                    title="Remove file"
                  >
                    <X size={17} />
                  </button>
                </div>
              </motion.div>
            ))}
          </AnimatePresence>

          {/* Selected storage size */}

          <div className="dm-storage-info">
            <div>
              <span>
                <HardDrive size={14} />

                Selected file size
              </span>

              <strong>
                {formatSize(totalSize)}
              </strong>
            </div>

            <div className="dm-storage-track">
              <div
                style={{
                  width: `${Math.min(
                    (totalSize / maxTotalSize) * 100,
                    100
                  )}%`,
                }}
              />
            </div>

            <small>
              {imageMode
                ? "60 MB combined image limit"
                : `${fileLimitLabel} PDF selection limit`}
            </small>
          </div>

        </div>
      )}
    </div>
  );
}
