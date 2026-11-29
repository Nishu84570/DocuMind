import { useCallback, useEffect, useRef, useState } from "react";

import { getToken } from "../api/api";

import {
  preparePdf,
  PREPARATION_STATUS,
  PREPARATION_PURPOSE,
  isPreparationCancelled,
  getPreparationErrorMessage,
} from "../api/preparationApi";

const STATUS = PREPARATION_STATUS;

const READY_MAX_AGE_MS = 5 * 60 * 1000;

function initialState() {
  return {
    status: STATUS.IDLE,
    result: null,
    error: "",
    elapsedMs: 0,
  };
}

function abortError() {
  return new DOMException(
    "PDF preparation cancelled.",
    "AbortError"
  );
}

function waitWithSignal(promise, signal) {
  if (!signal) {
    return promise;
  }

  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(abortError());
      return;
    }

    function cleanup() {
      signal.removeEventListener("abort", onAbort);
    }

    function onAbort() {
      cleanup();
      reject(abortError());
    }

    signal.addEventListener("abort", onAbort, {
      once: true,
    });

    promise.then(
      (result) => {
        cleanup();
        resolve(result);
      },
      (error) => {
        cleanup();
        reject(error);
      }
    );
  });
}

export default function usePdfPreparation({
  file,
  purpose = PREPARATION_PURPOSE.CHAT,
  pageRange = "",
}) {
  const [state, setState] = useState(initialState);

  const mountedRef = useRef(false);
  const versionRef = useRef(0);
  const activeRef = useRef(null);
  const readyRef = useRef(null);

  const normalizedRange = String(
    pageRange || ""
  ).trim();

  const reset = useCallback(() => {
    versionRef.current += 1;

    const active = activeRef.current;

    activeRef.current = null;
    readyRef.current = null;

    active?.controller.abort();

    if (mountedRef.current) {
      setState(initialState());
    }
  }, []);

  useEffect(() => {
    mountedRef.current = true;

    return () => {
      mountedRef.current = false;
      reset();
    };
  }, [reset]);

  useEffect(() => {
    reset();

    return reset;
  }, [file, purpose, normalizedRange, reset]);

  useEffect(() => {
    if (state.status !== STATUS.PREPARING) {
      return;
    }

    const timer = setInterval(() => {
      const active = activeRef.current;

      if (!active || !mountedRef.current) {
        return;
      }

      setState((previous) => {
        if (previous.status !== STATUS.PREPARING) {
          return previous;
        }

        return {
          ...previous,
          elapsedMs: Math.round(
            performance.now() - active.startedAt
          ),
        };
      });
    }, 250);

    return () => clearInterval(timer);
  }, [state.status]);

  const start = useCallback(
    ({ force = false } = {}) => {
      if (!file) {
        return Promise.reject(
          new Error("Select a PDF file first.")
        );
      }

      const token = getToken();

      if (!token) {
        return Promise.reject(
          new Error("Please log in again.")
        );
      }

      const matches = (entry) =>
        entry &&
        entry.file === file &&
        entry.purpose === purpose &&
        entry.pageRange === normalizedRange &&
        entry.token === token;

      const active = activeRef.current;

      if (
        matches(active) &&
        !active.controller.signal.aborted
      ) {
        return active.promise;
      }

      const ready = readyRef.current;

      if (
        !force &&
        matches(ready) &&
        Date.now() - ready.result.preparedAt <
          READY_MAX_AGE_MS
      ) {
        return Promise.resolve(ready.result);
      }

      const version = ++versionRef.current;

      activeRef.current = null;
      readyRef.current = null;

      active?.controller.abort();

      const controller = new AbortController();

      const entry = {
        file,
        purpose,
        pageRange: normalizedRange,
        token,
        controller,
        startedAt: performance.now(),
        promise: null,
      };

      activeRef.current = entry;

      if (mountedRef.current) {
        setState({
          status: STATUS.PREPARING,
          result: null,
          error: "",
          elapsedMs: 0,
        });
      }

      const isCurrent = () =>
        mountedRef.current &&
        versionRef.current === version &&
        activeRef.current === entry;

      entry.promise = preparePdf(file, {
        purpose,
        pageRange: normalizedRange,
        signal: controller.signal,
      })
        .then((result) => {
          if (
            controller.signal.aborted ||
            !isCurrent() ||
            getToken() !== token
          ) {
            throw abortError();
          }

          readyRef.current = {
            file,
            purpose,
            pageRange: normalizedRange,
            token,
            result,
          };

          setState({
            status: STATUS.READY,
            result,
            error: "",
            elapsedMs: Math.round(
              performance.now() - entry.startedAt
            ),
          });

          return result;
        })
        .catch((error) => {
          if (isCurrent()) {
            const cancelled =
              controller.signal.aborted ||
              isPreparationCancelled(error);

            setState({
              status: cancelled
                ? STATUS.CANCELLED
                : STATUS.ERROR,

              result: null,

              error: cancelled
                ? ""
                : getPreparationErrorMessage(error),

              elapsedMs: Math.round(
                performance.now() - entry.startedAt
              ),
            });
          }

          throw error;
        })
        .finally(() => {
          if (activeRef.current === entry) {
            activeRef.current = null;
          }
        });

      return entry.promise;
    },
    [file, purpose, normalizedRange]
  );

  const cancel = useCallback(() => {
    const active = activeRef.current;

    if (!active) {
      return;
    }

    versionRef.current += 1;

    activeRef.current = null;
    readyRef.current = null;

    active.controller.abort();

    if (mountedRef.current) {
      setState({
        status: STATUS.CANCELLED,
        result: null,
        error: "",
        elapsedMs: Math.round(
          performance.now() - active.startedAt
        ),
      });
    }
  }, []);

  const ensureReady = useCallback(
    async ({ signal } = {}) => {
      if (signal?.aborted) {
        throw abortError();
      }

      const result = await waitWithSignal(
        start(),
        signal
      );

      if (signal?.aborted) {
        throw abortError();
      }

      return result;
    },
    [start]
  );

  const retry = useCallback(
    () => start({ force: true }),
    [start]
  );

  return {
    ...state,

    isIdle: state.status === STATUS.IDLE,

    isPreparing:
      state.status === STATUS.PREPARING,

    isReady:
      state.status === STATUS.READY,

    isError:
      state.status === STATUS.ERROR,

    isCancelled:
      state.status === STATUS.CANCELLED,

    start,
    retry,
    cancel,
    reset,
    ensureReady,
  };
}