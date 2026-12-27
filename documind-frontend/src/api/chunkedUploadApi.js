
import { createSHA256 } from "hash-wasm";
import api, { getToken } from "./api";
import { PDF_UPLOAD_LIMIT_BYTES, PDF_UPLOAD_LIMIT_LABEL } from "./pdfLimits";

/* ==========================================
   DOCUMIND — CHUNKED UPLOAD CONFIGURATION
========================================== */

export const UPLOAD_CONFIG = Object.freeze({
  MAX_FILE_SIZE: PDF_UPLOAD_LIMIT_BYTES,
  MAX_FILE_SIZE_LABEL: PDF_UPLOAD_LIMIT_LABEL,
  CHUNK_SIZE: 8 * 1024 * 1024,
  HASH_BUFFER_SIZE: 2 * 1024 * 1024,

  REQUEST_TIMEOUT: 120000,
  COMPLETE_TIMEOUT: 600000,

  MAX_RETRIES: 2,
  RETRY_DELAY: 1000,

  ENDPOINT: "/pdf/uploads",
});

/* ==========================================
   UPLOAD STAGES
========================================== */

export const UPLOAD_STAGE = Object.freeze({
  IDLE: "IDLE",
  HASHING: "HASHING",
  INITIALIZING: "INITIALIZING",
  UPLOADING: "UPLOADING",
  VERIFYING: "VERIFYING",
  COMPLETED: "COMPLETED",
  CANCELLED: "CANCELLED",
  ERROR: "ERROR",
});

/* ==========================================
   CANCELLATION UTILITIES
========================================== */

function createAbortError() {
  return new DOMException(
    "Upload cancelled.",
    "AbortError"
  );
}

function checkAbort(signal) {
  if (signal?.aborted) {
    throw createAbortError();
  }
}

export function isUploadCancelled(error) {
  return (
    error?.name === "AbortError" ||
    error?.name === "CanceledError" ||
    error?.code === "ERR_CANCELED"
  );
}

/* ==========================================
   AUTHENTICATION GUARD
========================================== */

function checkAuthentication(token) {
  if (!token || getToken() !== token) {
    throw new Error(
      "Your session has changed. Please log in again."
    );
  }
}

/* ==========================================
   FILE VALIDATION
========================================== */

export async function validateUploadFile(file) {
  if (!(file instanceof File)) {
    throw new Error("Select a valid PDF file.");
  }

  if (!/\.pdf$/i.test(file.name)) {
    throw new Error("Only PDF files are supported.");
  }

  if (file.size < 5) {
    throw new Error("The selected PDF is empty or invalid.");
  }

  if (file.size > UPLOAD_CONFIG.MAX_FILE_SIZE) {
    throw new Error(
      `PDF size must not exceed ${PDF_UPLOAD_LIMIT_LABEL}.`
    );
  }

  const header = new TextDecoder().decode(
    await file.slice(0, 5).arrayBuffer()
  );

  if (header !== "%PDF-") {
    throw new Error("Invalid PDF file.");
  }

  return true;
}

/* ==========================================
   PROGRESS CALLBACK
========================================== */

function emitProgress(callback, data) {
  if (typeof callback === "function") {
    callback(data);
  }
}

/* ==========================================
   INCREMENTAL SHA-256 HASHING
========================================== */

export async function calculateFileHash(
  file,
  { signal, onProgress } = {}
) {
  checkAbort(signal);

  const hasher = await createSHA256();

  hasher.init();

  let processedBytes = 0;

  const startedAt = performance.now();

  while (processedBytes < file.size) {
    checkAbort(signal);

    const end = Math.min(
      processedBytes + UPLOAD_CONFIG.HASH_BUFFER_SIZE,
      file.size
    );

    const buffer = await file
      .slice(processedBytes, end)
      .arrayBuffer();

    checkAbort(signal);

    hasher.update(new Uint8Array(buffer));

    processedBytes = end;

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.HASHING,

      processedBytes,

      totalBytes: file.size,

      percentage:
        (processedBytes / file.size) * 100,
    });
  }

  return {
    sha256: hasher.digest("hex"),

    hashingTimeMs: Math.round(
      performance.now() - startedAt
    ),
  };
}

/* ==========================================
   ABORTABLE RETRY DELAY
========================================== */

function delay(ms, signal) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(createAbortError());
      return;
    }

    function cleanup() {
      signal?.removeEventListener(
        "abort",
        handleAbort
      );
    }

    function handleAbort() {
      clearTimeout(timer);
      cleanup();
      reject(createAbortError());
    }

    const timer = setTimeout(() => {
      cleanup();
      resolve();
    }, ms);

    signal?.addEventListener(
      "abort",
      handleAbort,
      { once: true }
    );
  });
}

/* ==========================================
   RETRY POLICY
========================================== */

function isRetryable(error) {
  if (isUploadCancelled(error)) {
    return false;
  }

  return (
    [500, 502, 503, 504].includes(error?.status) ||
    error?.code === "ERR_NETWORK" ||
    error?.code === "ECONNABORTED" ||
    error?.code === "ETIMEDOUT"
  );
}

async function withRetry(operation, signal) {
  for (
    let attempt = 0;
    attempt <= UPLOAD_CONFIG.MAX_RETRIES;
    attempt++
  ) {
    checkAbort(signal);

    try {
      return await operation();
    } catch (error) {
      checkAbort(signal);

      if (
        !isRetryable(error) ||
        attempt === UPLOAD_CONFIG.MAX_RETRIES
      ) {
        throw error;
      }

      await delay(
        UPLOAD_CONFIG.RETRY_DELAY *
          Math.pow(2, attempt),
        signal
      );
    }
  }

  throw new Error("Upload retry limit reached.");
}

/* ==========================================
   INITIALIZE OR RESUME UPLOAD
========================================== */

export async function initializeUpload(
  file,
  sha256,
  signal
) {
  const response = await api.post(
    `${UPLOAD_CONFIG.ENDPOINT}/init`,
    {
      fileName: file.name,
      fileSizeBytes: file.size,
      sha256,
    },
    {
      signal,
      timeout: UPLOAD_CONFIG.REQUEST_TIMEOUT,
    }
  );

  return response.data;
}

/* ==========================================
   GET UPLOAD STATUS
========================================== */

export async function getUploadStatus(
  uploadId,
  signal
) {
  const response = await api.get(
    `${UPLOAD_CONFIG.ENDPOINT}/${encodeURIComponent(
      uploadId
    )}/status`,
    {
      signal,
      timeout: UPLOAD_CONFIG.REQUEST_TIMEOUT,
    }
  );

  return response.data;
}

/* ==========================================
   UPLOAD INDIVIDUAL CHUNK
========================================== */

export async function uploadChunk({
  uploadId,
  chunkIndex,
  chunk,
  signal,
  onUploadProgress,
}) {
  const formData = new FormData();

  formData.append(
    "chunk",
    chunk,
    `chunk-${chunkIndex}.part`
  );

  const response = await api.put(
    `${UPLOAD_CONFIG.ENDPOINT}/${encodeURIComponent(
      uploadId
    )}/chunks/${chunkIndex}`,
    formData,
    {
      signal,
      timeout: UPLOAD_CONFIG.REQUEST_TIMEOUT,
      onUploadProgress,
    }
  );

  return response.data;
}

/* ==========================================
   COMPLETE UPLOAD
========================================== */

export async function completeUpload(
  uploadId,
  signal
) {
  const response = await api.post(
    `${UPLOAD_CONFIG.ENDPOINT}/${encodeURIComponent(
      uploadId
    )}/complete`,
    null,
    {
      signal,
      timeout: UPLOAD_CONFIG.COMPLETE_TIMEOUT,
    }
  );

  return response.data;
}

/* ==========================================
   CANCEL UPLOAD SESSION
========================================== */

export async function cancelUpload(uploadId) {
  if (!uploadId) return;

  try {
    await api.delete(
      `${UPLOAD_CONFIG.ENDPOINT}/${encodeURIComponent(
        uploadId
      )}`,
      {
        timeout: 30000,
      }
    );
  } catch (error) {
    if (error?.status === 404) {
      return;
    }

    throw error;
  }
}

/* ==========================================
   MAIN CHUNKED UPLOAD ENGINE
========================================== */

export async function uploadPdf(
  file,
  {
    signal,
    onProgress,
    onSession,
  } = {}
) {
  const token = getToken();

  checkAuthentication(token);
  checkAbort(signal);

  await validateUploadFile(file);

  const startedAt = performance.now();

  let uploadId = null;

  try {
    /* ======================================
       PHASE 1 — SHA-256 HASH
    ====================================== */

    const {
      sha256,
      hashingTimeMs,
    } = await calculateFileHash(file, {
      signal,
      onProgress,
    });

    checkAbort(signal);
    checkAuthentication(token);

    /* ======================================
       PHASE 2 — CACHE CHECK
    ====================================== */

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.INITIALIZING,
      percentage: 0,
      totalBytes: file.size,
    });

    const initialized = await initializeUpload(
      file,
      sha256,
      signal
    );

    checkAbort(signal);
    checkAuthentication(token);

    /* ======================================
       CACHE HIT — NO BINARY UPLOAD
    ====================================== */

    if (initialized?.cacheHit === true) {
      if (
        initialized.documentId !== sha256 ||
        initialized.fileSizeBytes !== file.size ||
        initialized.status !== "COMPLETED"
      ) {
        throw new Error(
          "Invalid cached document response."
        );
      }

      const result = {
        uploadId: null,
        documentId: initialized.documentId,
        fileName: file.name,
        fileSizeBytes: file.size,
        sha256,
        cacheHit: true,
        resumed: false,

        // Existing cached bytes are not
        // independently rehashed by this client.
        integrityVerified: null,

        hashingTimeMs,

        elapsedMs: Math.round(
          performance.now() - startedAt
        ),

        status: UPLOAD_STAGE.COMPLETED,
      };

      emitProgress(onProgress, {
        stage: UPLOAD_STAGE.COMPLETED,
        percentage: 100,
        uploadedBytes: file.size,
        totalBytes: file.size,
        cacheHit: true,
      });

      return result;
    }

    /* ======================================
       PHASE 3 — VALIDATE UPLOAD SESSION
    ====================================== */

    uploadId = initialized?.uploadId;

    if (!uploadId) {
      throw new Error(
        "Backend did not return an upload session."
      );
    }

    const chunkSize = initialized.chunkSizeBytes;

    const totalChunks = initialized.totalChunks;

    if (
      chunkSize !== UPLOAD_CONFIG.CHUNK_SIZE ||
      totalChunks !== Math.ceil(file.size / chunkSize) ||
      initialized.fileSizeBytes !== file.size
    ) {
      throw new Error(
        "Invalid chunk configuration received."
      );
    }

    onSession?.({
      uploadId,
      sha256,
      resumed: Boolean(initialized.resumed),
      totalChunks,
    });

    /* ======================================
       PHASE 4 — RESTORE UPLOADED CHUNKS
    ====================================== */

    const uploadedChunks = new Set(
      initialized.uploadedChunks || []
    );

    function getChunkSize(index) {
      const start = index * chunkSize;

      return Math.min(
        chunkSize,
        file.size - start
      );
    }

    let uploadedBytes = 0;

    for (const index of uploadedChunks) {
      if (
        !Number.isInteger(index) ||
        index < 0 ||
        index >= totalChunks
      ) {
        throw new Error(
          "Invalid resumed chunk information."
        );
      }

      uploadedBytes += getChunkSize(index);
    }

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.UPLOADING,
      percentage:
        (uploadedBytes / file.size) * 100,
      uploadedBytes,
      totalBytes: file.size,
      completedChunks: uploadedChunks.size,
      totalChunks,
      resumed: Boolean(initialized.resumed),
    });

    /* ======================================
       PHASE 5 — UPLOAD MISSING CHUNKS
    ====================================== */

    for (
      let chunkIndex = 0;
      chunkIndex < totalChunks;
      chunkIndex++
    ) {
      checkAbort(signal);
      checkAuthentication(token);

      if (uploadedChunks.has(chunkIndex)) {
        continue;
      }

      const start = chunkIndex * chunkSize;

      const end = Math.min(
        start + chunkSize,
        file.size
      );

      const chunk = file.slice(start, end);

      const confirmedBytes = uploadedBytes;

      const status = await withRetry(
        () => {
          checkAuthentication(token);

          return uploadChunk({
            uploadId,
            chunkIndex,
            chunk,
            signal,

            onUploadProgress: (event) => {
              if (signal?.aborted) return;

              const currentBytes =
                confirmedBytes +
                Math.min(
                  event.loaded || 0,
                  chunk.size
                );

              emitProgress(onProgress, {
                stage: UPLOAD_STAGE.UPLOADING,

                percentage: Math.min(
                  100,
                  (currentBytes / file.size) * 100
                ),

                uploadedBytes: currentBytes,

                totalBytes: file.size,

                completedChunks:
                  uploadedChunks.size,

                totalChunks,

                currentChunk: chunkIndex + 1,
              });
            },
          });
        },
        signal
      );

      if (
        !Array.isArray(status?.uploadedChunks) ||
        !status.uploadedChunks.includes(chunkIndex)
      ) {
        throw new Error(
          `Chunk ${chunkIndex + 1} was not confirmed.`
        );
      }

      uploadedChunks.add(chunkIndex);

      uploadedBytes += chunk.size;

      emitProgress(onProgress, {
        stage: UPLOAD_STAGE.UPLOADING,

        percentage:
          (uploadedBytes / file.size) * 100,

        uploadedBytes,

        totalBytes: file.size,

        completedChunks: uploadedChunks.size,

        totalChunks,
      });
    }

    /* ======================================
       PHASE 6 — VERIFY SERVER STATE
    ====================================== */

    checkAbort(signal);
    checkAuthentication(token);

    const status = await getUploadStatus(
      uploadId,
      signal
    );

    if (
      status.receivedChunks !== totalChunks ||
      status.uploadedBytes !== file.size
    ) {
      throw new Error(
        "Some upload chunks are missing."
      );
    }

    /* ======================================
       PHASE 7 — ASSEMBLE AND VERIFY PDF
    ====================================== */

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.VERIFYING,
      percentage: 100,
      uploadedBytes: file.size,
      totalBytes: file.size,
      completedChunks: totalChunks,
      totalChunks,
    });

    const completed = await withRetry(
      () => {
        checkAuthentication(token);

        return completeUpload(
          uploadId,
          signal
        );
      },
      signal
    );

    checkAbort(signal);
    checkAuthentication(token);

    if (
      completed?.status !== "COMPLETED" ||
      completed.integrityVerified !== true ||
      completed.documentId !== sha256 ||
      completed.sha256 !== sha256 ||
      completed.fileSizeBytes !== file.size
    ) {
      throw new Error(
        "Uploaded PDF integrity verification failed."
      );
    }

    /* ======================================
       PHASE 8 — SUCCESS
    ====================================== */

    const result = {
      ...completed,

      resumed: Boolean(initialized.resumed),

      hashingTimeMs,

      elapsedMs: Math.round(
        performance.now() - startedAt
      ),
    };

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.COMPLETED,
      percentage: 100,
      uploadedBytes: file.size,
      totalBytes: file.size,
      completedChunks: totalChunks,
      totalChunks,
      cacheHit: Boolean(completed.cacheHit),
    });

    return result;

  } catch (error) {
    if (
      signal?.aborted ||
      isUploadCancelled(error)
    ) {
      emitProgress(onProgress, {
        stage: UPLOAD_STAGE.CANCELLED,
        uploadId,
      });

      throw createAbortError();
    }

    // Preserve incomplete sessions so the same
    // PDF can resume on a subsequent attempt.

    emitProgress(onProgress, {
      stage: UPLOAD_STAGE.ERROR,
      uploadId,
      message: error.message,
    });

    throw error;
  }
}

/* ==========================================
   PUBLIC API
========================================== */

export const chunkedUploadApi = Object.freeze({
  upload: uploadPdf,
  initialize: initializeUpload,
  status: getUploadStatus,
  uploadChunk,
  complete: completeUpload,
  cancel: cancelUpload,
  calculateHash: calculateFileHash,
  validateFile: validateUploadFile,
});

export default chunkedUploadApi;
