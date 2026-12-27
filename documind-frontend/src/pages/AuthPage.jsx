
import { useEffect, useState } from "react";

import {
  Link,
  useLocation,
  useNavigate,
} from "react-router-dom";

import {
  BrainCircuit,
  FileText,
  Sparkles,
  Layers3,
  LibraryBig,
  ArrowRight,
  ArrowUpRight,
  Mail,
  LockKeyhole,
  UserRound,
  Eye,
  EyeOff,
  ShieldCheck,
  Check,
  X,
  AlertCircle,
  LoaderCircle,
  Sun,
  Moon,
  Fingerprint,
  ScanText,
} from "lucide-react";

import toast from "react-hot-toast";

import { useAuth } from "../context/AuthContext";

import "../styles/auth.css";
import "../styles/auth-premium.css";

/* ==========================================
   INITIAL FORM
   ========================================== */

const INITIAL_FORM = {
  fullName: "",
  email: "",
  password: "",
  confirmPassword: "",
};

/* ==========================================
   PASSWORD STRENGTH
   ========================================== */

function getPasswordStrength(password) {
  const rules = [
    {
      label: "At least 8 characters",
      passed: password.length >= 8,
    },
    {
      label: "Uppercase and lowercase letters",
      passed:
        /[A-Z]/.test(password) &&
        /[a-z]/.test(password),
    },
    {
      label: "At least one number",
      passed: /\d/.test(password),
    },
    {
      label: "At least one special character",
      passed: /[^A-Za-z0-9\s]/.test(password),
    },
  ];

  const score = rules.filter(
    (rule) => rule.passed
  ).length;

  const levels = [
    { label: "Very weak", tone: "weak" },
    { label: "Weak", tone: "weak" },
    { label: "Fair", tone: "fair" },
    { label: "Good", tone: "good" },
    { label: "Strong", tone: "strong" },
  ];

  return {
    score,
    rules,
    ...levels[score],
  };
}

/* ==========================================
   FORM VALIDATION
   ========================================== */

function validateForm(form, isRegister) {
  const errors = {};

  if (isRegister) {
    if (form.fullName.trim().length < 2) {
      errors.fullName =
        "Enter at least 2 characters.";
    } else if (form.fullName.trim().length > 100) {
      errors.fullName =
        "Name cannot exceed 100 characters.";
    }
  }

  if (!form.email.trim()) {
    errors.email = "Email address is required.";
  } else if (
    !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(
      form.email.trim()
    )
  ) {
    errors.email = "Enter a valid email address.";
  }

  if (!form.password) {
    errors.password = "Password is required.";
  } else if (isRegister && form.password.length < 8) {
    errors.password =
      "Use at least 8 characters.";
  } else if (
    isRegister &&
    new TextEncoder().encode(form.password).length > 72
  ) {
    errors.password =
      "Password cannot exceed 72 UTF-8 bytes.";
  }

  if (isRegister) {
    if (!form.confirmPassword) {
      errors.confirmPassword =
        "Confirm your password.";
    } else if (
      form.confirmPassword !== form.password
    ) {
      errors.confirmPassword =
        "Passwords do not match.";
    }
  }

  return errors;
}

/* ==========================================
   FEATURE TILE
   ========================================== */

function FeatureTile({
  icon: Icon,
  title,
  description,
  tone,
  className = "",
}) {
  return (
    <article
      className={`au-feature au-tone-${tone} ${className}`}
    >
      <div className="au-feature-icon">
        <Icon size={23} strokeWidth={1.7} />
      </div>

      <div>
        <h3>{title}</h3>
        <p>{description}</p>
      </div>

      <ArrowUpRight
        size={15}
        className="au-feature-arrow"
        aria-hidden="true"
      />
    </article>
  );
}

/* ==========================================
   REUSABLE FORM FIELD
   ========================================== */

function AuthField({
  id,
  label,
  icon: Icon,
  type = "text",
  value,
  placeholder,
  error,
  autoComplete,
  disabled,
  maxLength,
  onChange,
  onBlur,
  trailing,
}) {
  return (
    <div className="au-field">
      <label htmlFor={id}>
        {label}
      </label>

      <div
        className={`au-input-wrapper ${
          error ? "au-input-invalid" : ""
        }`}
      >
        <Icon
          size={18}
          strokeWidth={1.8}
          className="au-input-icon"
        />

        <input
          id={id}
          name={id}
          type={type}
          value={value}
          placeholder={placeholder}
          autoComplete={autoComplete}
          disabled={disabled}
          maxLength={maxLength}
          aria-invalid={Boolean(error)}
          aria-describedby={
            error ? `${id}-error` : undefined
          }
          onChange={onChange}
          onBlur={onBlur}
          required
        />

        {trailing}
      </div>

      {error && (
        <span
          id={`${id}-error`}
          className="au-field-error"
          role="alert"
        >
          <AlertCircle size={13} />
          {error}
        </span>
      )}
    </div>
  );
}

/* ==========================================
   PASSWORD STRENGTH COMPONENT
   ========================================== */

function PasswordStrength({ password }) {
  if (!password) return null;

  const strength = getPasswordStrength(password);

  return (
    <div
      className={`au-strength au-strength-${strength.tone}`}
    >
      <div className="au-strength-heading">
        <span>Password strength</span>
        <strong>{strength.label}</strong>
      </div>

      <div
        className="au-strength-track"
        role="meter"
        aria-label="Password strength"
        aria-valuemin={0}
        aria-valuemax={4}
        aria-valuenow={strength.score}
        aria-valuetext={strength.label}
      >
        {Array.from({ length: 4 }).map((_, index) => (
          <span
            key={index}
            className={
              index < strength.score ? "active" : ""
            }
          />
        ))}
      </div>

      <div className="au-password-rules">
        {strength.rules.map((rule) => (
          <div
            key={rule.label}
            className={
              rule.passed ? "au-rule-passed" : ""
            }
          >
            {rule.passed ? (
              <Check size={13} />
            ) : (
              <X size={13} />
            )}

            <span>{rule.label}</span>
          </div>
        ))}
      </div>
    </div>
  );
}

/* ==========================================
   THEME INITIALIZATION
   ========================================== */

function getInitialTheme() {
  try {
    return localStorage.getItem("documind_theme") ===
      "dark"
      ? "dark"
      : "light";
  } catch {
    return "light";
  }
}

/* ==========================================
   MAIN AUTHENTICATION PAGE
   ========================================== */

export default function AuthPage({ register = false }) {
  const navigate = useNavigate();
  const location = useLocation();

  const { login, register: registerUser } = useAuth();

  const isRegister =
    register || location.pathname === "/register";

  const [form, setForm] = useState({
    ...INITIAL_FORM,
  });

  const [touched, setTouched] = useState({});
  const [submitted, setSubmitted] = useState(false);

  const [showPassword, setShowPassword] =
    useState(false);

  const [showConfirmPassword, setShowConfirmPassword] =
    useState(false);

  const [loading, setLoading] = useState(false);

  const [serverError, setServerError] =
    useState("");

  const [theme, setTheme] =
    useState(getInitialTheme);

  const errors = validateForm(form, isRegister);

  /* ==========================================
     PAGE RESET ON MODE CHANGE
     ========================================== */

  useEffect(() => {
    setForm({ ...INITIAL_FORM });
    setTouched({});
    setSubmitted(false);
    setServerError("");
    setShowPassword(false);
    setShowConfirmPassword(false);

    document.title = isRegister
      ? "Create account | DocuMind"
      : "Sign in | DocuMind";

    return () => {
      document.title = "DocuMind";
    };
  }, [isRegister]);

  /* ==========================================
     THEME
     ========================================== */

  useEffect(() => {
    document.documentElement.setAttribute(
      "data-theme",
      theme
    );

    try {
      localStorage.setItem(
        "documind_theme",
        theme
      );
    } catch {
      // Theme remains available for this page.
    }
  }, [theme]);

  function toggleTheme() {
    setTheme((previous) =>
      previous === "dark" ? "light" : "dark"
    );
  }

  /* ==========================================
     INPUT HANDLERS
     ========================================== */

  function updateField(field, value) {
    setForm((previous) => ({
      ...previous,
      [field]: value,
    }));

    setServerError("");
  }

  function markTouched(field) {
    setTouched((previous) => ({
      ...previous,
      [field]: true,
    }));
  }

  function getFieldError(field) {
    return submitted || touched[field]
      ? errors[field]
      : undefined;
  }

  /* ==========================================
     AUTHENTICATION SUBMISSION
     ========================================== */

  async function handleSubmit(event) {
    event.preventDefault();

    if (loading) return;

    setSubmitted(true);
    setServerError("");

    if (Object.keys(errors).length > 0) {
      const firstField = Object.keys(errors)[0];

      document.getElementById(firstField)?.focus();

      return;
    }

    setLoading(true);

    try {
      if (isRegister) {
        await registerUser({
          fullName: form.fullName.trim(),
          email: form.email.trim(),
          password: form.password,
        });

        toast.success("Your workspace is ready!");
      } else {
        await login({
          email: form.email.trim(),
          password: form.password,
        });

        toast.success("Welcome back!");
      }

      navigate("/dashboard", {
        replace: true,
      });
    } catch (error) {
      setServerError(
        error.message ||
          "Authentication failed. Please try again."
      );
    } finally {
      setLoading(false);
    }
  }

  /* ==========================================
     AUTH PAGE RENDER
     ========================================== */

  return (
    <div className="au-page">
      {/* TOP NAVIGATION */}

      <header className="au-header">
        <div className="au-brand">
          <div className="au-brand-icon">
            <ScanText
              size={26}
              strokeWidth={1.7}
            />
          </div>

          <div className="au-brand-text">
            <strong>
              documind<span>.</span>
            </strong>

            <small>
              Document intelligence
            </small>
          </div>
        </div>

        <div className="au-header-right">
          <div className="au-secure-label">
            <ShieldCheck size={16} />

            <span>Account access</span>
          </div>

          <button
            type="button"
            className="au-theme-button"
            onClick={toggleTheme}
            aria-label={
              theme === "dark"
                ? "Switch to light mode"
                : "Switch to dark mode"
            }
            title="Change appearance"
          >
            {theme === "dark" ? (
              <Sun size={20} />
            ) : (
              <Moon size={20} />
            )}
          </button>
        </div>
      </header>

      {/* MAIN AUTHENTICATION WORKSPACE */}

      <main className="au-workspace">
        {/* LEFT FEATURE TILES */}

        <aside className="au-showcase" aria-label="DocuMind features">
    <div className="au-showcase-content">

        <div className="au-showcase-heading">
            <h2>Intelligence for your documents.</h2>
        </div>

        <div className="au-showcase-grid">
            <FeatureTile
                icon={Sparkles}
                title="AI Studio"
                description="Find answers and insights in your PDFs."
                tone="blue"
            />

            <FeatureTile
                icon={BrainCircuit}
                title="AI Chat"
                description="Conversations with document memory."
                tone="purple"
            />

            <FeatureTile
                icon={Layers3}
                title="Image to PDF"
                description="Turn your images into PDF documents."
                tone="sand"
            />

            <FeatureTile
                icon={LibraryBig}
                title="Document Library"
                description="Organize your saved documents."
                tone="mint"
            />
        </div>

    </div>
</aside>

        {/* CENTER AUTHENTICATION CARD */}

        <section
          className="au-card"
          aria-labelledby="au-title"
        >
          <div
            className="au-card-content"
            key={isRegister ? "register" : "login"}
          >
            <div className="au-card-heading">
              <div
                className={`au-card-symbol ${
                  isRegister
                    ? "au-tone-purple"
                    : "au-tone-mint"
                }`}
              >
                {isRegister ? (
                  <UserRound
                    size={30}
                    strokeWidth={1.6}
                  />
                ) : (
                  <Fingerprint
                    size={32}
                    strokeWidth={1.6}
                  />
                )}
              </div>

              <h1 id="au-title">
                {isRegister
                  ? "Create your account"
                  : "Welcome back"}
                <span>.</span>
              </h1>

              <p>
                {isRegister
                  ? "Start your personal document workspace."
                  : "Sign in to continue your work."}
              </p>
            </div>

            {/* LOGIN / REGISTER SWITCH */}

            <nav
              className="au-mode-switch"
              aria-label="Authentication mode"
            >
              <Link
                to="/login"
                className={
                  !isRegister ? "active" : ""
                }
                aria-current={
                  !isRegister ? "page" : undefined
                }
                onClick={(event) => {
                  if (loading) event.preventDefault();
                }}
              >
                Sign in
              </Link>

              <Link
                to="/register"
                className={
                  isRegister ? "active" : ""
                }
                aria-current={
                  isRegister ? "page" : undefined
                }
                onClick={(event) => {
                  if (loading) event.preventDefault();
                }}
              >
                Create account
              </Link>
            </nav>

            {/* BACKEND ERROR */}

            {serverError && (
              <div
                className="au-server-error"
                role="alert"
              >
                <AlertCircle size={19} />

                <div>
                  <strong>
                    {isRegister
                      ? "Registration unsuccessful"
                      : "Unable to sign in"}
                  </strong>

                  <p>{serverError}</p>
                </div>

                <button
                  type="button"
                  onClick={() => setServerError("")}
                  aria-label="Dismiss error"
                >
                  <X size={16} />
                </button>
              </div>
            )}

            {/* FORM */}

            <form
              className="au-form"
              onSubmit={handleSubmit}
              noValidate
            >
              {isRegister && (
                <AuthField
                  id="fullName"
                  label="Full name"
                  icon={UserRound}
                  value={form.fullName}
                  placeholder="Enter your full name"
                  autoComplete="name"
                  maxLength={100}
                  disabled={loading}
                  error={getFieldError("fullName")}
                  onChange={(event) =>
                    updateField(
                      "fullName",
                      event.target.value
                    )
                  }
                  onBlur={() =>
                    markTouched("fullName")
                  }
                />
              )}

              <AuthField
                id="email"
                label="Email address"
                icon={Mail}
                type="email"
                value={form.email}
                placeholder="you@example.com"
                autoComplete="email"
                disabled={loading}
                error={getFieldError("email")}
                onChange={(event) =>
                  updateField(
                    "email",
                    event.target.value
                  )
                }
                onBlur={() => markTouched("email")}
              />

              <AuthField
                id="password"
                label="Password"
                icon={LockKeyhole}
                type={
                  showPassword ? "text" : "password"
                }
                value={form.password}
                placeholder={
                  isRegister
                    ? "Create a password"
                    : "Enter your password"
                }
                autoComplete={
                  isRegister
                    ? "new-password"
                    : "current-password"
                }
                disabled={loading}
                error={getFieldError("password")}
                onChange={(event) =>
                  updateField(
                    "password",
                    event.target.value
                  )
                }
                onBlur={() =>
                  markTouched("password")
                }
                trailing={
                  <button
                    type="button"
                    className="au-password-toggle"
                    disabled={loading}
                    aria-label={
                      showPassword
                        ? "Hide password"
                        : "Show password"
                    }
                    onClick={() =>
                      setShowPassword(
                        (previous) => !previous
                      )
                    }
                  >
                    {showPassword ? (
                      <EyeOff size={18} />
                    ) : (
                      <Eye size={18} />
                    )}
                  </button>
                }
              />

              {isRegister && (
                <PasswordStrength
                  password={form.password}
                />
              )}

              {isRegister && (
                <AuthField
                  id="confirmPassword"
                  label="Confirm password"
                  icon={ShieldCheck}
                  type={
                    showConfirmPassword
                      ? "text"
                      : "password"
                  }
                  value={form.confirmPassword}
                  placeholder="Re-enter your password"
                  autoComplete="new-password"
                  disabled={loading}
                  error={getFieldError(
                    "confirmPassword"
                  )}
                  onChange={(event) =>
                    updateField(
                      "confirmPassword",
                      event.target.value
                    )
                  }
                  onBlur={() =>
                    markTouched("confirmPassword")
                  }
                  trailing={
                    <button
                      type="button"
                      className="au-password-toggle"
                      disabled={loading}
                      aria-label={
                        showConfirmPassword
                          ? "Hide confirmation password"
                          : "Show confirmation password"
                      }
                      onClick={() =>
                        setShowConfirmPassword(
                          (previous) => !previous
                        )
                      }
                    >
                      {showConfirmPassword ? (
                        <EyeOff size={18} />
                      ) : (
                        <Eye size={18} />
                      )}
                    </button>
                  }
                />
              )}

              {isRegister &&
                form.confirmPassword &&
                form.password ===
                  form.confirmPassword && (
                  <div className="au-password-match">
                    <Check size={15} />

                    Passwords match
                  </div>
                )}

              {/* SUBMIT */}

              <button
                type="submit"
                className="au-submit"
                disabled={loading}
                aria-busy={loading}
              >
                {loading ? (
                  <>
                    <LoaderCircle
                      size={20}
                      className="au-spin"
                    />

                    <span>
                      {isRegister
                        ? "Creating account..."
                        : "Signing in..."}
                    </span>
                  </>
                ) : (
                  <>
                    <span>
                      {isRegister
                        ? "Create my workspace"
                        : "Enter workspace"}
                    </span>

                    <ArrowRight size={19} />
                  </>
                )}
              </button>
            </form>

            <div className="au-account-switch">
              <span>
                {isRegister
                  ? "Already have an account?"
                  : "New to DocuMind?"}
              </span>

              <Link
                to={
                  isRegister ? "/login" : "/register"
                }
                onClick={(event) => {
                  if (loading) event.preventDefault();
                }}
              >
                {isRegister
                  ? "Sign in"
                  : "Create an account"}
              </Link>
            </div>

            <div className="au-card-footer">
              <LockKeyhole size={13} />

              <span>
                Your workspace requires authentication.
              </span>
            </div>
          </div>
        </section>

        {/* RIGHT FEATURE TILES */}

        
      </main>

      {/* FOOTER */}

      <footer className="au-footer">
        <div>
          <FileText size={15} />

          <span>
            DocuMind © {new Date().getFullYear()}
          </span>
        </div>

        <span className="au-footer-center">
          Your intelligent document workspace
        </span>

        <div>
          <ShieldCheck size={15} />

          <span>Personal workspace</span>
        </div>
      </footer>
    </div>
  );
}
