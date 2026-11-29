
import { useEffect, useState } from "react";

import {
  FileText,
  Images,
  ChevronLeft,
  ChevronRight,
  Maximize2,
  Minimize2,
  ExternalLink,
  Eye,
  Layers3,
} from "lucide-react";

import { motion } from "framer-motion";

export default function DocumentPreview({
  files = [],
  imageMode = false,
  pdfBlob = null,
}) {
  const [urls, setUrls] = useState([]);
  const [activeIndex, setActiveIndex] = useState(0);
  const [expanded, setExpanded] = useState(false);
  const [generatedUrl, setGeneratedUrl] = useState("");

  useEffect(() => {
    const nextUrls = files.map((file) =>
      URL.createObjectURL(file)
    );

    setUrls(nextUrls);

    setActiveIndex((previous) =>
      Math.max(0, Math.min(previous, files.length - 1))
    );

    return () => {
      nextUrls.forEach((url) => URL.revokeObjectURL(url));
    };
  }, [files]);

  useEffect(() => {
    if (!pdfBlob) {
      setGeneratedUrl("");
      return;
    }

    const url = URL.createObjectURL(pdfBlob);
    setGeneratedUrl(url);

    return () => URL.revokeObjectURL(url);
  }, [pdfBlob]);

  useEffect(() => {
    if (!expanded) return;

    const previousOverflow = document.body.style.overflow;

    document.body.style.overflow = "hidden";

    function handleEscape(event) {
      if (event.key === "Escape") {
        setExpanded(false);
      }
    }

    document.addEventListener("keydown", handleEscape);

    return () => {
      document.body.style.overflow = previousOverflow;
      document.removeEventListener("keydown", handleEscape);
    };
  }, [expanded]);

  const safeIndex = Math.max(
    0,
    Math.min(activeIndex, files.length - 1)
  );

  const currentUrl = generatedUrl || urls[safeIndex];
  const showImages = imageMode && !generatedUrl;

  const currentName = generatedUrl
    ? "documind-output.pdf"
    : files[safeIndex]?.name;

  return (
    <section
      className={[
        "dm-preview-panel",
        expanded ? "dm-preview-expanded" : "",
      ].join(" ")}
      aria-label="Document preview"
    >
      <div className="dm-preview-header">
        <div className="dm-preview-heading">
          <div className="dm-preview-heading-icon">
            <Eye size={19} />
          </div>

          <div>
            <h2>Document preview</h2>
            <p>
              {generatedUrl
                ? "Generated PDF"
                : showImages
                ? "Image page arrangement"
                : "Original PDF document"}
            </p>
          </div>
        </div>

        {currentUrl && (
          <div className="dm-preview-actions">
            <a
              href={currentUrl}
              target="_blank"
              rel="noopener noreferrer"
              title="Open in new tab"
              aria-label="Open preview in new tab"
            >
              <ExternalLink size={17} />
            </a>

            <button
              type="button"
              onClick={() => setExpanded(!expanded)}
              aria-label={
                expanded ? "Close expanded preview" : "Expand preview"
              }
              title={expanded ? "Minimize" : "Expand"}
            >
              {expanded ? (
                <Minimize2 size={18} />
              ) : (
                <Maximize2 size={18} />
              )}
            </button>
          </div>
        )}
      </div>

      {!currentUrl ? (
        <div className="dm-preview-empty">
          <div className="dm-paper-stack">
            <div className="dm-paper-back" />

            <div className="dm-paper-front">
              {imageMode ? (
                <Images size={43} strokeWidth={1.2} />
              ) : (
                <FileText size={43} strokeWidth={1.2} />
              )}

              <span />
              <span />
              <span />
            </div>
          </div>

          <h3>Nothing to preview yet</h3>

          <p>
            {imageMode
              ? "Upload images to preview their page arrangement."
              : "Upload a PDF to view your document here."}
          </p>
        </div>
      ) : (
        <>
          <div className="dm-preview-filebar">
            <FileText size={16} />
            <span title={currentName}>{currentName}</span>

            {showImages && (
              <small>
                {safeIndex + 1} / {files.length}
              </small>
            )}
          </div>

          <div className="dm-preview-content">
            {showImages ? (
              <motion.img
                key={currentUrl}
                initial={{ opacity: 0, scale: 0.98 }}
                animate={{ opacity: 1, scale: 1 }}
                src={currentUrl}
                alt={currentName}
                className="dm-preview-image"
              />
            ) : (
              <iframe
                key={currentUrl}
                src={`${currentUrl}#toolbar=1&navpanes=0`}
                title={currentName || "PDF preview"}
                className="dm-pdf-frame"
              />
            )}
          </div>

          {showImages && (
            <>
              <div className="dm-preview-pagination">
                <button
                  type="button"
                  disabled={safeIndex === 0}
                  onClick={() =>
                    setActiveIndex((previous) => previous - 1)
                  }
                  aria-label="Previous image"
                >
                  <ChevronLeft size={19} />
                </button>

                <span>
                  <Layers3 size={15} />
                  Page {safeIndex + 1} of {files.length}
                </span>

                <button
                  type="button"
                  disabled={safeIndex >= files.length - 1}
                  onClick={() =>
                    setActiveIndex((previous) => previous + 1)
                  }
                  aria-label="Next image"
                >
                  <ChevronRight size={19} />
                </button>
              </div>

              <div className="dm-preview-thumbnails">
                {urls.map((url, index) => (
                  <button
                    key={url}
                    type="button"
                    className={
                      index === safeIndex ? "selected" : ""
                    }
                    onClick={() => setActiveIndex(index)}
                    aria-label={`Preview page ${index + 1}`}
                    aria-pressed={index === safeIndex}
                  >
                    <img
                      src={url}
                      alt={`Page ${index + 1}`}
                    />

                    <span>{index + 1}</span>
                  </button>
                ))}
              </div>
            </>
          )}
        </>
      )}
    </section>
  );
}
