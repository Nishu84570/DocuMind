
import {
  createContext,
  useContext,
  useState,
  useEffect,
  useCallback,
  useMemo,
} from "react";

import { authApi } from "../api/api";

const AuthContext = createContext(null);

const TOKEN_KEY = "documind_token";
const USER_KEY = "documind_user";

/* ==========================================
   SESSION HELPERS
   ========================================== */

function getStoredUser() {
  try {
    const storedUser =
      sessionStorage.getItem(USER_KEY);

    return storedUser
      ? JSON.parse(storedUser)
      : null;
  } catch {
    return null;
  }
}

function getStoredToken() {
  return sessionStorage.getItem(TOKEN_KEY);
}

function clearAuthStorage() {
  sessionStorage.removeItem(TOKEN_KEY);
  sessionStorage.removeItem(USER_KEY);
}

function normalizeResponse(response) {
  return response?.data ?? response;
}

/* ==========================================
   AUTH PROVIDER
   ========================================== */

export function AuthProvider({ children }) {
  const [user, setUser] = useState(
    () => getStoredUser()
  );

  const [token, setToken] = useState(
    () => getStoredToken()
  );

  const [loading, setLoading] = useState(true);

  const [sessionError, setSessionError] =
    useState("");

  /* ==========================================
     SAVE AUTHENTICATION
     ========================================== */

  const saveAuthentication = useCallback(
    (response) => {
      const data = normalizeResponse(response);

      if (!data?.token) {
        throw new Error(
          "Authentication token was not returned by the backend."
        );
      }

      const authenticatedUser = {
        id: data.userId,
        userId: data.userId,
        fullName: data.fullName,
        name: data.fullName,
        email: data.email,
        role: data.role || "USER",
      };

      sessionStorage.setItem(
        TOKEN_KEY,
        data.token
      );

      sessionStorage.setItem(
        USER_KEY,
        JSON.stringify(authenticatedUser)
      );

      setToken(data.token);
      setUser(authenticatedUser);
      setSessionError("");
      setLoading(false);

      return authenticatedUser;
    },
    []
  );

  /* ==========================================
     LOGIN
     Supports object and positional arguments
     ========================================== */

  const login = useCallback(
    async (credentials, password) => {
      const payload =
        typeof credentials === "string"
          ? {
              email: credentials,
              password,
            }
          : credentials;

      if (!payload?.email || !payload?.password) {
        throw new Error(
          "Email and password are required."
        );
      }

      const response = await authApi.login({
        email: payload.email.trim().toLowerCase(),
        password: payload.password,
      });

      return saveAuthentication(response);
    },
    [saveAuthentication]
  );

  /* ==========================================
     REGISTER
     ========================================== */

  const register = useCallback(
    async (details, email, password) => {
      const payload =
        typeof details === "string"
          ? {
              fullName: details,
              email,
              password,
            }
          : details;

      const fullName =
        payload?.fullName || payload?.name;

      if (
        !fullName ||
        !payload?.email ||
        !payload?.password
      ) {
        throw new Error(
          "Full name, email and password are required."
        );
      }

      const response = await authApi.register({
        fullName: fullName.trim(),
        email: payload.email.trim().toLowerCase(),
        password: payload.password,
      });

      return saveAuthentication(response);
    },
    [saveAuthentication]
  );

  /* ==========================================
     LOGOUT
     ========================================== */

  const logout = useCallback(() => {
    clearAuthStorage();

    setUser(null);
    setToken(null);
    setSessionError("");
    setLoading(false);
  }, []);

  /* ==========================================
     RESTORE SESSION
     ========================================== */

  const restoreSession = useCallback(async () => {
    const storedToken = getStoredToken();

    setLoading(true);
    setSessionError("");

    if (!storedToken) {
      logout();
      return;
    }

    try {
      const response = await authApi.me();
      const profile = normalizeResponse(response);

      if (getStoredToken() !== storedToken) {
        return;
      }

      if (profile?.authenticated !== true) {
        logout();
        return;
      }

      const storedUser = getStoredUser();

      const restoredUser = {
        ...storedUser,
        email: profile.email || storedUser?.email,
        fullName:
          storedUser?.fullName ||
          profile.fullName ||
          profile.email?.split("@")[0] ||
          "User",
        role: storedUser?.role || "USER",
      };

      restoredUser.name = restoredUser.fullName;

      sessionStorage.setItem(
        USER_KEY,
        JSON.stringify(restoredUser)
      );

      setToken(storedToken);
      setUser(restoredUser);
    } catch (error) {
      if (getStoredToken() !== storedToken) {
        return;
      }

      if (
        error.status === 401 ||
        error.status === 403
      ) {
        logout();
      } else {
        setSessionError(
          error.message ||
            "Unable to verify your session."
        );
      }
    } finally {
      if (getStoredToken() === storedToken) {
        setLoading(false);
      }
    }
  }, [logout]);

  /* ==========================================
     INITIAL SESSION CHECK
     ========================================== */

  useEffect(() => {
    restoreSession();
  }, [restoreSession]);

  /* ==========================================
     UNAUTHORIZED EVENT
     ========================================== */

  useEffect(() => {
    window.addEventListener(
      "documind:unauthorized",
      logout
    );

    return () => {
      window.removeEventListener(
        "documind:unauthorized",
        logout
      );
    };
  }, [logout]);

  /* ==========================================
     CONTEXT VALUE
     ========================================== */

  const value = useMemo(
    () => ({
      user,
      token,
      loading,
      sessionError,

      isAuthenticated: Boolean(
        user && token && !sessionError
      ),

      authenticated: Boolean(
        user && token && !sessionError
      ),

      login,
      register,
      logout,

      // Compatibility aliases
      loginUser: login,
      registerUser: register,
      signIn: login,
      signUp: register,
      signOut: logout,

      currentUser: user,

      restoreSession,
    }),
    [
      user,
      token,
      loading,
      sessionError,
      login,
      register,
      logout,
      restoreSession,
    ]
  );

  return (
    <AuthContext.Provider value={value}>
      {children}
    </AuthContext.Provider>
  );
}

/* ==========================================
   CUSTOM AUTH HOOK
   ========================================== */

export function useAuth() {
  const context = useContext(AuthContext);

  if (!context) {
    throw new Error(
      "useAuth must be used inside AuthProvider."
    );
  }

  return context;
}

export { AuthContext };

export default AuthProvider;
