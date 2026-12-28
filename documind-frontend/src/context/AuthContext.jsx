import {
  createContext,
  useContext,
  useState,
  useEffect,
  useCallback,
  useMemo,
  useRef
} from "react";

import toast from "react-hot-toast";

import {
  authApi,
  USER_KEY,
  REMEMBER_KEY,
  getToken,
  getFreshToken,
  storeAuthentication,
  clearSession,
  getRememberedSession,
  rememberSession,
  forgetRememberedSession
} from "../api/api";

const AuthContext = createContext(null);

function getStoredUser() {
  try {
    return JSON.parse(sessionStorage.getItem(USER_KEY) || "null");
  } catch {
    return null;
  }
}

export function AuthProvider({ children }) {

  const [user, setUser] = useState(getStoredUser);
  const [token, setToken] = useState(getToken);
  const [loading, setLoading] = useState(true);
  const [sessionError, setSessionError] = useState("");

  const revision = useRef(0);

  const acceptAuthentication = useCallback(response => {

    const authenticatedUser = storeAuthentication(response);

    setUser(authenticatedUser);
    setToken(getToken());
    setSessionError("");
    setLoading(false);

    return authenticatedUser;
  }, []);

  const resetLocal = useCallback(() => {

    clearSession();

    setUser(null);
    setToken(null);
    setSessionError("");
    setLoading(false);

  }, []);

  const login = useCallback(async (credentials, password) => {

    const payload = typeof credentials === "string"
      ? { email: credentials, password }
      : credentials;

    if (!payload?.email || !payload?.password) {
      throw new Error("Email and password are required.");
    }

    const response = await authApi.login({
      email: payload.email.trim().toLowerCase(),
      password: payload.password
    });

    revision.current += 1;

    const authenticatedUser = acceptAuthentication(response);

    rememberSession();

    return authenticatedUser;

  }, [acceptAuthentication]);

  const register = useCallback(async (details, email, password) => {

    const payload = typeof details === "string"
      ? { fullName: details, email, password }
      : details;

    const fullName = payload?.fullName || payload?.name;

    if (!fullName || !payload?.email || !payload?.password) {
      throw new Error("Full name, email and password are required.");
    }

    const response = await authApi.register({
      fullName: fullName.trim(),
      email: payload.email.trim().toLowerCase(),
      password: payload.password
    });

    revision.current += 1;

    const authenticatedUser = acceptAuthentication(response);

    rememberSession();

    return authenticatedUser;

  }, [acceptAuthentication]);

  const restoreSession = useCallback(async () => {

    const current = ++revision.current;
    const marker = getRememberedSession();
    const storedToken = getToken();

    setLoading(true);
    setSessionError("");

    if (!marker && !storedToken) {
      resetLocal();
      return;
    }

    try {
      if (marker) {

        const response = await authApi.refresh();

        if (
          current !== revision.current ||
          getRememberedSession() !== marker
        ) return;

        acceptAuthentication(response);

      } else {

        // Compatibility with sessions created before the upgrade.
        const response = await authApi.me();
        const profile = response?.data ?? response;

        if (current !== revision.current) return;

        if (profile?.authenticated !== true) {
          resetLocal();
          return;
        }

        const saved = getStoredUser();

        const restored = {
          ...saved,
          email: profile.email || saved?.email,
          fullName: saved?.fullName || profile.email?.split("@")[0] || "User",
          role: saved?.role || "USER"
        };

        restored.name = restored.fullName;

        sessionStorage.setItem(USER_KEY, JSON.stringify(restored));

        setUser(restored);
        setToken(getToken());
      }

    } catch (error) {

      if (current !== revision.current) return;

      if ([401, 403].includes(error?.status)) {
        forgetRememberedSession(marker);
        resetLocal();
      } else {
        // Temporary backend errors must not destroy remembered sessions.
        setSessionError(
          error.message || "Unable to connect to your workspace."
        );
      }

    } finally {

      if (current === revision.current) setLoading(false);
    }

  }, [acceptAuthentication, resetLocal]);

  const logout = useCallback(async () => {

    const current = ++revision.current;

    forgetRememberedSession();
    clearSession();

    setUser(null);
    setToken(null);
    setSessionError("");
    setLoading(true);

    try {

      await authApi.logout();

    } catch {

      toast.error(
        "Signed out locally. The server could not confirm session revocation."
      );

    } finally {

      if (current === revision.current) setLoading(false);
    }

  }, []);

  useEffect(() => {

    function onRenewed(event) {
      if (getRememberedSession() && event.detail?.token) {
        acceptAuthentication(event.detail);
      }
    }

    function onUnauthorized() {
      if (getRememberedSession()) {
        restoreSession();
      } else {
        revision.current += 1;
        resetLocal();
      }
    }

    function onStorage(event) {

      if (event.key !== REMEMBER_KEY && event.key !== null) return;

      revision.current += 1;

      clearSession();
      setUser(null);
      setToken(null);

      if (getRememberedSession()) {
        restoreSession();
      } else {
        resetLocal();
      }
    }

    function onVisible() {
      if (document.visibilityState === "visible" && getRememberedSession()) {
        getFreshToken().catch(() => {});
      }
    }

    window.addEventListener("documind:session-renewed", onRenewed);
    window.addEventListener("documind:unauthorized", onUnauthorized);
    window.addEventListener("storage", onStorage);
    document.addEventListener("visibilitychange", onVisible);

    restoreSession();

    return () => {

      revision.current += 1;

      window.removeEventListener("documind:session-renewed", onRenewed);
      window.removeEventListener("documind:unauthorized", onUnauthorized);
      window.removeEventListener("storage", onStorage);
      document.removeEventListener("visibilitychange", onVisible);
    };

  }, [acceptAuthentication, restoreSession, resetLocal]);

  const value = useMemo(() => ({

    user,
    token,
    loading,
    sessionError,

    isAuthenticated: Boolean(user && token && !sessionError),
    authenticated: Boolean(user && token && !sessionError),

    login,
    register,
    logout,

    loginUser: login,
    registerUser: register,
    signIn: login,
    signUp: register,
    signOut: logout,

    currentUser: user,
    restoreSession

  }), [
    user, token, loading, sessionError,
    login, register, logout, restoreSession
  ]);

  return (
    <AuthContext.Provider value={value}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const context = useContext(AuthContext);

  if (!context) {
    throw new Error("useAuth must be used inside AuthProvider.");
  }

  return context;
}

export { AuthContext };

export default AuthProvider;