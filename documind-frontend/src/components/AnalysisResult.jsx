
import { useState } from "react";

import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";

import {
  Sparkles,
  Copy,
  Check,
  Download,
  FileText,
  Cpu,
  ChevronDown,
  ChevronUp,
  Clock3,
} from "lucide-react";

import { motion, AnimatePresence } from "framer-motion";
import toast from "react-hot-toast";

export default function AnalysisResult({
  result,
  analysis,
  modelUsed,
  pageCount,
}) {
  const [copied, setCopied] = useState(false);
  const [collapsed, setCollapsed] = useState(false);

  const text =
    typeof result === "string"
      ? result
      : result?.analysis ||
        result?.analysisResult ||
        analysis ||
        "";

  const model = result?.modelUsed || modelUsed;
  const pages = result?.pageCount ?? pageCount;

  if (!text) return null;

  const words = text.trim().split(/\s+/).filter(Boolean).length;
  const readingTime = Math.max(1, Math.ceil(words / 220));

  async function copyAnalysis() {
    try {
      await navigator.clipboard.writeText(text);

      setCopied(true);
      toast.success("Analysis copied");

      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      toast.error("Unable to copy analysis");
    }
  }

  function downloadAnalysis() {
    const blob = new Blob([text], {
      type: "text/markdown;charset=utf-8",
    });

    const url = URL.createObjectURL(blob);

    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = "documind-analysis.md";

    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();

    window.setTimeout(() => URL.revokeObjectURL(url), 1000);

    toast.success("Analysis export started");
  }

  return (
    <motion.section
      className="dm-analysis-result"
      initial={{ opacity: 0, y: 12 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.25 }}
    >
      <div className="dm-result-header">
        <div className="dm-result-title">
          <div className="dm-result-symbol">
            <Sparkles size={23} strokeWidth={1.7} />
          </div>

          <div>
            <h2>Document insights</h2>
            <p>AI-generated analysis</p>
          </div>
        </div>

        <button
          type="button"
          className="dm-result-icon-button"
          onClick={() => setCollapsed(!collapsed)}
          aria-expanded={!collapsed}
          aria-label="Toggle analysis result"
        >
          {collapsed ? (
            <ChevronDown size={20} />
          ) : (
            <ChevronUp size={20} />
          )}
        </button>
      </div>

      <div className="dm-result-metadata">
        {model && (
          <span className="dm-meta-chip">
            <Cpu size={14} />
            {model}
          </span>
        )}

        {pages !== undefined && pages !== null && (
          <span className="dm-meta-chip">
            <FileText size={14} />
            {pages} pages
          </span>
        )}

        <span className="dm-meta-chip">
          <Clock3 size={14} />
          {readingTime} min read
        </span>
      </div>

      <AnimatePresence initial={false}>
        {!collapsed && (
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
          >
            <div className="dm-result-toolbar">
              <span>Analysis report</span>

              <div>
                <button
                  type="button"
                  onClick={copyAnalysis}
                >
                  {copied ? (
                    <Check size={16} />
                  ) : (
                    <Copy size={16} />
                  )}

                  {copied ? "Copied" : "Copy"}
                </button>

                <button
                  type="button"
                  onClick={downloadAnalysis}
                >
                  <Download size={16} />
                  Export
                </button>
              </div>
            </div>

            <div className="dm-markdown">
              <ReactMarkdown remarkPlugins={[remarkGfm]}>
                {text}
              </ReactMarkdown>
            </div>

            <div className="dm-result-footer">
              <Sparkles size={14} />

              <span>
                AI-generated content may contain inaccuracies.
                Verify important information against the original document.
              </span>
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </motion.section>
  );
}
