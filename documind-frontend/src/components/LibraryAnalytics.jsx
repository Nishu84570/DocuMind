
import { useMemo, useState } from "react";

import {
  Activity,
  ChartPie,
  CalendarDays,
  BookOpen,
} from "lucide-react";

/* ==========================================
   OPERATION TYPES
   ========================================== */

const TYPES = [
  {
    key: "PDF_ANALYSIS",
    label: "AI analysis",
    color: "#60a5fa",
  },
  {
    key: "IMAGE_TO_PDF",
    label: "PDF conversion",
    color: "#34d399",
  },
  {
    key: "CONVERT_AND_ANALYZE",
    label: "Convert & analyze",
    color: "#f59e0b",
  },
  {
    key: "OTHER",
    label: "Other operations",
    color: "#94a3b8",
  },
];

const OPERATION_KEYS = new Set(
  TYPES.map((type) => type.key)
);

function operationType(record) {
  return OPERATION_KEYS.has(record.operationType)
    ? record.operationType
    : "OTHER";
}

function dateKey(date) {
  return [
    date.getFullYear(),
    date.getMonth() + 1,
    date.getDate(),
  ].join("-");
}

/* ==========================================
   LIBRARY ANALYTICS
   ========================================== */

export default function LibraryAnalytics({
  records = [],
}) {
  const [period, setPeriod] = useState(7);

  const analytics = useMemo(() => {
    const today = new Date();

    today.setHours(0, 0, 0, 0);

    const start = new Date(today);

    start.setDate(start.getDate() - period + 1);

    const end = new Date(today);

    end.setDate(end.getDate() + 1);

    const filtered = records.filter((record) => {
      if (!record.createdAt) return false;

      const date = new Date(record.createdAt);

      return date >= start && date < end;
    });

    const days = Array.from(
      { length: period },
      (_, index) => {
        const date = new Date(start);

        date.setDate(date.getDate() + index);

        return {
          key: dateKey(date),
          date,
          count: 0,
          pages: 0,
        };
      }
    );

    const dayMap = new Map(
      days.map((day) => [day.key, day])
    );

    const operationCounts = new Map();

    let pages = 0;

    filtered.forEach((record) => {
      const pageCount = Math.max(
        0,
        Number(record.pageCount) || 0
      );

      pages += pageCount;

      const day = dayMap.get(
        dateKey(new Date(record.createdAt))
      );

      if (day) {
        day.count += 1;
        day.pages += pageCount;
      }

      const type = operationType(record);

      operationCounts.set(
        type,
        (operationCounts.get(type) || 0) + 1
      );
    });

    const distribution = TYPES.map((type) => {
      const count =
        operationCounts.get(type.key) || 0;

      return {
        ...type,
        count,
        percentage: filtered.length
          ? (count / filtered.length) * 100
          : 0,
      };
    });

    return {
      days,
      distribution,
      total: filtered.length,
      pages,

      averagePages: filtered.length
        ? (pages / filtered.length).toFixed(1)
        : "0",

      activeDays: days.filter(
        (day) => day.count > 0
      ).length,
    };
  }, [records, period]);

  /* ========================================
     BAR CHART
     ======================================== */

  const maximum = Math.max(
    1,
    ...analytics.days.map((day) => day.count)
  );

  /* ========================================
     DONUT CHART
     ======================================== */

  let offset = 0;

  const segments = analytics.distribution
    .filter((item) => item.count > 0)
    .map((item) => {
      const segment = {
        ...item,
        offset,
      };

      offset += item.percentage;

      return segment;
    });

  const insights = [
    {
      label: "Average pages / operation",
      value: analytics.averagePages,
      icon: BookOpen,
      tone: "blue",
    },
    {
      label: "Active days",
      value: `${analytics.activeDays} / ${period}`,
      icon: CalendarDays,
      tone: "mint",
    },
  ];

  return (
    <section
      className="dla-section"
      aria-label="Document analytics"
    >
      {/* DATE RANGE SELECTOR */}

      <div className="dla-heading">
        <div
          className="dla-period"
          aria-label="Analytics date range"
        >
          {[7, 30, 90].map((value) => (
            <button
              type="button"
              key={value}
              className={
                period === value ? "active" : ""
              }
              aria-pressed={period === value}
              onClick={() => setPeriod(value)}
            >
              {value} days
            </button>
          ))}
        </div>
      </div>

      {/* KPI CARDS */}

      <div className="dla-insights">
        {insights.map(
          ({ label, value, icon: Icon, tone }) => (
            <article
              className={`dla-insight tone-${tone}`}
              key={label}
            >
              <div className="dla-insight-icon">
                <Icon size={25} strokeWidth={1.8} />
              </div>

              <strong title={String(value)}>
                {value}
              </strong>

              <span>{label}</span>
            </article>
          )
        )}
      </div>

      {/* ANALYTICS CHARTS */}

      <div className="dla-grid">

        {/* DOCUMENT ACTIVITY */}

        <article className="dla-panel">
          <div className="dla-panel-heading">
            <div>
              <h3>Document activity</h3>

              <p>
                Daily operations over {period} days
              </p>
            </div>

            <Activity size={23} />
          </div>

          <div className="dla-chart-total">
            <strong>
              {analytics.total.toLocaleString()}
            </strong>

            <span>Recorded operations</span>
          </div>

          <div
            className="dla-chart"
            role="img"
            aria-label={
              `Daily activity for ${period} days: ` +
              `${analytics.total} operations`
            }
          >
            {analytics.days.map((day, index) => (
              <div
                key={day.key}
                className="dla-chart-column"
                title={`${day.date.toLocaleDateString(
                  "en-IN"
                )}: ${day.count} operations, ${
                  day.pages
                } pages`}
              >
                <div className="dla-chart-track">
                  <div
                    className="dla-chart-bar"
                    style={{
                      height: `${
                        (day.count / maximum) * 100
                      }%`,
                    }}
                  >
                    {period === 7 && day.count > 0 && (
                      <span>{day.count}</span>
                    )}
                  </div>
                </div>

                {period === 7 ? (
                  <small>
                    {day.date.toLocaleDateString(
                      "en-IN",
                      { weekday: "short" }
                    )}
                  </small>
                ) : (
                  <small>
                    {index % Math.ceil(period / 5) === 0
                      ? day.date.getDate()
                      : ""}
                  </small>
                )}
              </div>
            ))}
          </div>

          <div className="dla-chart-footer">
            <span>
              {analytics.pages.toLocaleString()} pages
              processed
            </span>

            <span>
              {analytics.activeDays} active days
            </span>
          </div>
        </article>

        {/* OPERATION DISTRIBUTION */}

        <article className="dla-panel">
          <div className="dla-panel-heading">
            <div>
              <h3>Operation distribution</h3>

              <p>Breakdown by document workflow</p>
            </div>

            <ChartPie size={23} />
          </div>

          <div className="dla-distribution">
            <div className="dla-donut">
              <svg
                viewBox="0 0 140 140"
                role="img"
                aria-label="Operation distribution chart"
              >
                <circle
                  cx="70"
                  cy="70"
                  r="54"
                  fill="none"
                  stroke="var(--dm-border)"
                  strokeWidth="15"
                />

                {segments.map((segment) => (
                  <circle
                    key={segment.key}
                    cx="70"
                    cy="70"
                    r="54"
                    fill="none"
                    stroke={segment.color}
                    strokeWidth="15"
                    pathLength="100"
                    strokeDasharray={`${
                      segment.percentage
                    } ${
                      100 - segment.percentage
                    }`}
                    strokeDashoffset={-segment.offset}
                    transform="rotate(-90 70 70)"
                  />
                ))}
              </svg>

              <div className="dla-donut-label">
                <strong>
                  {analytics.total.toLocaleString()}
                </strong>

                <span>Operations</span>
              </div>
            </div>

            <div className="dla-legend">
              {analytics.distribution
                .filter(
                  (item) =>
                    item.key !== "OTHER" ||
                    item.count > 0
                )
                .map((item) => (
                  <div
                    className="dla-legend-row"
                    key={item.key}
                    title={`${item.count} operations`}
                  >
                    <i
                      style={{
                        background: item.color,
                      }}
                    />

                    <span>{item.label}</span>

                    <strong>
                      {item.percentage.toFixed(1)}%
                    </strong>
                  </div>
                ))}
            </div>
          </div>
        </article>

      </div>
    </section>
  );
}
