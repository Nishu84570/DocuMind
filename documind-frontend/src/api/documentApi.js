import api, { getToken } from "./api";
import { PDF_UPLOAD_LIMIT_BYTES } from "./pdfLimits";

/* ==========================================
   DOCUMIND — DOCUMENT RAG API
========================================== */

export const DOCUMENT_CONFIG = Object.freeze({
  ENDPOINT: "/pdf/documents",

  MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,

  MAX_QUESTION_LENGTH: 4000,

  STATUS_TIMEOUT: 30000,

  PREPARATION_TIMEOUT: 1900000,

  CHAT_TIMEOUT: 180000,

  MAX_CONTEXT_CHARACTERS: 24000,
});

/* ==========================================
   DOCUMENT VALIDATION
========================================== */

export function validateDocumentId(documentId) {
  if (
    typeof documentId !== "string" ||
    !/^[a-f0-9]{64}$/.test(documentId)
  ) {
    throw new Error("Invalid document identifier.");
  }

  return documentId;
}

function requireAuthentication() {
  if (!getToken()) {
    throw new Error(
      "Your session has expired. Please sign in again."
    );
  }
}

function checkAbort(signal) {
  if (signal?.aborted) {
    throw new DOMException(
      "Request cancelled.",
      "AbortError"
    );
  }
}

function documentEndpoint(documentId) {
  return `${DOCUMENT_CONFIG.ENDPOINT}/${validateDocumentId(
    documentId
  )}`;
}

/* ==========================================
   GET DOCUMENT INDEX STATUS
========================================== */

export async function getDocumentStatus(
  documentId,
  { signal } = {}
) {
  requireAuthentication();
  checkAbort(signal);

  const response = await api.get(
    `${documentEndpoint(documentId)}/status`,
    {
      signal,
      timeout: DOCUMENT_CONFIG.STATUS_TIMEOUT,
    }
  );

  const result = response.data;

  if (result?.documentId !== documentId) {
    throw new Error(
      "Invalid document status response."
    );
  }

  return result;
}

/* ==========================================
   PREPARE DOCUMENT INDEX
========================================== */

export async function prepareDocument(
  documentId,
  { signal } = {}
) {
  requireAuthentication();
  checkAbort(signal);

  const response = await api.post(
    `${documentEndpoint(documentId)}/prepare`,
    null,
    {
      signal,
      timeout: DOCUMENT_CONFIG.PREPARATION_TIMEOUT,
    }
  );

  const result = response.data;

  if (
    result?.documentId !== documentId ||
    result?.status !== "READY" ||
    !Number.isInteger(result.totalPages) ||
    result.totalPages <= 0 ||
    result.processedPages !== result.totalPages ||
    result.totalChunks <= 0
  ) {
    throw new Error(
      "Document indexing did not complete successfully."
    );
  }

  return result;
}

/* ==========================================
   ENSURE DOCUMENT IS READY
========================================== */

export async function ensureDocumentReady(
  documentId,
  {
    signal,
    onProgress,
  } = {}
) {
  requireAuthentication();
  checkAbort(signal);

  onProgress?.({
    stage: "CHECKING",
    message: "Checking document index...",
    indeterminate: true,
  });

  const status = await getDocumentStatus(
    documentId,
    { signal }
  );

  checkAbort(signal);

  if (
    status.ready === true &&
    status.status === "READY" &&
    status.totalPages > 0 &&
    status.totalChunks > 0
  ) {
    const result = {
      ...status,
      cacheHit: true,
    };

    onProgress?.({
      stage: "READY",
      percentage: 100,
      indeterminate: false,
      result,
    });

    return result;
  }

  onProgress?.({
    stage: "INDEXING",
    message: "Extracting and indexing document content...",
    indeterminate: true,
  });

  const result = await prepareDocument(
    documentId,
    { signal }
  );

  checkAbort(signal);

  onProgress?.({
    stage: "READY",
    percentage: 100,
    indeterminate: false,
    result,
  });

  return result;
}

/* ==========================================
   AUTHENTICATED PDF PREVIEW CONFIGURATION

   Compatible with PDF.js HTTP range loading.
========================================== */

export function getDocumentPreviewConfig(documentId) {
  requireAuthentication();

  const baseUrl = (
    import.meta.env.VITE_API_BASE_URL ||
    "http://localhost:8080/api"
  ).replace(/\/+$/, "");

  return {
    url: `${baseUrl}${documentEndpoint(documentId)}/preview`,

    httpHeaders: {
      Authorization: `Bearer ${getToken()}`,
    },

    withCredentials: false,

    rangeChunkSize: 256 * 1024,

    disableRange: false,

    disableStream: true,

    disableAutoFetch: true,
  };
}

/* ==========================================
   ERROR MESSAGE NORMALIZATION
========================================== */

export function getDocumentErrorMessage(error) {
  const status =
    error?.status ||
    error?.response?.status;

  switch (status) {
    case 401:
      return "Your session has expired. Please sign in again.";

    case 403:
      return "You do not have access to this document.";

    case 404:
      return "Document not found. Please upload it again.";

    case 409:
      return "Document preparation is already running or the document is not ready. Please retry shortly.";

    case 413:
      return "The document exceeds the supported processing limits.";

    case 422:
      return "Unable to index this PDF. It may be encrypted, damaged, or contain no searchable text.";

    case 429:
      return "The server is busy. Please try again shortly.";

    case 503:
      return "Document processing is temporarily unavailable.";

    case 504:
      return "Document processing timed out. Please retry.";

    default:
      return (
        error?.message ||
        "Unable to process the document."
      );
  }
}

/* ==========================================
   PUBLIC API
========================================== */

export const documentApi = Object.freeze({
  status: getDocumentStatus,

  prepare: prepareDocument,

  ensureReady: ensureDocumentReady,

  previewConfig: getDocumentPreviewConfig,
});

export default documentApi;