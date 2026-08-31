import logging
import os
import threading
import time

from dotenv import load_dotenv
from flask import Flask, jsonify, request

load_dotenv()

import rag  # noqa: E402  (import after load_dotenv so env vars are populated first)

PORT = int(os.environ.get("PORT", "8086"))
INGEST_INTERVAL_MINUTES = int(os.environ.get("CHATBOT_INGEST_INTERVAL_MINUTES", "30"))

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("chatbot-service")

app = Flask(__name__)

_ingest_lock = threading.Lock()
_last_ingest = {"result": None, "error": None}


def build_error(message, status_code):
    logger.warning("Returning error %s: %s", status_code, message)
    return jsonify({"error": message}), status_code


def run_ingest():
    with _ingest_lock:
        try:
            result = rag.ingest_all()
            _last_ingest["result"] = result
            _last_ingest["error"] = None
            logger.info("Ingest complete: %s", result)
            return result
        except Exception as exc:
            logger.exception("Ingest failed")
            _last_ingest["error"] = str(exc)
            raise


def background_loop():
    """Wait for the IMS database and OpenRouter key to be ready, run an initial index build,
    then keep re-indexing on a timer so new customers/policies/claims/payments/notifications
    eventually show up in chatbot answers without anyone having to trigger it by hand."""
    if not rag.wait_for_database():
        logger.error("Giving up waiting for the IMS database; background indexing disabled.")
        return

    while True:
        if not rag.OPENROUTER_API_KEY:
            logger.warning("OPENROUTER_API_KEY not set; skipping scheduled ingest.")
        else:
            try:
                run_ingest()
            except Exception:
                pass  # already logged in run_ingest(); keep the loop alive for the next attempt
        time.sleep(max(1, INGEST_INTERVAL_MINUTES) * 60)


@app.get("/health")
def health():
    return jsonify({
        "status": "UP",
        "provider": "OpenRouter",
        "chatModel": rag.CHAT_MODEL,
        "embeddingModel": rag.EMBEDDING_MODEL,
        "configured": bool(rag.OPENROUTER_API_KEY),
        "indexedChunks": rag.collection_count(),
        "lastIngest": _last_ingest["result"],
        "lastIngestError": _last_ingest["error"],
    })


@app.post("/chat")
def chat():
    if not rag.OPENROUTER_API_KEY:
        return build_error("OpenRouter API key is not configured on the chatbot service.", 503)

    body = request.get_json(silent=True) or {}
    message = str(body.get("message") or "").strip()
    role = str(body.get("role") or "CUSTOMER").strip()
    user_id = body.get("userId")
    history = body.get("history") or []

    if not message:
        return build_error("A non-empty 'message' is required.", 400)
    if role.upper() != "ADMIN" and not user_id:
        return build_error("'userId' is required for non-admin requests.", 400)
    if len(message) > 2000:
        return build_error("Message is too long (max 2000 characters).", 400)

    try:
        result = rag.answer(message, history, role, user_id)
    except RuntimeError as exc:
        return build_error(str(exc), 503)
    except Exception as exc:
        logger.exception("Unexpected error answering chat message")
        return build_error(f"Unexpected error while answering: {exc}", 502)

    return jsonify(result), 200


@app.post("/ingest")
def ingest():
    if not rag.OPENROUTER_API_KEY:
        return build_error("OpenRouter API key is not configured on the chatbot service.", 503)
    if _ingest_lock.locked():
        return build_error("A reindex is already in progress. Try again shortly.", 409)
    try:
        result = run_ingest()
    except Exception as exc:
        return build_error(f"Reindex failed: {exc}", 502)
    return jsonify(result), 200


if __name__ == "__main__":
    threading.Thread(target=background_loop, daemon=True).start()
    app.run(host="0.0.0.0", port=PORT)
