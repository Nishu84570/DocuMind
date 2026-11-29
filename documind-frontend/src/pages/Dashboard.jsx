
import { useEffect, useState } from "react";

import { Link } from "react-router-dom";

import {
  Sparkles,
  Images,
  LibraryBig,
  ArrowUpRight,
  AlertCircle,
  RefreshCw,
} from "lucide-react";

import {
  motion,
  useReducedMotion,
} from "framer-motion";

import { pdfApi } from "../api/api";

import StatsPanel from "../components/StatsPanel";

import "../styles/dashboard.css";

/* ==========================================
   AVAILABLE DOCUMENT TOOLS
   ========================================== */

const tools = [
  {
    title: "AI Studio",
    description:
      "Chat with PDFs, generate summaries, notes, quizzes and intelligent insights.",
    icon: Sparkles,
    path: "/analyze",
    color: "blue",
    action: "Open AI Studio",
  },
  {
    title: "Image to PDF",
    description:
      "Arrange images and convert them into a single PDF.",
    icon: Images,
    path: "/convert",
    color: "amber",
    action: "Convert images",
  },
  {
    title: "Library",
    description:
      "Explore saved documents and detailed usage analytics.",
    icon: LibraryBig,
    path: "/history",
    color: "mint",
    action: "Open library",
  },
];

/* ==========================================
   DASHBOARD
   ========================================== */

export default function Dashboard() {
  const [records, setRecords] = useState([]);

  const [loading, setLoading] = useState(true);

  const [error, setError] = useState("");

  const [refreshKey, setRefreshKey] = useState(0);

  const reduceMotion = useReducedMotion();

  /* ========================================
     LOAD DOCUMENT HISTORY
     ======================================== */

  useEffect(() => {
    let active = true;

    async function loadHistory() {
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
          setRecords(data);
        }

      } catch (err) {

        if (active) {
          setError(
            err.message || "Unable to load statistics."
          );
        }

      } finally {

        if (active) {
          setLoading(false);
        }
      }
    }

    loadHistory();

    return () => {
      active = false;
    };

  }, [refreshKey]);

  /* ========================================
     DASHBOARD UI
     ======================================== */

  return (
    <div className="dm-dashboard">

      {/* ERROR STATE */}

      {error && (
        <div className="dm-inline-error" role="alert">

          <AlertCircle size={20} />

          <span>{error}</span>

          <button
            type="button"
            onClick={() =>
              setRefreshKey((previous) => previous + 1)
            }
          >
            <RefreshCw size={15} />

            Retry
          </button>

        </div>
      )}

      {/* REAL BACKEND STATISTICS */}

      <StatsPanel
        records={records}
        loading={loading}
        error={Boolean(error)}
      />

      {/* DOCUMENT TOOLKIT */}

      <section className="dm-tool-section">

        <div className="dm-section-heading">

          <div>

            <h2>Your toolkit</h2>

            <p>
              Choose a workspace to get started.
            </p>

          </div>

        </div>

        <div
          className="dm-tools-grid"
          style={{
            gridTemplateColumns:
              "repeat(auto-fit, minmax(min(100%, 260px), 1fr))",
          }}
        >

          {tools.map(
            (
              {
                title,
                description,
                icon: Icon,
                path,
                color,
                action,
              },
              index
            ) => (

              <motion.div
                key={path}
                initial={
                  reduceMotion
                    ? false
                    : { opacity: 0, y: 12 }
                }
                animate={{
                  opacity: 1,
                  y: 0,
                }}
                transition={{
                  delay: reduceMotion
                    ? 0
                    : index * 0.07,
                }}
                whileHover={
                  reduceMotion
                    ? undefined
                    : { y: -4 }
                }
              >

                <Link
                  to={path}
                  className={`dm-tool-card tone-${color}`}
                  style={{
                    display: "flex",
                    flexDirection: "column",
                    alignItems: "center",
                    justifyContent: "center",
                    textAlign: "center",
                    height: "100%",
                    minHeight: "245px",
                    background: "var(--tone-bg)",
                    borderColor:
                      "color-mix(in srgb, var(--tone-ink) 20%, transparent)",
                  }}
                >

                  <div
                    className="dm-tool-top"
                    style={{
                      justifyContent: "center",
                      width: "100%",
                    }}
                  >

                    <div
                      className="dm-tool-icon"
                      style={{
                        background: "var(--dm-surface)",
                        color: "var(--tone-ink)",
                      }}
                    >

                      <Icon
                        size={30}
                        strokeWidth={1.7}
                      />

                    </div>

                  </div>

                  <h3>{title}</h3>

                  <p>{description}</p>

                  <div
                    className="dm-tool-bottom"
                    style={{
                      justifyContent: "center",
                      color: "var(--tone-ink)",
                      width: "100%",
                      gap: "9px",
                      marginTop: "auto",
                    }}
                  >

                    <span>{action}</span>

                    <ArrowUpRight size={18} />

                  </div>

                </Link>

              </motion.div>
            )
          )}

        </div>

      </section>

    </div>
  );
}
