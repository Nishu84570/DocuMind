
import {
  BrowserRouter,
  Routes,
  Route,
  Navigate,
  Outlet,
} from "react-router-dom";

import {
  ScanText,
  RefreshCw,
  WifiOff,
  LogOut,
} from "lucide-react";

import { Toaster } from "react-hot-toast";

import {
  AuthProvider,
  useAuth,
} from "./context/AuthContext";

import Layout from "./components/Layout";

import AuthPage from "./pages/AuthPage";
import Dashboard from "./pages/Dashboard";
import DocumentTool from "./pages/DocumentTool";
import ImageToPdf from "./pages/ImageToPdf";
import History from "./pages/History";

/* ==========================================
   APPLICATION LOADING SCREEN
   ========================================== */

function AppLoading() {
  return (
    <div
      className="dm-system-screen"
      role="status"
      aria-live="polite"
    >
      <div className="dm-system-card">
        <div className="dm-loading-logo">
          <ScanText size={34} strokeWidth={1.6} />
        </div>

        <h1>
          documind<span>.</span>
        </h1>

        <p>Preparing your workspace...</p>

        <div className="dm-loading-track">
          <span />
        </div>
      </div>
    </div>
  );
}

/* ==========================================
   CONNECTION ERROR SCREEN
   ========================================== */

function ConnectionError() {
  const {
    sessionError,
    restoreSession,
    logout,
  } = useAuth();

  return (
    <div className="dm-system-screen">
      <div
        className="dm-system-card"
        role="alert"
      >
        <div className="dm-error-logo">
          <WifiOff size={32} />
        </div>

        <h2>Connection interrupted</h2>

        <p>
          {sessionError ||
            "Unable to connect to your workspace."}
        </p>

        <div className="dm-system-actions">
          <button
            type="button"
            className="dm-primary-button"
            onClick={() => restoreSession()}
          >
            <RefreshCw size={17} />
            Try again
          </button>

          <button
            type="button"
            className="dm-secondary-button"
            onClick={() => logout()}
          >
            <LogOut size={17} />
            Sign out
          </button>
        </div>
      </div>
    </div>
  );
}

/* ==========================================
   PROTECTED ROUTE
   ========================================== */

function ProtectedRoute() {
  const {
    isAuthenticated,
    loading,
    sessionError,
  } = useAuth();

  if (loading) {
    return <AppLoading />;
  }

  if (sessionError) {
    return <ConnectionError />;
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace />;
  }

  return <Outlet />;
}

/* ==========================================
   PUBLIC ROUTE
   ========================================== */

function PublicRoute() {
  const {
    isAuthenticated,
    loading,
    sessionError,
  } = useAuth();

  if (loading) {
    return <AppLoading />;
  }

  if (sessionError) {
    return <ConnectionError />;
  }

  if (isAuthenticated) {
    return <Navigate to="/dashboard" replace />;
  }

  return <Outlet />;
}

/* ==========================================
   APPLICATION ROUTES
   ========================================== */

function AppRoutes() {
  return (
    <Routes>
      <Route
        path="/"
        element={
          <Navigate to="/dashboard" replace />
        }
      />

      {/* PUBLIC AUTHENTICATION */}

      <Route element={<PublicRoute />}>
        <Route
          path="/login"
          element={<AuthPage />}
        />

        <Route
          path="/register"
          element={<AuthPage register />}
        />
      </Route>

      {/* AUTHENTICATED WORKSPACE */}

      <Route element={<ProtectedRoute />}>
        <Route element={<Layout />}>

          <Route
            path="/dashboard"
            element={<Dashboard />}
          />

          <Route
            path="/analyze"
            element={
              <DocumentTool
                key="analyze"
                mode="analyze"
              />
            }
          />

          <Route
            path="/convert"
            element={<ImageToPdf />}
          />

          <Route
            path="/history"
            element={<History />}
          />

          {/* COMPATIBILITY ROUTES */}

          <Route
            path="/workspace"
            element={
              <Navigate to="/dashboard" replace />
            }
          />

          <Route
            path="/overview"
            element={
              <Navigate to="/dashboard" replace />
            }
          />

          <Route
            path="/library"
            element={
              <Navigate to="/history" replace />
            }
          />

          <Route
            path="/ai-studio"
            element={
              <Navigate to="/analyze" replace />
            }
          />

          <Route
            path="/image-to-pdf"
            element={
              <Navigate to="/convert" replace />
            }
          />

          <Route
            path="/convert-analyze"
            element={
              <Navigate to="/convert" replace />
            }
          />

          <Route
            path="/convert-and-analyze"
            element={
              <Navigate to="/convert" replace />
            }
          />

        </Route>
      </Route>

      {/* UNKNOWN ROUTE */}

      <Route
        path="*"
        element={
          <Navigate to="/dashboard" replace />
        }
      />
    </Routes>
  );
}

/* ==========================================
   TOAST NOTIFICATIONS
   ========================================== */

const toastOptions = {
  duration: 4000,

  style: {
    background: "var(--dm-surface)",
    color: "var(--dm-text)",
    border: "1px solid var(--dm-border)",
    borderRadius: "14px",
    padding: "14px 18px",
    fontSize: "13px",
    fontWeight: 500,
    boxShadow: "var(--dm-shadow)",
    maxWidth: "420px",
  },

  success: {
    duration: 3500,

    iconTheme: {
      primary: "#10b981",
      secondary: "#ffffff",
    },
  },

  error: {
    duration: 6000,

    iconTheme: {
      primary: "#ef4444",
      secondary: "#ffffff",
    },
  },

  loading: {
    iconTheme: {
      primary: "#3b82f6",
      secondary: "#94a3b8",
    },
  },
};

/* ==========================================
   MAIN APPLICATION
   ========================================== */

export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>

        <AppRoutes />

        <Toaster
          position="bottom-right"
          gutter={10}
          toastOptions={toastOptions}
        />

      </AuthProvider>
    </BrowserRouter>
  );
}
