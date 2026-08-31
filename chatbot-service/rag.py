"""RAG core for the insurance chatbot.

Everything the chatbot knows comes from the IMS MySQL database - the same database
ims-backend (the "monolith") owns. Nothing here ever touches MongoDB or the
auth/payment microservices' own databases; that split is intentional (see app.py).

Pipeline:
  ingest_all()  -> read every relevant IMS table, turn each row into a short natural
                   language sentence, embed the sentences with an OpenRouter embedding
                   model, and store them (with metadata for access scoping) in a local
                   persistent Chroma vector database.
  answer(...)   -> embed the user's question with the same embedding model, retrieve the
                   most relevant stored sentences (scoped to what this user is allowed to
                   see), and ask an OpenRouter chat model to answer using only that context.
"""

import logging
import os
import time
from datetime import datetime, timezone

import chromadb
import pymysql
from openai import OpenAI
from pymysql.cursors import DictCursor

logger = logging.getLogger("chatbot-service")

OPENROUTER_API_KEY = os.environ.get("OPENROUTER_API_KEY", "").strip()

# Chat generation reuses the same OpenRouter model/API the rest of the project already uses
# (google/gemma-4-26b-a4b-it:free by default - see ai-document-analysis) so there is only one
# model to configure for plain question-answering.
CHAT_MODEL = os.environ.get("OPENROUTER_MODEL", "google/gemma-4-26b-a4b-it:free").strip()

# That chat model doesn't expose an embeddings capability, and OpenRouter's chat/completions
# endpoint can't produce embeddings for any model - embeddings need OpenRouter's separate
# /embeddings endpoint, which only some models support. nvidia/nemotron-3-embed-1b:free is a
# free-tier OpenRouter model that does support it, so that's the default here. Override with
# OPENROUTER_EMBEDDING_MODEL if you'd rather use a paid embedding model (e.g.
# openai/text-embedding-3-small).
EMBEDDING_MODEL = os.environ.get("OPENROUTER_EMBEDDING_MODEL", "nvidia/nemotron-3-embed-1b:free").strip()

CHROMA_PATH = os.environ.get("CHROMA_PATH", "/data/chroma")
COLLECTION_NAME = "ims_knowledge_base"

DB_HOST = os.environ.get("CHATBOT_DB_HOST", "localhost")
DB_PORT = int(os.environ.get("CHATBOT_DB_PORT", "3306"))
DB_NAME = os.environ.get("CHATBOT_DB_NAME", "IMS")
DB_USER = os.environ.get("CHATBOT_DB_USERNAME", "root")
DB_PASSWORD = os.environ.get("CHATBOT_DB_PASSWORD", "")

EMBED_BATCH_SIZE = 64
TOP_K = 8

client = OpenAI(api_key=OPENROUTER_API_KEY, base_url="https://openrouter.ai/api/v1") if OPENROUTER_API_KEY else None
_chroma_client = chromadb.PersistentClient(path=CHROMA_PATH)


def _connect_db():
    return pymysql.connect(
        host=DB_HOST, port=DB_PORT, user=DB_USER, password=DB_PASSWORD, database=DB_NAME,
        cursorclass=DictCursor, connect_timeout=10,
    )


def wait_for_database(max_attempts=30, delay_seconds=5):
    """ims-backend may still be creating tables when this service starts (docker-compose only
    waits for MySQL itself to be healthy, not for the schema to exist yet). Retry instead of
    crashing the container."""
    for attempt in range(1, max_attempts + 1):
        try:
            conn = _connect_db()
            conn.close()
            return True
        except Exception as exc:
            logger.info("Waiting for IMS database (attempt %s/%s): %s", attempt, max_attempts, exc)
            time.sleep(delay_seconds)
    return False


# ---------------------------------------------------------------------------
# Row -> natural language chunk builders
#
# Each function yields (chunk_id, text, metadata). metadata always has "table" and "scope"
# ("global" for shared reference data everyone can see, or "customer" for data owned by one
# customer, tagged with that customer's auth user id in "userId" so retrieval can filter it).
# ---------------------------------------------------------------------------

def _rows(conn, sql):
    with conn.cursor() as cur:
        cur.execute(sql)
        return cur.fetchall()


def _categories(conn):
    for r in _rows(conn, "SELECT category_id, category_name, description, status FROM categories"):
        text = f"Category '{r['category_name']}' (status: {r['status']}). {r['description'] or ''}".strip()
        yield f"category:{r['category_id']}", text, {"table": "categories", "scope": "global"}


def _document_types(conn):
    for r in _rows(conn, "SELECT document_type_id, name, category, active FROM document_types"):
        state = "active" if r["active"] else "inactive"
        text = f"Document type '{r['name']}' is used for {r['category']} purposes and is currently {state}."
        yield f"document_type:{r['document_type_id']}", text, {"table": "document_types", "scope": "global"}


def _policies(conn):
    sql = """
        SELECT p.policy_id, p.policy_name, p.description, p.base_premium, p.coverage_amount,
               p.min_age, p.max_age, p.duration_value, p.duration_unit, p.payment_interval_months,
               p.status, cat.category_name
        FROM policies p JOIN categories cat ON p.category_id = cat.category_id
    """
    for r in _rows(conn, sql):
        text = (
            f"Policy '{r['policy_name']}' (category: {r['category_name']}, status: {r['status']}). "
            f"{r['description'] or ''} Base premium is {r['base_premium']}, coverage amount is "
            f"{r['coverage_amount']}. Eligible ages {r['min_age']} to {r['max_age']}. Term is "
            f"{r['duration_value']} {r['duration_unit']}, with payments every "
            f"{r['payment_interval_months']} month(s)."
        )
        yield f"policy:{r['policy_id']}", text, {"table": "policies", "scope": "global"}


def _policy_features(conn):
    sql = """
        SELECT pf.feature_id, pf.feature_name, pf.feature_value, p.policy_name
        FROM policy_features pf JOIN policies p ON pf.policy_id = p.policy_id
    """
    for r in _rows(conn, sql):
        text = f"Policy '{r['policy_name']}' feature: {r['feature_name']} = {r['feature_value']}."
        yield f"policy_feature:{r['feature_id']}", text, {"table": "policy_features", "scope": "global"}


def _policy_document_requirements(conn):
    sql = """
        SELECT pdr.requirement_id, p.policy_name, dt.name AS document_name, dt.category
        FROM policy_document_requirements pdr
        JOIN policies p ON pdr.policy_id = p.policy_id
        JOIN document_types dt ON pdr.document_type_id = dt.document_type_id
    """
    for r in _rows(conn, sql):
        text = f"Policy '{r['policy_name']}' requires the document '{r['document_name']}' for {r['category']}."
        yield f"policy_doc_req:{r['requirement_id']}", text, {"table": "policy_document_requirements", "scope": "global"}


def _customers(conn):
    # Aadhaar/PAN numbers are deliberately left out of the embedded text - the chatbot has no
    # business surfacing raw ID numbers in a chat answer even to an admin.
    sql = """
        SELECT customer_id, user_id, name, email, phone, dob, gender, address, city, state,
               pincode, occupation, annual_income, kyc_status, created_at
        FROM customers
    """
    for r in _rows(conn, sql):
        text = (
            f"Customer '{r['name']}' (email {r['email']}, phone {r['phone']}) lives in "
            f"{r['city'] or 'an unspecified city'}, {r['state'] or 'an unspecified state'}. "
            f"KYC status is {r['kyc_status']}. Occupation: {r['occupation'] or 'not provided'}. "
            f"Annual income: {r['annual_income'] if r['annual_income'] is not None else 'not provided'}. "
            f"Customer since {r['created_at']}."
        )
        yield f"customer:{r['customer_id']}", text, {"table": "customers", "scope": "customer", "userId": r["user_id"]}


def _customer_policies(conn):
    sql = """
        SELECT cp.customer_policy_id, cp.policy_number, cp.start_date, cp.end_date,
               cp.premium_amount, cp.coverage_amount, cp.paid_installments, cp.total_installments,
               cp.missed_installments, cp.next_due_date, cp.status,
               c.user_id, c.name AS customer_name, p.policy_name
        FROM customer_policies cp
        JOIN customers c ON cp.customer_id = c.customer_id
        JOIN policies p ON cp.policy_id = p.policy_id
    """
    for r in _rows(conn, sql):
        text = (
            f"Purchased policy {r['policy_number']}: customer '{r['customer_name']}' holds policy "
            f"'{r['policy_name']}', status {r['status']}, active from {r['start_date']} to "
            f"{r['end_date']}. Premium {r['premium_amount']}, coverage {r['coverage_amount']}. "
            f"Paid {r['paid_installments']} of {r['total_installments']} installments "
            f"({r['missed_installments']} missed). Next due date: {r['next_due_date']}."
        )
        yield f"customer_policy:{r['customer_policy_id']}", text, {
            "table": "customer_policies", "scope": "customer", "userId": r["user_id"],
        }


def _claims(conn):
    sql = """
        SELECT cl.claim_id, cl.claim_number, cl.claim_amount, cl.claim_reason, cl.status,
               cl.submitted_date, cl.approved_date, cl.rejected_date, cl.admin_comments,
               c.user_id, c.name AS customer_name, cp.policy_number, p.policy_name
        FROM claims cl
        JOIN customer_policies cp ON cl.customer_policy_id = cp.customer_policy_id
        JOIN customers c ON cp.customer_id = c.customer_id
        JOIN policies p ON cp.policy_id = p.policy_id
    """
    for r in _rows(conn, sql):
        text = (
            f"Claim {r['claim_number']}: customer '{r['customer_name']}' filed a claim of amount "
            f"{r['claim_amount']} against policy '{r['policy_name']}' (policy number "
            f"{r['policy_number']}). Status: {r['status']}. Reason: {r['claim_reason'] or 'not provided'}. "
            f"Submitted on {r['submitted_date']}."
            + (f" Approved on {r['approved_date']}." if r["approved_date"] else "")
            + (f" Rejected on {r['rejected_date']}." if r["rejected_date"] else "")
            + (f" Admin comments: {r['admin_comments']}." if r["admin_comments"] else "")
        )
        yield f"claim:{r['claim_id']}", text, {"table": "claims", "scope": "customer", "userId": r["user_id"]}


def _payments(conn):
    sql = """
        SELECT pay.payment_id, pay.payment_number, pay.amount, pay.payment_date, pay.due_date,
               pay.status, c.user_id, c.name AS customer_name, cp.policy_number, p.policy_name
        FROM payments pay
        JOIN customer_policies cp ON pay.customer_policy_id = cp.customer_policy_id
        JOIN customers c ON cp.customer_id = c.customer_id
        JOIN policies p ON cp.policy_id = p.policy_id
    """
    for r in _rows(conn, sql):
        text = (
            f"Payment {r['payment_number']}: customer '{r['customer_name']}' - installment of "
            f"{r['amount']} for policy '{r['policy_name']}' (policy number {r['policy_number']}). "
            f"Status: {r['status']}. Due date: {r['due_date']}."
            + (f" Paid on {r['payment_date']}." if r["payment_date"] else " Not yet paid.")
        )
        yield f"payment:{r['payment_id']}", text, {"table": "payments", "scope": "customer", "userId": r["user_id"]}


def _notifications(conn):
    sql = """
        SELECT notification_id, recipient_user_id, recipient_role, category, title, message,
               priority, read_flag, created_at
        FROM notifications
    """
    for r in _rows(conn, sql):
        text = (
            f"Notification for a {r['recipient_role'].lower()} ({r['category']}, priority "
            f"{r['priority']}): \"{r['title']}\" - {r['message']} "
            f"({'read' if r['read_flag'] else 'unread'}, sent {r['created_at']})."
        )
        yield f"notification:{r['notification_id']}", text, {
            "table": "notifications", "scope": "customer", "userId": r["recipient_user_id"],
        }


CHUNK_SOURCES = [
    _categories, _document_types, _policies, _policy_features, _policy_document_requirements,
    _customers, _customer_policies, _claims, _payments, _notifications,
]


def _embed_texts(texts):
    vectors = []
    for i in range(0, len(texts), EMBED_BATCH_SIZE):
        batch = texts[i:i + EMBED_BATCH_SIZE]
        # The OpenAI SDK defaults embeddings requests to encoding_format="base64" (it's faster
        # to transfer and the SDK decodes it transparently) - but not every OpenRouter-hosted
        # embedding model supports that format (nvidia/nemotron-3-embed-1b:free rejects it with
        # a 400). Requesting "float" explicitly works across providers.
        response = client.embeddings.create(model=EMBEDDING_MODEL, input=batch, encoding_format="float")
        vectors.extend(item.embedding for item in response.data)
    return vectors


def ingest_all():
    """Rebuild the whole vector index from the current contents of the IMS database. Simple
    wipe-and-rebuild instead of incremental upserts - the IMS tables this pulls from are small
    enough (a demo/course-project insurance system, not a production-scale one) that a full
    rebuild every run is cheap and it completely sidesteps stale/deleted-row drift."""
    if client is None:
        raise RuntimeError("OPENROUTER_API_KEY is not configured.")

    started = time.time()
    conn = _connect_db()
    try:
        ids, texts, metadatas = [], [], []
        counts = {}
        for source in CHUNK_SOURCES:
            table_count = 0
            for chunk_id, text, metadata in source(conn):
                ids.append(chunk_id)
                texts.append(text)
                metadatas.append(metadata)
                table_count += 1
            counts[source.__name__.strip("_")] = table_count
    finally:
        conn.close()

    try:
        _chroma_client.delete_collection(COLLECTION_NAME)
    except Exception:
        pass
    collection = _chroma_client.create_collection(COLLECTION_NAME)

    if texts:
        embeddings = _embed_texts(texts)
        collection.add(ids=ids, documents=texts, metadatas=metadatas, embeddings=embeddings)

    return {
        "totalChunks": len(texts),
        "byTable": counts,
        "durationSeconds": round(time.time() - started, 2),
        "embeddingModel": EMBEDDING_MODEL,
    }


def _retrieval_filter(role, user_id):
    if str(role).upper() == "ADMIN":
        return None
    return {"$or": [{"scope": "global"}, {"userId": int(user_id)}]}


def _build_context(retrieved):
    lines = []
    for doc, meta in zip(retrieved["documents"][0], retrieved["metadatas"][0]):
        lines.append(f"- [{meta.get('table')}] {doc}")
    return "\n".join(lines)


SYSTEM_PROMPT = """You are the AegisInsure assistant, built into an insurance management system.
Answer questions using ONLY the CONTEXT block below, which was retrieved from the company's live
database (customers, policies, purchased policies, claims, payments, notifications, categories and
document types). Do not use outside knowledge and do not invent numbers, dates, names, or statuses
that are not in the context.

Rules:
- If the answer isn't in the context, say you don't have that information rather than guessing.
- You have no access to uploaded documents/files (KYC scans, claim attachments, etc.) or to
  payment-gateway transaction details - only the structured records listed above. If asked about
  those, say so briefly and suggest where in the app they can check (e.g. the Documents or
  Payments page).
- Keep answers concise and directly useful; use plain language, not raw field names.
- Never reveal another customer's personal data. The context you were given has already been
  filtered to what this user is allowed to see - if it isn't in the context, you cannot answer it.
"""


def answer(message, history, role, user_id):
    if client is None:
        raise RuntimeError("OPENROUTER_API_KEY is not configured.")

    collection = _chroma_client.get_or_create_collection(COLLECTION_NAME)
    query_embedding = _embed_texts([message])[0]
    retrieved = collection.query(
        query_embeddings=[query_embedding],
        n_results=TOP_K,
        where=_retrieval_filter(role, user_id),
    )

    context = _build_context(retrieved) if retrieved.get("documents") and retrieved["documents"][0] else \
        "(no matching records found)"

    messages = [{"role": "system", "content": f"{SYSTEM_PROMPT}\n\nCONTEXT:\n{context}"}]
    for turn in (history or [])[-6:]:
        role_name = "assistant" if turn.get("role") == "assistant" else "user"
        content = str(turn.get("content", ""))[:2000]
        if content:
            messages.append({"role": role_name, "content": content})
    messages.append({"role": "user", "content": message})

    response = client.chat.completions.create(
        model=CHAT_MODEL, temperature=0.2, max_tokens=800, messages=messages, timeout=90,
    )
    choice = response.choices[0] if response.choices else None
    reply = (choice.message.content or "").strip() if choice else ""
    if not reply:
        reply = "I couldn't generate a response just now. Please try rephrasing your question."

    sources = []
    if retrieved.get("ids") and retrieved["ids"][0]:
        for chunk_id, meta, doc in zip(retrieved["ids"][0], retrieved["metadatas"][0], retrieved["documents"][0]):
            sources.append({"id": chunk_id, "table": meta.get("table"), "snippet": doc[:220]})

    return {
        "answer": reply,
        "sources": sources,
        "model": CHAT_MODEL,
        "embeddingModel": EMBEDDING_MODEL,
        "answeredAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
    }


def collection_count():
    try:
        return _chroma_client.get_or_create_collection(COLLECTION_NAME).count()
    except Exception:
        return 0
