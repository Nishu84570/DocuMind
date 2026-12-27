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

import "../styles/dashboard-stats.css";

// ==========================================
// FILE SIZE FORMATTER
// ==========================================

function formatBytes(bytes) {
  const value = Math.max(0, Number(bytes) || 0);

  if (!value) {
    return "0 B";
  }

  const units = ["B", "KB", "MB", "GB", "TB"];

  const index = Math.min(
    units.length - 1,
    Math.max(
      0,
      Math.floor(Math.log(value) / Math.log(1024))
    )
  );

  return `${Number(
    (value / 1024 ** index).toFixed(1)
  )} ${units[index]}`;
}

// ==========================================
// ANIMATED KPI VALUE
// ==========================================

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
    let start;

    function update(timestamp) {

      start ??= timestamp;

      const progress = Math.min(
        (timestamp - start) / 520,
        1
      );

      const eased = 1 - (1 - progress) ** 3;

      setDisplay(Math.round(target * eased));

      if (progress < 1) {
        frame = requestAnimationFrame(update);
      }
    }

    frame = requestAnimationFrame(update);

    return () => cancelAnimationFrame(frame);

  }, [value, reduceMotion]);

  return formatter
    ? formatter(display)
    : display.toLocaleString("en-IN");
}

// ==========================================
// DASHBOARD STATISTICS
// ==========================================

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
      caption: "Saved operations",
    },

    {
      label: "AI analyses",

      value: records.filter((item) =>
        [
          "PDF_ANALYSIS",
          "CONVERT_AND_ANALYZE",
        ].includes(item.operationType)
      ).length,

      icon: Sparkles,
      color: "lavender",
      caption: "AI-powered insights",
    },

    {
      label: "PDF conversions",

      value: records.filter((item) =>
        [
          "IMAGE_TO_PDF",
          "CONVERT_AND_ANALYZE",
        ].includes(item.operationType)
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
      caption: "Across saved operations",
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
                : { opacity: 0, y: 8 }
            }

            animate={{
              opacity: 1,
              y: 0,
            }}

            transition={{
              duration: reduceMotion ? 0 : 0.22,
              delay: reduceMotion ? 0 : index * 0.04,
            }}

          >

            <div
              className="dm-stat-icon"
              aria-hidden="true"
            >

              <Icon
                size={24}
                strokeWidth={1.9}
              />

            </div>

            <h3>{label}</h3>

            {loading ? (

              <div
                className="dm-number-skeleton"
                aria-label="Loading statistic"
              />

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

            <span className="dm-stat-caption">
              {caption}
            </span>

          </motion.article>

        )
      )}

    </section>

  );
}