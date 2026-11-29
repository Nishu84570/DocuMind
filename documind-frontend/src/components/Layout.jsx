import { useEffect, useRef, useState } from "react";

import {
  Link,
  Outlet,
  useLocation,
  useNavigate,
} from "react-router-dom";

import {
  BrainCircuit,
  Sun,
  Moon,
  ChevronDown,
  Mail,
  ShieldCheck,
  LogOut,
} from "lucide-react";

import { useAuth } from "../context/AuthContext";

import "../styles/layout.css";

function getInitials(name) {
  return String(name || "User")
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((word) => word.charAt(0).toUpperCase())
    .join("");
}

export default function Layout() {
  const { user, logout } = useAuth();

  const navigate = useNavigate();
  const location = useLocation();

  const profileRef = useRef(null);

  const [profileOpen, setProfileOpen] = useState(false);

  const [theme, setTheme] = useState(() => {
    return localStorage.getItem("documind_theme") === "dark"
      ? "dark"
      : "light";
  });

  const fullName =
    user?.fullName || user?.name || "User";

  useEffect(() => {
    document.documentElement.dataset.theme = theme;

    document.documentElement.style.colorScheme = theme;

    localStorage.setItem("documind_theme", theme);
  }, [theme]);

  useEffect(() => {
    setProfileOpen(false);
  }, [location.pathname]);

  useEffect(() => {
    function handleOutside(event) {
      if (
        profileRef.current &&
        !profileRef.current.contains(event.target)
      ) {
        setProfileOpen(false);
      }
    }

    function handleEscape(event) {
      if (event.key === "Escape") {
        setProfileOpen(false);
      }
    }

    document.addEventListener("pointerdown", handleOutside);
    document.addEventListener("keydown", handleEscape);

    return () => {
      document.removeEventListener("pointerdown", handleOutside);
      document.removeEventListener("keydown", handleEscape);
    };
  }, []);

  function toggleTheme() {
    setTheme((previous) =>
      previous === "dark" ? "light" : "dark"
    );
  }

  async function handleLogout() {
    await logout();

    navigate("/login", { replace: true });
  }

  return (
    <div className="dm-shell">

      <header className="dm-header">

        <div className="dm-navbar">

          {/* BRAND — RETURN TO OVERVIEW */}

          <Link
            to="/dashboard"
            className="dm-brand"
            aria-label="DocuMind overview"
          >
            <div className="dm-brand-icon">
              <BrainCircuit size={27} strokeWidth={1.8} />
            </div>

            <span className="dm-brand-name">
              documind<span>.</span>
            </span>
          </Link>

          {/* HEADER ACTIONS */}

          <div className="dm-header-actions">

            <button
              type="button"
              className="dm-theme-button"
              onClick={toggleTheme}
              aria-label={
                theme === "dark"
                  ? "Switch to light mode"
                  : "Switch to dark mode"
              }
              title={
                theme === "dark"
                  ? "Light mode"
                  : "Dark mode"
              }
            >
              {theme === "dark" ? (
                <Sun size={22} />
              ) : (
                <Moon size={22} />
              )}
            </button>

            <span className="dm-header-divider" />

            {/* PROFILE */}

            <div
              className="dm-profile-wrapper"
              ref={profileRef}
            >
              <button
                type="button"
                className="dm-profile-button"
                onClick={() =>
                  setProfileOpen((previous) => !previous)
                }
                aria-expanded={profileOpen}
                aria-label="Account options"
              >
                <div className="dm-avatar">
                  {getInitials(fullName)}
                </div>

                <ChevronDown
                  size={17}
                  className={`dm-chevron ${
                    profileOpen ? "rotated" : ""
                  }`}
                />
              </button>

              {profileOpen && (
                <div className="dm-dropdown dm-profile-dropdown">

                  <div className="dm-profile-info">

                    <div className="dm-avatar-large">
                      {getInitials(fullName)}
                    </div>

                    <div>
                      <strong>{fullName}</strong>

                      <span>DocuMind account</span>
                    </div>

                  </div>

                  <div className="dm-profile-email">
                    <Mail size={17} />

                    <span>
                      {user?.email || "Email unavailable"}
                    </span>
                  </div>

                  <div className="dm-profile-role">
                    <ShieldCheck size={17} />

                    <span>{user?.role || "USER"}</span>
                  </div>

                  <button
                    type="button"
                    className="dm-logout-button"
                    onClick={handleLogout}
                  >
                    <LogOut size={18} />

                    Sign out
                  </button>

                </div>
              )}

            </div>

          </div>

        </div>

      </header>

      <main className="dm-main">
        <Outlet />
      </main>

      <footer className="dm-footer">
        <span>
          © {new Date().getFullYear()} DocuMind
        </span>

        <span>Intelligent document workspace</span>
      </footer>

    </div>
  );
}