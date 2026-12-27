import {
  useEffect,
  useRef,
  useState,
} from "react";

import {
  Link,
  NavLink,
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
  LayoutDashboard,
  Sparkles,
  MessageCircle,
  Images,
  LibraryBig,
  Menu,
  X,
} from "lucide-react";

import { useAuth } from "../context/AuthContext";

import "../styles/layout.css";
import "../styles/dashboard.css";
import "../styles/navbar-premium.css";

const navigation = [
  {
    to: "/dashboard",
    label: "Overview",
    icon: LayoutDashboard,
  },
  {
    to: "/analyze",
    label: "AI Studio",
    icon: Sparkles,
  },
  {
    to: "/ai-support",
    label: "AI Support",
    icon: MessageCircle,
  },
  {
    to: "/convert",
    label: "Convert",
    icon: Images,
  },
  {
    to: "/history",
    label: "Library",
    icon: LibraryBig,
  },
];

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
  const headerRef = useRef(null);
  const navRef = useRef(null);
  const menuButtonRef = useRef(null);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);

  const [profileOpen, setProfileOpen] =
    useState(false);

  const [theme, setTheme] = useState(() =>

    localStorage.getItem("documind_theme") === "dark"

      ? "dark"

      : "light"
  );

  const fullName =
    user?.fullName || user?.name || "User";

  useEffect(() => {

    document.documentElement.dataset.theme =
      theme;

    document.documentElement.style.colorScheme =
      theme;

    localStorage.setItem(
      "documind_theme",
      theme
    );

  }, [theme]);

  useEffect(
    () => { setProfileOpen(false); setMobileNavOpen(false); },
    [location.pathname]
  );

  useEffect(() => {

    function handleOutside(event) {

      if (headerRef.current && !headerRef.current.contains(event.target)) {
        setMobileNavOpen(false);
      }

      if (
        profileRef.current &&
        !profileRef.current.contains(event.target)
      ) {
        setProfileOpen(false);
      }
    }

    function handleEscape(event) {

      if (event.key === "Escape") {
        if (navRef.current?.contains(document.activeElement)
            && menuButtonRef.current?.offsetParent) {
          menuButtonRef.current.focus();
        }
        setMobileNavOpen(false);
        setProfileOpen(false);
      }
    }

    document.addEventListener(
      "pointerdown",
      handleOutside
    );

    document.addEventListener(
      "keydown",
      handleEscape
    );

    return () => {

      document.removeEventListener(
        "pointerdown",
        handleOutside
      );

      document.removeEventListener(
        "keydown",
        handleEscape
      );
    };

  }, []);

  async function handleLogout() {

    await logout();

    navigate("/login", { replace: true });
  }

  return (
    <div className="dm-shell">

      <header className="dm-header" ref={headerRef}>

        <div className="dm-navbar dm-navbar-premium">

          {/* BRAND */}

          <Link
            to="/dashboard"
            className="dm-brand"
            aria-label="DocuMind overview"
          >

            <div className="dm-brand-icon">

              <BrainCircuit
                size={27}
                strokeWidth={1.8}
              />

            </div>

            <span className="dm-brand-name">
              documind<span>.</span>
            </span>

          </Link>

          {/* NAVIGATION */}

          <nav
            className={`dm-work-nav ${mobileNavOpen ? "dm-nav-open" : ""}`}
            id="dm-workspace-nav"
            ref={navRef}
            aria-label="Workspace navigation"
          >

            {navigation.map(
              ({ to, label, icon: Icon }) => (

                <NavLink
                  key={to}
                  to={to} onClick={() => setMobileNavOpen(false)}
                  end

                  className={({ isActive }) =>
                    `dm-work-nav-link ${
                      isActive ? "active" : ""
                    }`
                  }
                >

                  <Icon
                    size={17}
                    strokeWidth={1.8}
                  />

                  <span>{label}</span>

                </NavLink>

              )
            )}

          </nav>

          {/* HEADER ACTIONS */}

          <div className="dm-header-actions">
            <button
              type="button"
              className="dm-menu-button"
              ref={menuButtonRef}
              aria-label={mobileNavOpen ? "Close navigation" : "Open navigation"}
              aria-expanded={mobileNavOpen}
              aria-controls="dm-workspace-nav"
              onClick={() => {
                setMobileNavOpen(open => !open);
                setProfileOpen(false);
              }}
            >
              {mobileNavOpen ? <X size={22} /> : <Menu size={22} />}
            </button>

            <button
              type="button"
              className="dm-theme-button"

              onClick={() =>
                setTheme((previous) =>

                  previous === "dark"

                    ? "light"

                    : "dark"
                )
              }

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

              {theme === "dark"

                ? <Sun size={21} />

                : <Moon size={21} />}

            </button>

            <span className="dm-header-divider" />

            {/* ACCOUNT DROPDOWN */}

            <div
              className="dm-profile-wrapper"
              ref={profileRef}
            >

              <button
                type="button"
                className="dm-profile-button"

                onClick={() =>
                  { setMobileNavOpen(false); setProfileOpen((open) => !open); }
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

        <span>
          Intelligent document workspace
        </span>

      </footer>

    </div>
  );
}