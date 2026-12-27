import {
  useEffect,
  useState,
} from "react";

import { Link } from "react-router-dom";

import {
  AlertCircle,
  ArrowRight,
  ArrowUpRight,
  MessageCircle,
  Images,
  LibraryBig,
  RefreshCw,
  Sparkles,
} from "lucide-react";

import { pdfApi } from "../api/api";

import StatsPanel from "../components/StatsPanel";

import "../styles/dashboard.css";

const tools = [

  {
    title: "AI Studio",

    description:
      "Explore your PDFs with AI chat, summaries and source-grounded insights.",

    icon: Sparkles,
    path: "/analyze",
    color: "blue",
    action: "Open AI Studio",
  },

  {
    title: "AI Support",

    description:
      "Chat with AI, revisit your PDFs, and learn with personalized practice.",

    icon: MessageCircle,
    path: "/ai-support",
    color: "lavender",
    action: "Open AI Support",
  },

  {
    title: "Image to PDF",

    description:
      "Arrange your images and turn them into one organized PDF document.",

    icon: Images,
    path: "/convert",
    color: "amber",
    action: "Convert images",
  },

  {
    title: "Document Library",

    description:
      "Find saved conversions and analyses, and review your document activity.",

    icon: LibraryBig,
    path: "/history",
    color: "mint",
    action: "View library",
  },
];

export default function Dashboard() {

  const [records, setRecords] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  const [refreshKey, setRefreshKey] =
    useState(0);

  useEffect(() => {

    let active = true;

    setLoading(true);
    setError("");

    async function loadHistory() {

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
            err.message ||
              "Unable to load document history."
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

  return (
    <div className="dm-dashboard">

      {error && (

        <div
          className="dm-inline-error"
          role="alert"
        >

          <AlertCircle size={19} />

          <span>{error}</span>

          <button
            type="button"
            className="dm-dashboard-refresh"

            onClick={() =>
              setRefreshKey((key) => key + 1)
            }
          >

            <RefreshCw size={15} />

            Retry

          </button>

        </div>

      )}

      {/* DASHBOARD KPIS */}

      <section className="dm-stat-section">

        <div className="dm-dashboard-heading dm-dashboard-main-heading">

          <div className="dm-dashboard-title-group">

            <h1 className="dm-dashboard-title">
              Dashboard
            </h1>

            <p className="dm-dashboard-subtitle">
              Your saved document operations
            </p>

          </div>

          <button
            type="button"
            className="dm-dashboard-refresh"
            disabled={loading}

            onClick={() =>
              setRefreshKey((key) => key + 1)
            }
          >

            <RefreshCw
              size={15}

              className={
                loading ? "dm-dashboard-spin" : ""
              }
            />

            Refresh

          </button>

        </div>

        <StatsPanel
          records={records}
          loading={loading}
          error={Boolean(error)}
        />

      </section>

      {/* PREMIUM TOOLKIT */}

      <section className="dm-tool-section">

        <div className="dm-dashboard-heading dm-toolkit-heading">

          <h2 className="dm-dashboard-title dm-toolkit-title">
            Your toolkit
          </h2>

        </div>

        <div className="dm-tools-grid">

          {tools.map(
            ({
              title,
              description,
              icon: Icon,
              path,
              color,
              action,
            }) => (

              <Link
                to={path}
                key={path}

                className={`dm-tool-card tone-${color}`}
              >

                <div className="dm-tool-top">

                  <div className="dm-tool-icon">

                    <Icon
                      size={26}
                      strokeWidth={1.8}
                    />

                  </div>

                  <ArrowUpRight
                    className="dm-tool-arrow"
                    size={20}
                  />

                </div>

                <h3>{title}</h3>

                <p>{description}</p>

                <div className="dm-tool-bottom">

                  {action}

                  <ArrowRight size={16} />

                </div>

              </Link>

            )
          )}

        </div>

      </section>

    </div>
  );
}