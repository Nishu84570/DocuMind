import { getFreshToken } from "./api";
import { getToken, clearSession } from "./api";

/* ==========================================
   DOCUMIND — UNIFIED SSE STREAMING ENGINE
========================================== */

const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL ||
  "http://localhost:8080/api"
).replace(/\/+$/, "");

const MAX_QUESTION_LENGTH = 4000;

const MAX_EVENT_BUFFER = 2 * 1024 * 1024;

const MAX_ANSWER_LENGTH = 2 * 1024 * 1024;

/* ==========================================
   AUTHENTICATION
========================================== */

async function createHeaders(json = false) {
  const token = await getFreshToken();

  if (!token) {
    throw new Error(
      "Your session has expired. Please sign in again."
    );
  }

  const headers = {
    Accept: "text/event-stream",

    Authorization: `Bearer ${token}`,
  };

  if (json) {
    headers["Content-Type"] = "application/json";
  }

  return headers;
}

/* ==========================================
   HTTP ERROR HANDLER
========================================== */

async function handleHttpError(response) {
  if (response.status === 401) {
    clearSession();

    window.dispatchEvent(
      new CustomEvent("documind:unauthorized")
    );
  }

  let message =
    `Request failed (${response.status}).`;

  let code = "HTTP_ERROR";

  try {
    const payload = await response.json();

    message =
      payload?.message ||
      payload?.detail ||
      message;

    code = payload?.code || code;
  } catch {
    // Preserve the default message.
  }

  const error = new Error(message);

  error.status = response.status;

  error.code = code;

  throw error;
}

/* ==========================================
   SHARED STREAM READER
========================================== */

async function readEventStream(
  response,
  {
    signal,
    onChunk,
    onMetadata,
    onDone,
    expectedDocumentId,
  } = {}
) {
  if (!response.ok) {
    await handleHttpError(response);
  }

  const contentType =
    response.headers.get("content-type") || "";

  if (!contentType.includes("text/event-stream")) {
    throw new Error(
      "Backend did not return an SSE response."
    );
  }

  if (!response.body) {
    throw new Error(
      "Streaming is not supported by this browser."
    );
  }

  const reader = response.body.getReader();

  const decoder = new TextDecoder("utf-8");

  let buffer = "";

  let completeAnswer = "";

  let metadata = {};

  let finalResult = null;

  let metadataReceived = false;

  let completed = false;

  /* ========================================
     VALIDATE DOCUMENT IDENTITY
  ======================================== */

  function validateIdentity(payload) {
    if (
      expectedDocumentId &&
      payload?.documentId !== expectedDocumentId
    ) {
      throw new Error(
        "Streaming response belongs to an unexpected document."
      );
    }
  }

  /* ========================================
     PROCESS INDIVIDUAL SSE EVENT
  ======================================== */

  function processEvent(block) {
    if (completed) return;

    let eventName = "message";

    const dataLines = [];

    for (const line of block.split(/\r\n|\n|\r/)) {
      if (!line || line.startsWith(":")) {
        continue;
      }

      if (line.startsWith("event:")) {
        eventName = line.slice(6).trim();
      }

      if (line.startsWith("data:")) {
        dataLines.push(
          line.slice(5).replace(/^ /, "")
        );
      }
    }

    if (!dataLines.length) return;

    let payload;

    try {
      payload = JSON.parse(
        dataLines.join("\n")
      );
    } catch {
      throw new Error(
        "Invalid streaming event received."
      );
    }

    switch (eventName) {
      case "metadata": {
        validateIdentity(payload);

        if (metadataReceived) {
          throw new Error(
            "Duplicate streaming metadata received."
          );
        }

        metadataReceived = true;

        metadata = payload;

        onMetadata?.(payload);

        break;
      }

      case "chunk": {
        if (
          expectedDocumentId &&
          !metadataReceived
        ) {
          throw new Error(
            "Streaming metadata is missing."
          );
        }

        if (typeof payload.text !== "string") {
          throw new Error(
            "Invalid streaming text received."
          );
        }

        if (
          completeAnswer.length +
            payload.text.length >
          MAX_ANSWER_LENGTH
        ) {
          throw new Error(
            "AI response exceeds the supported size."
          );
        }

        completeAnswer += payload.text;

        onChunk?.(
          payload.text,
          completeAnswer
        );

        break;
      }

      case "done": {
        validateIdentity(payload);

        if (
          expectedDocumentId &&
          !metadataReceived
        ) {
          throw new Error(
            "Streaming metadata is missing."
          );
        }

        if (!completeAnswer.trim()) {
          throw new Error(
            "AI returned an empty response."
          );
        }

        if (
          expectedDocumentId &&
          typeof payload.analysis === "string" &&
          payload.analysis.trim() !==
            completeAnswer.trim()
        ) {
          throw new Error(
            "Streamed answer integrity verification failed."
          );
        }

        finalResult = {
          ...metadata,
          ...payload,

          analysis: completeAnswer,

          sources: Array.isArray(payload.sources)
            ? payload.sources
            : Array.isArray(metadata.sources)
            ? metadata.sources
            : [],
        };

        completed = true;

        onDone?.(finalResult);

        break;
      }

      case "error": {
        const error = new Error(
          payload.message ||
            "AI streaming failed."
        );

        error.status = payload.status;

        error.code =
          payload.code || "STREAM_ERROR";

        error.partialAnswer = completeAnswer;

        throw error;
      }

      default:
        // Ignore unknown SSE event types.
        break;
    }
  }

  /* ========================================
     PROCESS COMPLETE EVENTS
  ======================================== */

  function processBuffer() {
    let separator;

    while (
      !completed &&
      (separator =
        /\r\n\r\n|\n\n|\r\r/.exec(buffer))
    ) {
      const block = buffer.slice(
        0,
        separator.index
      );

      buffer = buffer.slice(
        separator.index +
          separator[0].length
      );

      if (block.trim()) {
        processEvent(block);
      }
    }

    if (
      !completed &&
      buffer.length > MAX_EVENT_BUFFER
    ) {
      throw new Error(
        "Streaming event exceeds the supported size."
      );
    }
  }

  /* ========================================
     STREAM READ LOOP
  ======================================== */

  try {
    while (!completed) {
      if (signal?.aborted) {
        throw new DOMException(
          "Generation stopped.",
          "AbortError"
        );
      }

      const { value, done } =
        await reader.read();

      if (done) {
        buffer += decoder.decode();

        processBuffer();

        if (
          !completed &&
          buffer.trim()
        ) {
          processEvent(buffer);
        }

        break;
      }

      buffer += decoder.decode(value, {
        stream: true,
      });

      processBuffer();
    }

    if (!completed) {
      throw new Error(
        "AI response ended before completion."
      );
    }

    return finalResult;

  } catch (exception) {
    const error =
      exception instanceof Error
        ? exception
        : new Error(String(exception));

    if (error.partialAnswer === undefined) {
      error.partialAnswer = completeAnswer;
    }

    throw error;

  } finally {
    try {
      await reader.cancel();
    } catch {
      // Connection may already be closed.
    }

    reader.releaseLock();
  }
}

/* ==========================================
   NEW — DOCUMENT RAG CHAT

   No repeated PDF upload.
   No multipart request.
   Only documentId and question.
========================================== */

export async function streamDocumentChat({
  documentId,

  question,

  signal,

  onChunk,

  onMetadata,

  onDone,
}) {
  if (
    typeof documentId !== "string" ||
    !/^[a-f0-9]{64}$/.test(documentId)
  ) {
    throw new Error(
      "Invalid document identifier."
    );
  }

  if (typeof question !== "string") {
    throw new Error("Enter a valid question.");
  }

  const normalizedQuestion = question.trim();

  if (!normalizedQuestion) {
    throw new Error("Enter a question.");
  }

  if (
    normalizedQuestion.length >
    MAX_QUESTION_LENGTH
  ) {
    throw new Error(
      `Question must not exceed ${MAX_QUESTION_LENGTH} characters.`
    );
  }

  const response = await fetch(
    `${API_BASE_URL}/pdf/documents/${documentId}/chat/stream`,
    {
      method: "POST",

      headers: await createHeaders(true),

      body: JSON.stringify({
        question: normalizedQuestion,
      }),

      signal,

      cache: "no-store",
    }
  );

  return readEventStream(response, {
    signal,

    onChunk,

    onMetadata,

    onDone,

    expectedDocumentId: documentId,
  });
}

/* ==========================================
   LEGACY — MULTIPART PDF STREAMING

   Preserved for existing features.
========================================== */

export async function streamPdfAnalysis({
  file,

  prompt = "",

  pageRange = "",

  signal,

  onChunk,

  onMetadata,

  onDone,
}) {
  if (!file) {
    throw new Error("Select a PDF file.");
  }

  const formData = new FormData();

  formData.append("file", file);

  if (prompt.trim()) {
    formData.append(
      "prompt",
      prompt.trim()
    );
  }

  if (pageRange.trim()) {
    formData.append(
      "pageRange",
      pageRange.trim()
    );
  }

  const response = await fetch(
    `${API_BASE_URL}/pdf/analyze/stream`,
    {
      method: "POST",

      headers: await createHeaders(false),

      body: formData,

      signal,

      cache: "no-store",
    }
  );

  return readEventStream(response, {
    signal,

    onChunk,

    onMetadata,

    onDone,
  });
}

/* ==========================================
   PUBLIC API
========================================== */

export const streamingApi = Object.freeze({
  analyze: streamPdfAnalysis,

  chat: streamDocumentChat,
});

export default streamingApi;