import api from "./api";

/* ==============================================
   PDF PREPARATION CONFIGURATION
============================================== */

export const PREPARATION_CONFIG = Object.freeze({

    MAX_FILE_SIZE: 25 * 1024 * 1024,

    REQUEST_TIMEOUT: 240000,

    ENDPOINT: "/pdf/prepare"

});


/* ==============================================
   PREPARATION PURPOSE
============================================== */

export const PREPARATION_PURPOSE = Object.freeze({

    CHAT: "CHAT",

    QUIZ: "QUIZ",

    BOTH: "BOTH"

});


/* ==============================================
   PREPARATION STATUS
============================================== */

export const PREPARATION_STATUS = Object.freeze({

    IDLE: "IDLE",

    PREPARING: "PREPARING",

    READY: "READY",

    ERROR: "ERROR",

    CANCELLED: "CANCELLED"

});


/* ==============================================
   PROCESSING STRATEGY
============================================== */

export const PROCESSING_STRATEGY = Object.freeze({

    LOCAL_TEXT: "LOCAL_TEXT",

    REMOTE_FILE: "REMOTE_FILE"

});


/* ==============================================
   INTERNAL UTILITIES
============================================== */

function createAbortError() {

    return new DOMException(

        "PDF preparation cancelled.",

        "AbortError"

    );

}


export function isPreparationCancelled(error) {

    return (

        error?.name === "AbortError" ||

        error?.name === "CanceledError" ||

        error?.code === "ERR_CANCELED"

    );

}


/* ==============================================
   NORMALIZE PURPOSE
============================================== */

function normalizePurpose(purpose) {

    const normalized = String(

        purpose || PREPARATION_PURPOSE.CHAT

    ).trim().toUpperCase();

    if (

        !Object.values(
            PREPARATION_PURPOSE
        ).includes(normalized)

    ) {

        throw new Error(
            "Invalid PDF preparation purpose."
        );

    }

    return normalized;

}


/* ==============================================
   NORMALIZE PAGE RANGE
============================================== */

function normalizePageRange(pageRange) {

    if (pageRange == null) {

        return "";

    }

    return String(pageRange).trim();

}


/* ==============================================
   VALIDATE PDF FILE
============================================== */

async function validatePdf(file) {

    if (!(file instanceof File)) {

        throw new Error(
            "Please select a valid PDF file."
        );

    }

    if (file.size === 0) {

        throw new Error(
            "The selected PDF is empty."
        );

    }

    if (

        file.size >
        PREPARATION_CONFIG.MAX_FILE_SIZE

    ) {

        throw new Error(
            "PDF size must not exceed 25 MB."
        );

    }

    const headerBuffer = await file

        .slice(0, 5)

        .arrayBuffer();

    const header = new TextDecoder()

        .decode(headerBuffer);

    if (header !== "%PDF-") {

        throw new Error(
            "The selected file is not a valid PDF."
        );

    }

}


/* ==============================================
   VALIDATE BACKEND RESPONSE
============================================== */

function validatePreparationResponse(data) {

    if (!data || typeof data !== "object") {

        throw new Error(
            "Invalid PDF preparation response."
        );

    }

    if (

        data.status !==
        PREPARATION_STATUS.READY

    ) {

        throw new Error(

            data.message ||

            "PDF preparation did not complete."

        );

    }

    if (

        !Object.values(
            PROCESSING_STRATEGY
        ).includes(data.processingStrategy)

    ) {

        throw new Error(
            "Unsupported PDF processing strategy."
        );

    }

    if (

        !Number.isInteger(data.pageCount) ||

        data.pageCount <= 0

    ) {

        throw new Error(
            "Invalid PDF page count."
        );

    }

    if (

        !Number.isSafeInteger(
            data.pdfSizeBytes
        ) ||

        data.pdfSizeBytes <= 0

    ) {

        throw new Error(
            "Invalid prepared PDF size."
        );

    }

    if (

        !Number.isFinite(
            data.preparationTimeMs
        ) ||

        data.preparationTimeMs < 0

    ) {

        throw new Error(
            "Invalid PDF preparation duration."
        );

    }

    return data;

}


/* ==============================================
   AUTHENTICATION SCOPE
============================================== */

/*
 * In-flight requests must never be shared
 * between different authenticated sessions.
 */

function getAuthenticationScope() {

    const token = sessionStorage.getItem(
        "documind_token"
    );

    if (!token || !token.trim()) {

        throw new Error(
            "Please log in to prepare a PDF."
        );

    }

    return token;

}


/* ==============================================
   EXECUTE PREPARATION REQUEST
============================================== */

async function executePreparation(

    file,

    purpose,

    pageRange,

    signal,

    authenticationScope

) {

    if (signal?.aborted) {

        throw createAbortError();

    }

    await validatePdf(file);

    if (signal?.aborted) {

        throw createAbortError();

    }

    if (

        getAuthenticationScope() !==
        authenticationScope

    ) {

        throw createAbortError();

    }

    const formData = new FormData();

    formData.append(
        "file",
        file,
        file.name
    );

    formData.append(
        "purpose",
        purpose
    );

    if (pageRange) {

        formData.append(
            "pageRange",
            pageRange
        );

    }

    const startedAt = performance.now();

    /*
     * Existing Axios instance handles:
     *
     * - Backend base URL
     * - JWT authorization
     * - Unauthorized session handling
     * - API error normalization
     *
     * Browser/Axios handles the multipart boundary.
     */

    const response = await api.post(

        PREPARATION_CONFIG.ENDPOINT,

        formData,

        {

            timeout:
                PREPARATION_CONFIG.REQUEST_TIMEOUT,

            signal,

            headers: {

                Accept: "application/json"

            }

        }

    );

    if (signal?.aborted) {

        throw createAbortError();

    }

    if (

        getAuthenticationScope() !==
        authenticationScope

    ) {

        throw createAbortError();

    }

    const data = validatePreparationResponse(
        response.data
    );

    return {

        status: PREPARATION_STATUS.READY,

        fileName:
            data.fileName || file.name,

        pageCount:
            data.pageCount,

        pdfSizeBytes:
            data.pdfSizeBytes,

        processingStrategy:
            data.processingStrategy,

        /*
         * Current backend DTO does not expose
         * reliable remote-file cache HIT/MISS.
         *
         * null means unknown.
         */

        cacheHit:

            data.processingStrategy ===
            PROCESSING_STRATEGY.LOCAL_TEXT

                ? Boolean(data.cacheHit)

                : null,

        preparationTimeMs:
            data.preparationTimeMs,

        clientPreparationTimeMs:

            Math.round(

                performance.now() -
                startedAt

            ),

        message:

            data.message ||

            "PDF is ready for AI processing.",

        purpose,

        pageRange,

        preparedAt: Date.now()

    };

}


/* ==============================================
   IN-FLIGHT REQUEST REGISTRY
============================================== */

/*
 * File object identity prevents accidental
 * sharing between different files that happen
 * to have the same name and size.
 *
 * WeakMap avoids retaining unused File objects.
 */

const activePreparations = new WeakMap();


function getFileRequests(file) {

    let requests = activePreparations.get(file);

    if (!requests) {

        requests = new Map();

        activePreparations.set(

            file,

            requests

        );

    }

    return requests;

}


/* ==============================================
   REQUEST SUBSCRIBER MANAGEMENT
============================================== */

/*
 * Multiple consumers can wait for one request.
 *
 * Cancelling one consumer does not cancel
 * the shared request for other consumers.
 *
 * The underlying request is cancelled when
 * no consumers remain.
 */

function subscribeToPreparation(

    entry,

    signal

) {

    return new Promise((resolve, reject) => {

        if (signal?.aborted) {

            reject(createAbortError());

            return;

        }

        entry.subscribers++;

        let settled = false;

        function cleanup() {

            if (settled) {

                return false;

            }

            settled = true;

            signal?.removeEventListener(

                "abort",

                handleAbort

            );

            entry.subscribers = Math.max(

                0,

                entry.subscribers - 1

            );

            return true;

        }

        function handleAbort() {

            if (!cleanup()) {

                return;

            }

            reject(createAbortError());

            if (

                entry.subscribers === 0 &&

                !entry.finished

            ) {

                entry.controller.abort();

            }

        }

        signal?.addEventListener(

            "abort",

            handleAbort,

            { once: true }

        );

        entry.promise.then(

            result => {

                if (cleanup()) {

                    resolve(result);

                }

            },

            error => {

                if (cleanup()) {

                    reject(error);

                }

            }

        );

    });

}


/* ==============================================
   PUBLIC PDF PREPARATION API
============================================== */

export async function preparePdf(

    file,

    options = {}

) {

    const {

        purpose = PREPARATION_PURPOSE.CHAT,

        pageRange = "",

        signal

    } = options;

    if (signal?.aborted) {

        throw createAbortError();

    }

    if (!(file instanceof File)) {

        throw new Error(
            "A valid PDF file is required."
        );

    }

    const normalizedPurpose =
        normalizePurpose(purpose);

    const normalizedRange =
        normalizePageRange(pageRange);

    const authenticationScope =
        getAuthenticationScope();

    const requestKey = JSON.stringify([

        authenticationScope,

        normalizedPurpose,

        normalizedRange

    ]);

    const requests = getFileRequests(file);

    let entry = requests.get(requestKey);

    /*
     * Join an existing compatible request.
     */

    if (

        entry &&

        !entry.finished &&

        !entry.controller.signal.aborted

    ) {

        return subscribeToPreparation(

            entry,

            signal

        );

    }

    /* ==========================================
       CREATE NEW PREPARATION REQUEST
    ========================================== */

    const controller = new AbortController();

    entry = {

        controller,

        subscribers: 0,

        finished: false,

        promise: null

    };

    const currentEntry = entry;

    requests.set(

        requestKey,

        currentEntry

    );

    currentEntry.promise = executePreparation(

        file,

        normalizedPurpose,

        normalizedRange,

        controller.signal,

        authenticationScope

    ).finally(() => {

        currentEntry.finished = true;

        /*
         * Do not remove a newer request that
         * replaced an older cancelled request.
         */

        if (

            requests.get(requestKey) ===
            currentEntry

        ) {

            requests.delete(requestKey);

        }

        if (requests.size === 0) {

            activePreparations.delete(file);

        }

    });

    return subscribeToPreparation(

        currentEntry,

        signal

    );

}


/* ==============================================
   CHAT PREPARATION
============================================== */

export function preparePdfForChat(

    file,

    options = {}

) {

    return preparePdf(

        file,

        {

            ...options,

            purpose: PREPARATION_PURPOSE.CHAT

        }

    );

}


/* ==============================================
   QUIZ PREPARATION
============================================== */

export function preparePdfForQuiz(

    file,

    options = {}

) {

    return preparePdf(

        file,

        {

            ...options,

            purpose: PREPARATION_PURPOSE.QUIZ

        }

    );

}


/* ==============================================
   COMBINED PREPARATION
============================================== */

export function preparePdfForBoth(

    file,

    options = {}

) {

    return preparePdf(

        file,

        {

            ...options,

            purpose: PREPARATION_PURPOSE.BOTH

        }

    );

}


/* ==============================================
   CANCEL FILE PREPARATIONS
============================================== */

export function cancelPdfPreparation(file) {

    if (!(file instanceof File)) {

        return;

    }

    const requests = activePreparations.get(
        file
    );

    if (!requests) {

        return;

    }

    for (const entry of requests.values()) {

        if (!entry.finished) {

            entry.controller.abort();

        }

    }

    /*
     * Keep registry cleanup in the request's
     * finally block.
     */

}


/* ==============================================
   PREPARATION ERROR MESSAGE
============================================== */

export function getPreparationErrorMessage(error) {

    if (isPreparationCancelled(error)) {

        return "PDF preparation cancelled.";

    }

    const status =

        error?.status ??

        error?.response?.status;

    switch (status) {

        case 400:

            return (
                error?.message ||
                "Invalid PDF or page range."
            );

        case 401:

            return (
                "Your session has expired. " +
                "Please log in again."
            );

        case 403:

            return (
                "You do not have permission " +
                "to prepare this PDF."
            );

        case 413:

            return (
                "The selected PDF exceeds " +
                "the allowed file size."
            );

        case 429:

            return (
                "AI request limit reached. " +
                "Please wait and try again."
            );

        case 502:

        case 503:

            return (
                "AI preparation service is " +
                "temporarily unavailable."
            );

        case 504:

            return (
                "PDF preparation timed out. " +
                "Please try again."
            );

        default:

            break;

    }

    if (

        error?.code === "ECONNABORTED" ||

        error?.code === "ETIMEDOUT"

    ) {

        return (
            "PDF preparation took too long. " +
            "Please try again."
        );

    }

    if (error?.code === "ERR_NETWORK") {

        return (
            "Unable to connect to the server. " +
            "Check your connection."
        );

    }

    return (

        error?.message ||

        "Unable to prepare the selected PDF."

    );

}


/* ==============================================
   DEFAULT EXPORT
============================================== */

const preparationApi = Object.freeze({

    preparePdf,

    preparePdfForChat,

    preparePdfForQuiz,

    preparePdfForBoth,

    cancelPdfPreparation,

    isPreparationCancelled,

    getPreparationErrorMessage

});


export default preparationApi;