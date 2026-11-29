const DB_NAME = "documind_workspace";
const DB_VERSION = 1;
const STORE_NAME = "ai_workspaces";

let databasePromise = null;

/* ==========================================
   DATABASE CONNECTION
========================================== */

function openDatabase() {
  if (databasePromise) {
    return databasePromise;
  }

  databasePromise = new Promise((resolve, reject) => {
    if (!window.indexedDB) {
      reject(new Error("IndexedDB is unavailable."));
      return;
    }

    const request = indexedDB.open(
      DB_NAME,
      DB_VERSION
    );

    request.onupgradeneeded = () => {
      const database = request.result;

      if (
        !database.objectStoreNames.contains(
          STORE_NAME
        )
      ) {
        database.createObjectStore(STORE_NAME, {
          keyPath: "owner",
        });
      }
    };

    request.onsuccess = () => {
      const database = request.result;

      database.onversionchange = () => {
        database.close();
        databasePromise = null;
      };

      resolve(database);
    };

    request.onerror = () => {
      reject(
        request.error ||
          new Error("Unable to open workspace storage.")
      );
    };
  }).catch((error) => {
    databasePromise = null;
    throw error;
  });

  return databasePromise;
}

/* ==========================================
   USER ISOLATION
========================================== */

function normalizeOwner(email) {
  const owner = String(email || "")
    .trim()
    .toLowerCase();

  if (!owner) {
    throw new Error(
      "Authenticated workspace owner is required."
    );
  }

  return owner;
}

/* ==========================================
   DATABASE TRANSACTION
========================================== */

async function executeTransaction(
  mode,
  operation
) {
  const database = await openDatabase();

  return new Promise((resolve, reject) => {
    const transaction = database.transaction(
      STORE_NAME,
      mode
    );

    const store = transaction.objectStore(
      STORE_NAME
    );

    let result;

    transaction.oncomplete = () => {
      resolve(result);
    };

    transaction.onerror = () => {
      reject(
        transaction.error ||
          new Error("Workspace transaction failed.")
      );
    };

    transaction.onabort = () => {
      reject(
        transaction.error ||
          new Error("Workspace transaction aborted.")
      );
    };

    try {
      const request = operation(store);

      request.onsuccess = () => {
        result = request.result;
      };
    } catch (error) {
      transaction.abort();
      reject(error);
    }
  });
}

/* ==========================================
   VALIDATE DOCUMENT METADATA
========================================== */

function normalizeDocument(document) {
  if (!document) {
    return null;
  }

  if (
    !/^[a-f0-9]{64}$/.test(
      String(document.documentId || "")
    )
  ) {
    return null;
  }

  const totalPages = Number(
    document.totalPages
  );

  if (
    !Number.isSafeInteger(totalPages) ||
    totalPages < 1
  ) {
    return null;
  }

  return {
    documentId: document.documentId,

    fileName:
      document.fileName || "Document.pdf",

    fileSizeBytes: Math.max(
      0,
      Number(document.fileSizeBytes) || 0
    ),

    totalPages,

    totalChunks: Math.max(
      0,
      Number(document.totalChunks) || 0
    ),

    status: "READY",
  };
}

/* ==========================================
   NORMALIZE CHAT MESSAGES
========================================== */

function normalizeMessages(messages) {
  if (!Array.isArray(messages)) {
    return [];
  }

  return messages
    .filter(
      (message) =>
        message &&
        typeof message.id === "string" &&
        typeof message.content === "string" &&
        (
          message.role === "user" ||
          message.role === "assistant"
        )
    )
    .map((message) => ({
      id: message.id,

      role: message.role,

      content: message.content,

      question:
        typeof message.question === "string"
          ? message.question
          : "",

      sources: Array.isArray(message.sources)
        ? message.sources
        : [],

      metadata: message.metadata || null,

      result: message.result || null,

      // Never restore a request as actively running.
      streaming: false,

      stopped: Boolean(message.stopped),

      incomplete: Boolean(
        message.incomplete || message.streaming
      ),
    }));
}

/* ==========================================
   NORMALIZE WORKSPACE
========================================== */

function normalizeWorkspace(workspace) {
  const prepared = normalizeDocument(
    workspace?.prepared
  );

  if (!prepared) {
    return null;
  }

  return {
    prepared,

    messages: normalizeMessages(
      workspace.messages
    ),

    input: String(
      workspace.input || ""
    ).slice(0, 4000),

    page: Math.max(
      1,
      Math.min(
        Math.floor(Number(workspace.page) || 1),
        prepared.totalPages
      )
    ),

    previewHidden: Boolean(
      workspace.previewHidden
    ),

    updatedAt: Date.now(),
  };
}

/* ==========================================
   SAVE WORKSPACE
========================================== */

export async function saveWorkspace(
  email,
  workspace
) {
  const owner = normalizeOwner(email);

  const normalized =
    normalizeWorkspace(workspace);

  if (!normalized) {
    throw new Error(
      "Invalid workspace document."
    );
  }

  await executeTransaction(
    "readwrite",
    (store) =>
      store.put({
        owner,
        version: 1,
        ...normalized,
      })
  );

  return normalized;
}

/* ==========================================
   RESTORE WORKSPACE
========================================== */

export async function loadWorkspace(email) {
  const owner = normalizeOwner(email);

  const stored = await executeTransaction(
    "readonly",
    (store) => store.get(owner)
  );

  if (!stored || stored.version !== 1) {
    return null;
  }

  return normalizeWorkspace(stored);
}

/* ==========================================
   DELETE WORKSPACE
========================================== */

export async function deleteWorkspace(email) {
  const owner = normalizeOwner(email);

  await executeTransaction(
    "readwrite",
    (store) => store.delete(owner)
  );
}