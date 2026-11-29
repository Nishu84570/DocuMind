
import { useEffect, useState } from "react";

import {
  Files,
  Sparkles,
  BookOpen,
  Images,
  HardDrive,
} from "lucide-react";

import {
  motion,
  useReducedMotion,
} from "framer-motion";

/* ==========================================
   FILE SIZE FORMATTER
   ========================================== */

function formatBytes(bytes) {
  const value = Math.max(0, Number(bytes) || 0);

  if (!value) return "0 B";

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

/* ==========================================
   ANIMATED STATISTICS
   ========================================== */

function AnimatedNumber({ value, formatter }) {
  const [display, setDisplay] = useState(0);

  const reduceMotion = useReducedMotion();

  useEffect(() => {
    const target = Math.max(0, Number(value) || 0);

    if (reduceMotion) {
      setDisplay(target);
      return;
    }

    let frame;
    let startTime;

    function update(timestamp) {
      if (startTime === undefined) {
        startTime = timestamp;
      }

      const progress = Math.min(
        (timestamp - startTime) / 650,
        1
      );

      const eased = 1 - Math.pow(1 - progress, 3);

      setDisplay(Math.round(target * eased));

      if (progress < 1) {
        frame = requestAnimationFrame(update);
      }
    }

    frame = requestAnimationFrame(update);

    return () => cancelAnimationFrame(frame);
  }, [value, reduceMotion]);

  return (
    <>
      {formatter
        ? formatter(display)
        : display.toLocaleString("en-IN")}
    </>
  );
}

/* ==========================================
   DOCUMENT STATISTICS
   ========================================== */

export default function StatsPanel({
  records = [],
  loading = false,
  error = false,
}) {
  const reduceMotion = useReducedMotion();

  const stats = [
    {
      label: "Total records",
      value: records.length,
      icon: Files,
      color: "blue",
      caption: "Saved document operations",
    },
    {
      label: "AI analyses",
      value: records.filter(
        (item) =>
          item.operationType === "PDF_ANALYSIS" ||
          item.operationType === "CONVERT_AND_ANALYZE"
      ).length,
      icon: Sparkles,
      color: "lavender",
      caption: "Saved AI-powered insights",
    },
    {
      label: "PDF conversions",
      value: records.filter(
        (item) =>
          item.operationType === "IMAGE_TO_PDF" ||
          item.operationType === "CONVERT_AND_ANALYZE"
      ).length,
      icon: Images,
      color: "amber",
      caption: "Image conversion operations",
    },
    {
      label: "Pages processed",
      value: records.reduce(
        (sum, item) =>
          sum + (Number(item.pageCount) || 0),
        0
      ),
      icon: BookOpen,
      color: "mint",
      caption: "Across all saved operations",
    },
    {
      label: "Processed file size",
      value: records.reduce(
        (sum, item) =>
          sum + (Number(item.pdfSizeBytes) || 0),
        0
      ),
      icon: HardDrive,
      color: "cyan",
      caption: "Combined recorded PDF size",
      formatter: formatBytes,
    },
  ];

  return (
    <section
      className="dm-stats-grid"
      aria-label="Document statistics"
      aria-busy={loading}
      style={{
        gridTemplateColumns:
          "repeat(auto-fit, minmax(min(100%, 175px), 1fr))",
      }}
    >
      {stats.map(
        (
          {
            label,
            value,
            icon: Icon,
            color,
            caption,
            formatter,
          },
          index
        ) => (
          <motion.article
            key={label}
            className={`dm-stat-card tone-${color}`}
            initial={
              reduceMotion
                ? false
                : { opacity: 0, y: 10 }
            }
            animate={{ opacity: 1, y: 0 }}
            transition={{
              delay: reduceMotion ? 0 : index * 0.05,
            }}
          >
            <div className="dm-stat-icon">
              <Icon size={25} strokeWidth={1.8} />
            </div>

            {loading ? (
              <div className="dm-skeleton dm-number-skeleton" />
            ) : (
              <strong className="dm-stat-value">
                {error ? (
                  "—"
                ) : (
                  <AnimatedNumber
                    value={value}
                    formatter={formatter}
                  />
                )}
              </strong>
            )}

            <h3>{label}</h3>

            <span className="dm-stat-caption">
              {caption}
            </span>
          </motion.article>
        )
      )}
    </section>
  );
}
