import time
import uuid
import getpass
import requests


# ==========================================
# CONFIGURATION
# ==========================================

BASE_URL = "http://localhost:8080/api"

TIMEOUT = 30

INVALID_DOCUMENT_ID = "invalid-document-id"

MISSING_DOCUMENT_ID = uuid.uuid4().hex + uuid.uuid4().hex

PASSED = 0
FAILED = 0

STARTED_AT = time.perf_counter()

SESSION = requests.Session()


# ==========================================
# TERMINAL COLORS
# ==========================================

GREEN = "\033[92m"
RED = "\033[91m"
CYAN = "\033[96m"
YELLOW = "\033[93m"
RESET = "\033[0m"


# ==========================================
# TEST UTILITIES
# ==========================================

def heading(title):

    print(f"\n{CYAN}{'=' * 70}")
    print(title)
    print(f"{'=' * 70}{RESET}")


def check(name, condition, details=""):

    global PASSED, FAILED

    if condition:

        PASSED += 1

        print(f"{GREEN}[PASS]{RESET} {name}")

    else:

        FAILED += 1

        print(f"{RED}[FAIL]{RESET} {name}")

    if details:

        print(f"       {details}")


def request(method, endpoint, **kwargs):

    started = time.perf_counter()

    response = SESSION.request(
        method,
        BASE_URL + endpoint,
        timeout=TIMEOUT,
        **kwargs
    )

    elapsed = (time.perf_counter() - started) * 1000

    print(
        f"       {method} {endpoint}\n"
        f"       HTTP {response.status_code} "
        f"| {elapsed:.2f} ms"
    )

    return response


# ==========================================
# TEST 1: SERVER CONNECTIVITY
# ==========================================

def test_connectivity():

    heading("TEST 1 - BACKEND CONNECTIVITY")

    response = request(
        "GET",
        "/auth/me"
    )

    check(
        "Backend is reachable",
        100 <= response.status_code <= 599
    )

    check(
        "Unauthenticated profile access rejected",
        response.status_code in (401, 403)
    )


# ==========================================
# TEST 2: USER LOGIN
# ==========================================

def test_login():

    heading("TEST 2 - JWT AUTHENTICATION")

    email = input("Registered email: ").strip()

    password = getpass.getpass("Password: ")

    response = request(
        "POST",
        "/auth/login",
        json={
            "email": email,
            "password": password
        }
    )

    check(
        "Login successful",
        response.status_code == 200
    )

    if response.status_code != 200:

        return None, email

    try:

        data = response.json()

    except ValueError:

        check("Valid login JSON response", False)

        return None, email

    token = data.get("token") or data.get("accessToken")

    check(
        "JWT token received",
        isinstance(token, str) and bool(token)
    )

    if not isinstance(token, str) or not token:

        return None, email

    check(
        "JWT has three segments",
        len(token.split(".")) == 3
    )

    return token, email


# ==========================================
# TEST 3: AUTHENTICATED PROFILE
# ==========================================

def test_profile(headers, email):

    heading("TEST 3 - AUTHENTICATED USER PROFILE")

    response = request(
        "GET",
        "/auth/me",
        headers=headers
    )

    check(
        "Authenticated profile accessible",
        response.status_code == 200
    )

    if response.status_code == 200:

        data = response.json()

        check(
            "User authenticated",
            data.get("authenticated") is True
        )

        check(
            "Correct authenticated identity",
            str(data.get("email", "")).lower()
            == email.lower()
        )


# ==========================================
# TEST 4: PROTECTED DOCUMENT ENDPOINTS
# ==========================================

def test_protected_endpoints():

    heading("TEST 4 - DOCUMENT API PROTECTION")

    endpoints = [
        (
            "GET",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/status",
            {}
        ),
        (
            "POST",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/prepare",
            {}
        ),
        (
            "POST",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/chat/stream",
            {
                "json": {
                    "question": "Explain this document."
                }
            }
        ),
        (
            "GET",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/preview",
            {}
        )
    ]

    for method, endpoint, options in endpoints:

        response = request(
            method,
            endpoint,
            **options
        )

        check(
            f"{method} {endpoint.split('/')[-1]} protected",
            response.status_code in (401, 403)
        )


# ==========================================
# TEST 5: INVALID JWT
# ==========================================

def test_invalid_token():

    heading("TEST 5 - INVALID JWT REJECTION")

    response = request(
        "GET",
        f"/pdf/documents/{MISSING_DOCUMENT_ID}/status",
        headers={
            "Authorization": "Bearer invalid.jwt.token"
        }
    )

    check(
        "Invalid JWT rejected",
        response.status_code in (401, 403)
    )


# ==========================================
# TEST 6: INVALID DOCUMENT ID
# ==========================================

def test_invalid_document_id(headers):

    heading("TEST 6 - DOCUMENT ID VALIDATION")

    endpoints = [
        (
            "GET",
            f"/pdf/documents/{INVALID_DOCUMENT_ID}/status",
            {}
        ),
        (
            "POST",
            f"/pdf/documents/{INVALID_DOCUMENT_ID}/prepare",
            {}
        ),
        (
            "POST",
            f"/pdf/documents/{INVALID_DOCUMENT_ID}/chat/stream",
            {
                "json": {
                    "question": "Explain this document."
                }
            }
        ),
        (
            "GET",
            f"/pdf/documents/{INVALID_DOCUMENT_ID}/preview",
            {}
        )
    ]

    for method, endpoint, options in endpoints:

        response = request(
            method,
            endpoint,
            headers=headers,
            **options
        )

        check(
            f"{endpoint.split('/')[-1]} rejects invalid ID",
            response.status_code == 400
        )


# ==========================================
# TEST 7: NONEXISTENT DOCUMENT
# ==========================================

def test_missing_document(headers):

    heading("TEST 7 - NONEXISTENT DOCUMENT")

    endpoints = [
        (
            "GET",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/status"
        ),
        (
            "POST",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/prepare"
        ),
        (
            "GET",
            f"/pdf/documents/{MISSING_DOCUMENT_ID}/preview"
        )
    ]

    for method, endpoint in endpoints:

        response = request(
            method,
            endpoint,
            headers=headers
        )

        check(
            f"{endpoint.split('/')[-1]} rejects missing document",
            response.status_code == 404
        )


# ==========================================
# TEST 8: QUESTION VALIDATION
# ==========================================

def test_question_validation(headers):

    heading("TEST 8 - CHAT QUESTION VALIDATION")

    endpoint = (
        f"/pdf/documents/{MISSING_DOCUMENT_ID}/chat/stream"
    )

    invalid_questions = [
        ("Empty question", ""),
        ("Whitespace question", "   "),
        ("Null question", None),
        ("Oversized question", "A" * 4001)
    ]

    for name, question in invalid_questions:

        response = request(
            "POST",
            endpoint,
            headers=headers,
            json={
                "question": question
            }
        )

        check(
            f"{name} rejected",
            response.status_code == 400
        )


# ==========================================
# FINAL REPORT
# ==========================================

def print_summary():

    heading("FINAL TEST REPORT")

    total = PASSED + FAILED

    elapsed = time.perf_counter() - STARTED_AT

    percentage = (
        PASSED / total * 100
        if total else 0
    )

    print(f"Total checks : {total}")
    print(f"{GREEN}Passed       : {PASSED}{RESET}")
    print(f"{RED}Failed       : {FAILED}{RESET}")
    print(f"Success rate : {percentage:.2f}%")
    print(f"Elapsed time : {elapsed:.2f} seconds")

    if FAILED == 0 and total == 24:

        print(
            f"\n{GREEN}"
            "AUTHENTICATION & CONNECTIVITY: PASS"
            f"{RESET}"
        )

    else:

        print(
            f"\n{RED}"
            "AUTHENTICATION & CONNECTIVITY: "
            "FAILED OR INCOMPLETE"
            f"{RESET}"
        )

    print("=" * 70)


# ==========================================
# MAIN EXECUTION
# ==========================================

def main():

    try:

        heading("DOCUMIND - PHASE 26.2.9")

        print("Authentication & API Connectivity")
        print(f"Base URL: {BASE_URL}")

        test_connectivity()

        token, email = test_login()

        if not token:

            print(
                f"{RED}"
                "Cannot continue without authentication."
                f"{RESET}"
            )

            return

        headers = {
            "Authorization": f"Bearer {token}"
        }

        test_profile(headers, email)

        test_protected_endpoints()

        test_invalid_token()

        test_invalid_document_id(headers)

        test_missing_document(headers)

        test_question_validation(headers)

    except requests.exceptions.ConnectionError:

        check(
            "Backend connection",
            False,
            "Ensure Spring Boot is running on port 8080."
        )

    except requests.exceptions.Timeout:

        check(
            "Request timeout",
            False,
            "Backend did not respond within the time limit."
        )

    except Exception as exception:

        check(
            "Unexpected test execution error",
            False,
            type(exception).__name__
        )

    finally:

        SESSION.close()

        print_summary()


if __name__ == "__main__":

    main()