
import axios from "axios";

/* ==========================================
   API CONFIGURATION
   ========================================== */

export const TOKEN_KEY = "documind_token";

export const USER_KEY = "documind_user";

const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL ||
  "http://localhost:8080/api";

const api = axios.create({
  baseURL: API_BASE_URL.replace(/\/+$/, ""),
  timeout: 420000,
});

/* ==========================================
   SESSION HELPERS
   ========================================== */

export function getToken() {
  return sessionStorage.getItem(TOKEN_KEY);
}

export function clearSession() {
  sessionStorage.removeItem(TOKEN_KEY);

  sessionStorage.removeItem(USER_KEY);
}

/* ==========================================
   JWT REQUEST INTERCEPTOR
   ========================================== */

api.interceptors.request.use(
  (config) => {
    const token = getToken();

    const url = config.url || "";

    const isPublicAuth =
      url.includes("/auth/login") ||
      url.includes("/auth/register");

    if (token && !isPublicAuth) {
      config.headers.Authorization =
        `Bearer ${token}`;
    }

    return config;
  },

  (error) => Promise.reject(error)
);

/* ==========================================
   RESPONSE ERROR HANDLING
   ========================================== */

api.interceptors.response.use(
  (response) => response,

  async (error) => {

    const status = error.response?.status;

    let data = error.response?.data;

    /* ======================================
       HANDLE BLOB ERROR RESPONSES
       ====================================== */

    if (data instanceof Blob) {
      try {

        const text = await data.text();

        try {

          data = JSON.parse(text);

        } catch {

          data = { message: text };

        }

      } catch {

        data = null;

      }
    }

    const url = error.config?.url || "";

    const isPublicAuth =
      url.includes("/auth/login") ||
      url.includes("/auth/register");

    /* ======================================
       HANDLE EXPIRED AUTHENTICATION
       ====================================== */

    if (status === 401 && !isPublicAuth) {

      clearSession();

      window.dispatchEvent(
        new CustomEvent("documind:unauthorized")
      );
    }

    /* ======================================
       HTTP ERROR MESSAGES
       ====================================== */

    const messages = {
      400: "Invalid request.",

      401: "Authentication required.",

      403: "Access denied.",

      404: "Requested resource was not found.",

      409: "Request conflicts with the current resource state.",

      413: "Uploaded file is too large.",

      422: "Document content could not be processed.",

      429: "AI request limit reached.",

      500: "Internal server error.",

      502: "AI service request failed.",

      503: "Service temporarily unavailable.",

      504: "AI service timed out.",
    };

    let message =
      data?.message ||
      data?.detail ||
      messages[status] ||
      "Something went wrong.";

    /* ======================================
       NETWORK AND CANCELLATION ERRORS
       ====================================== */

    if (error.code === "ERR_CANCELED") {

      message = "Request cancelled.";

    } else if (
      error.code === "ECONNABORTED" ||
      error.code === "ETIMEDOUT"
    ) {

      message = "Request timed out.";

    } else if (!error.response) {

      message =
        "Network request failed. Check backend connectivity and server logs.";

    }

    /* ======================================
       NORMALIZED ERROR
       ====================================== */

    const normalizedError = new Error(message);

    normalizedError.status = status;

    normalizedError.details = data;

    normalizedError.code = error.code;

    return Promise.reject(normalizedError);
  }
);

/* ==========================================
   AUTHENTICATION
   ========================================== */

async function login(credentials, password) {

  const payload =
    typeof credentials === "string"
      ? {
          email: credentials,
          password,
        }
      : credentials;

  const response = await api.post(
    "/auth/login",
    payload
  );

  return response.data;
}

async function register(details, email, password) {

  const payload =
    typeof details === "string"
      ? {
          fullName: details,
          email,
          password,
        }
      : details;

  const response = await api.post(
    "/auth/register",
    payload
  );

  return response.data;
}

async function me() {

  const response = await api.get("/auth/me");

  return response.data;
}

/* ==========================================
   AUTHENTICATION API EXPORTS
   ========================================== */

export const authApi = {
  login,
  register,
  me,

  loginUser: login,
  registerUser: register,

  signIn: login,
  signUp: register,

  getProfile: me,
};

/* ==========================================
   MULTIPART HELPERS
   ========================================== */

function appendOptional(formData, key, value) {

  if (
    value !== undefined &&
    value !== null &&
    String(value).trim() !== ""
  ) {

    formData.append(
      key,
      String(value).trim()
    );

  }
}

function appendImages(formData, images) {

  const files = Array.from(images || []);

  if (!files.length) {

    throw new Error(
      "Select at least one image."
    );

  }

  files.forEach((file) => {

    formData.append("images", file);

  });
}

/* ==========================================
   PDF ANALYSIS
   ========================================== */

async function analyze(file, prompt, pageRange) {

  if (!file) {

    throw new Error(
      "Select a PDF file."
    );

  }

  const options =
    prompt && typeof prompt === "object"
      ? prompt
      : {
          prompt,
          pageRange,
        };

  const formData = new FormData();

  formData.append("file", file);

  appendOptional(
    formData,
    "prompt",
    options.prompt
  );

  appendOptional(
    formData,
    "pageRange",
    options.pageRange
  );

  const response = await api.post(
    "/pdf/analyze",
    formData,
    {
      signal: options.signal,
    }
  );

  return response.data;
}

/* ==========================================
   IMAGE TO PDF WITH ORIENTATION
   ========================================== */

async function convert(
  images,
  orientation = "PORTRAIT"
) {

  const options =
    typeof orientation === "object" &&
    orientation !== null
      ? orientation
      : {
          orientation,
        };

  const selectedOrientation = String(
    options.orientation || "PORTRAIT"
  )
    .trim()
    .toUpperCase();

  if (
    selectedOrientation !== "PORTRAIT" &&
    selectedOrientation !== "LANDSCAPE"
  ) {

    throw new Error(
      "Select Portrait or Landscape orientation."
    );

  }

  const formData = new FormData();

  appendImages(formData, images);

  formData.append(
    "orientation",
    selectedOrientation
  );

  const response = await api.post(
    "/pdf/from-images",
    formData,
    {
      responseType: "blob",

      signal: options.signal,
    }
  );

  return response.data;
}

/* ==========================================
   CONVERT AND ANALYZE
   ========================================== */

async function convertAndAnalyze(
  images,
  prompt,
  pageRange
) {

  const options =
    prompt && typeof prompt === "object"
      ? prompt
      : {
          prompt,
          pageRange,
        };

  const formData = new FormData();

  appendImages(formData, images);

  appendOptional(
    formData,
    "prompt",
    options.prompt
  );

  appendOptional(
    formData,
    "pageRange",
    options.pageRange
  );

  const response = await api.post(
    "/pdf/convert-and-analyze",
    formData,
    {
      signal: options.signal,
    }
  );

  return response.data;
}

/* ==========================================
   DOCUMENT HISTORY
   ========================================== */

async function history() {

  const response = await api.get(
    "/pdf/history"
  );

  return response.data;
}

async function historyById(id) {

  const response = await api.get(
    `/pdf/history/${encodeURIComponent(id)}`
  );

  return response.data;
}

async function deleteHistory(id) {

  await api.delete(
    `/pdf/history/${encodeURIComponent(id)}`
  );
}

/* ==========================================
   PDF API EXPORTS
   ========================================== */

export const pdfApi = {

  // Document operations

  analyze,

  convert,

  convertAndAnalyze,

  // Document history

  history,

  historyById,

  deleteHistory,

  // Backward-compatible aliases

  analyzePdf: analyze,

  convertImages: convert,

  imagesToPdf: convert,

  getHistory: history,

  getHistoryById: historyById,
};

/* ==========================================
   FILE DOWNLOAD HELPER
   ========================================== */

export function downloadFile(
  data,
  filename = "documind-output.pdf",
  mimeType = "application/pdf"
) {

  const blob =
    data instanceof Blob
      ? data
      : new Blob([data], {
          type: mimeType,
        });

  const url = URL.createObjectURL(blob);

  const anchor = document.createElement("a");

  anchor.href = url;

  anchor.download = filename;

  document.body.appendChild(anchor);

  anchor.click();

  anchor.remove();

  setTimeout(() => {

    URL.revokeObjectURL(url);

  }, 1000);
}

/* ==========================================
   TEXT DOWNLOAD HELPER
   ========================================== */

export function downloadText(
  text,
  filename = "documind-analysis.md"
) {

  downloadFile(
    text,
    filename,
    "text/markdown;charset=utf-8"
  );
}

/* ==========================================
   FILE SIZE FORMATTER
   ========================================== */

export function formatBytes(bytes, decimals = 1) {

  const size = Number(bytes);

  if (!Number.isFinite(size) || size <= 0) {

    return "0 B";

  }

  const units = [
    "B",
    "KB",
    "MB",
    "GB",
    "TB",
  ];

  const index = Math.min(
    units.length - 1,

    Math.max(
      0,

      Math.floor(
        Math.log(size) / Math.log(1024)
      )
    )
  );

  return `${
    Number(
      (
        size / Math.pow(1024, index)
      ).toFixed(decimals)
    )
  } ${units[index]}`;
}

/* ==========================================
   FINAL EXPORTS
   ========================================== */

export {
  login,
  register,
  api,
};

export default api;
