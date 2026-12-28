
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
   PERSISTENT SESSION HELPERS
   ========================================== */

export const REMEMBER_KEY = "documind_remembered_session";

export function getToken() {
  return sessionStorage.getItem(TOKEN_KEY);
}

export function getRememberedSession() {
  try {
    return localStorage.getItem(REMEMBER_KEY);
  } catch {
    return null;
  }
}

export function rememberSession() {
  try {
    // Non-secret marker only. Credentials remain in the HttpOnly cookie.
    localStorage.setItem(REMEMBER_KEY, crypto.randomUUID());
  } catch {
    // Current-tab authentication still works.
  }
}

export function forgetRememberedSession(expected) {
  try {
    if (expected === undefined || getRememberedSession() === expected) {
      localStorage.removeItem(REMEMBER_KEY);
    }
  } catch {}
}

export function clearSession() {
  sessionStorage.removeItem(TOKEN_KEY);
  sessionStorage.removeItem(USER_KEY);
}

export function storeAuthentication(response) {
  const data = response?.data ?? response;

  if (!data?.token || !data?.email) {
    throw new Error("Invalid authentication response.");
  }

  const user = {
    id: data.userId,
    userId: data.userId,
    email: data.email,
    fullName: data.fullName || data.email.split("@")[0],
    name: data.fullName || data.email.split("@")[0],
    role: data.role || "USER"
  };

  sessionStorage.setItem(TOKEN_KEY, data.token);
  sessionStorage.setItem(USER_KEY, JSON.stringify(user));

  return user;
}

function publicEndpoint(url = "") {
  return [
    "/auth/login", "/auth/register", "/auth/refresh",
    "/auth/logout", "/health"
  ].some(path => url.includes(path));
}

function sessionExpired() {
  const error = new Error("Your session has expired. Please sign in again.");
  error.status = 401;
  return error;
}

function transient(error) {
  return [502, 503, 504].includes(error?.status)
    || ["ERR_NETWORK", "ECONNABORTED", "ETIMEDOUT"].includes(error?.code);
}

/* Backend startup readiness: only when explicitly needed. */

let readinessJob = null;
let readyAt = 0;

export async function waitForBackend(force = false) {
  if (!force && Date.now() - readyAt < 5000) return;
  if (readinessJob) return readinessJob;

  readinessJob = (async () => {
    const deadline = Date.now() + 90000;

    while (Date.now() < deadline) {
      try {
        const { data } = await api.get("/health", {
          timeout: Math.min(8000, Math.max(1000, deadline - Date.now()))
        });

        if (data?.status === "UP") {
          readyAt = Date.now();
          return;
        }
      } catch (error) {
        if ([400, 401, 403, 404].includes(error?.status)) throw error;
      }

      if (Date.now() < deadline) {
        await new Promise(resolve => setTimeout(resolve, 1500));
      }
    }

    const error = new Error(
      "The server is still starting. Please try again shortly."
    );

    error.status = 503;
    throw error;
  })();

  try {
    return await readinessJob;
  } finally {
    readinessJob = null;
  }
}

/* Silent renewal. Concurrent requests share a single renewal. */

let renewal = null;

async function refresh() {
  const marker = getRememberedSession();

  if (!marker) throw sessionExpired();

  if (renewal?.marker === marker) {
    return renewal.promise;
  }

  const job = (async () => {
    try {
      await waitForBackend();

      const { data } = await api.post(
        "/auth/refresh", null, {
          withCredentials: true,
          headers: { "X-DocuMind-Session": "1" },
          timeout: 30000
        }
      );

      if (getRememberedSession() !== marker) {
        throw new Error("Authentication session changed.");
      }

      storeAuthentication(data);

      window.dispatchEvent(new CustomEvent(
        "documind:session-renewed", { detail: data }
      ));

      return data;

    } catch (error) {
      if (
        [401, 403].includes(error?.status) &&
        getRememberedSession() === marker
      ) {
        forgetRememberedSession(marker);
        clearSession();

        window.dispatchEvent(
          new CustomEvent("documind:unauthorized")
        );
      }

      throw error;
    }
  })();

  renewal = { marker, promise: job };

  try {
    return await job;
  } finally {
    if (renewal?.promise === job) renewal = null;
  }
}

export async function getFreshToken() {
  const token = getToken();

  if (!getRememberedSession()) return token;

  let expiresSoon = !token;

  if (token) {
    try {
      const encoded = token.split(".")[1]
        .replace(/-/g, "+").replace(/_/g, "/");

      const claims = JSON.parse(atob(encoded));
      expiresSoon = !claims.exp || claims.exp * 1000 <= Date.now() + 60000;
    } catch {
      expiresSoon = true;
    }
  }

  if (expiresSoon) {
    await refresh();
    return getToken();
  }

  return token;
}

/* ==========================================
   JWT REQUEST INTERCEPTOR
   ========================================== */

api.interceptors.request.use(async config => {

  if (publicEndpoint(config.url)) return config;

  const marker = getRememberedSession();
  const token = await getFreshToken();

  if (marker !== getRememberedSession()) {
    throw new Error("Authentication session changed.");
  }

  config._documindMarker = marker;

  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }

  return config;
});

/* ==========================================
   RESPONSE ERROR HANDLING
   ========================================== */

api.interceptors.response.use(
  response => response,
  async error => {

    if (!error?.isAxiosError) {
      return Promise.reject(error);
    }

    const status = error.response?.status;
    const config = error.config;
    const isPublic = publicEndpoint(config?.url);

    if (status === 401 && !isPublic && config) {

      const marker = getRememberedSession();

      if (
        marker &&
        marker === config._documindMarker &&
        !config._documindRetried
      ) {
        try {
          const current = getToken();
          const previous = config.headers?.Authorization;

          if (!current || previous === `Bearer ${current}`) {
            await refresh();
          }

          if (getRememberedSession() !== marker) {
            throw new Error("Authentication session changed.");
          }

          config._documindRetried = true;

          return api.request(config);

        } catch (renewError) {
          return Promise.reject(renewError);
        }
      }

      if (marker === config._documindMarker) {
        forgetRememberedSession(marker);
        clearSession();

        window.dispatchEvent(
          new CustomEvent("documind:unauthorized")
        );
      }
    }

    let data = error.response?.data;

    if (data instanceof Blob) {
      try {
        const raw = await data.text();
        try { data = JSON.parse(raw); }
        catch { data = { message: raw }; }
      } catch {
        data = null;
      }
    }

    const messages = {
      400: "Invalid request.",
      401: "Authentication required.",
      403: "Access denied.",
      404: "Requested resource was not found.",
      409: "Request conflicts with the current resource state.",
      413: "Uploaded file is too large.",
      422: "Document content could not be processed.",
      429: "Request limit reached.",
      500: "Internal server error.",
      502: "Server temporarily unavailable.",
      503: "Server temporarily unavailable.",
      504: "Server response timed out."
    };

    let message = data?.message || data?.detail
      || messages[status] || "Something went wrong.";

    if (isPublic && [502, 503, 504].includes(status)) {
      message = "The server is temporarily unavailable. Please try again shortly.";
    }

    if (error.code === "ERR_CANCELED") {
      message = "Request cancelled.";
    } else if (["ECONNABORTED", "ETIMEDOUT"].includes(error.code)) {
      message = "The server is taking longer than expected. Please try again.";
    } else if (!error.response) {
      message = "Unable to connect to the server. Check your connection.";
    }

    const normalized = new Error(message);

    normalized.status = status;
    normalized.details = data;
    normalized.code = error.code;

    return Promise.reject(normalized);
  }
);

/* ==========================================
   AUTHENTICATION
   ========================================== */

const authOptions = {
  withCredentials: true,
  timeout: 30000
};

async function login(credentials, password) {

  const payload = typeof credentials === "string"
    ? { email: credentials, password }
    : credentials;

  await waitForBackend();

  try {
    return (await api.post("/auth/login", payload, authOptions)).data;
  } catch (error) {
    if (!transient(error)) throw error;

    await waitForBackend(true);

    return (await api.post("/auth/login", payload, authOptions)).data;
  }
}

async function register(details, email, password) {

  const payload = typeof details === "string"
    ? { fullName: details, email, password }
    : details;

  await waitForBackend();

  try {
    return (await api.post("/auth/register", payload, authOptions)).data;
  } catch (error) {
    if (!transient(error)) throw error;

    // A gateway failure can hide a successful registration.
    // Check credentials instead of blindly submitting registration again.
    await waitForBackend(true);

    try {
      return (await api.post("/auth/login", {
        email: payload.email,
        password: payload.password
      }, authOptions)).data;
    } catch (loginError) {
      if (transient(loginError)) throw loginError;

      throw new Error(
        "Registration could not be confirmed. Please try signing in or submit registration again."
      );
    }
  }
}

async function me() {
  await waitForBackend();
  return (await api.get("/auth/me")).data;
}

async function logout() {
  await waitForBackend();

  await api.post("/auth/logout", null, {
    ...authOptions,
    headers: { "X-DocuMind-Session": "1" }
  });
}

export const authApi = {
  login,
  register,
  me,
  refresh,
  logout,
  loginUser: login,
  registerUser: register,
  signIn: login,
  signUp: register,
  getProfile: me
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
