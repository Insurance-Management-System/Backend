import base64
import json
import logging
import mimetypes
import os
from datetime import datetime, timezone

import fitz  # PyMuPDF
from dotenv import load_dotenv
from flask import Flask, jsonify, request
from openai import OpenAI, APIConnectionError, APIStatusError

load_dotenv()

OPENROUTER_API_KEY = os.environ.get("OPENROUTER_API_KEY", "").strip()
MODEL = os.environ.get("OPENROUTER_MODEL", "google/gemma-4-26b-a4b-it:free").strip()
PORT = int(os.environ.get("PORT", "8085"))

MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024
HARD_REQUEST_LIMIT_BYTES = 15 * 1024 * 1024
MAX_OUTPUT_TOKENS = 4096  # generous headroom so the JSON reply doesn't get cut off mid-way

ALLOWED_MIME_TYPES = {
    "application/pdf",
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/heic",
}

# PDFs are analyzed as plain text, not as images: it's simpler, cheaper, and far more reliable
# than turning pages into pictures and hoping a vision model reads them correctly. Uploaded
# images are still sent to the model as images, unchanged.
MAX_PDF_PAGES = 20
MAX_PDF_TEXT_CHARS = 20000  # keeps very long PDFs within the model's context window
MIN_PDF_TEXT_CHARS = 30  # below this, treat the PDF as scanned/image-only (no real text layer)

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("document-analysis-service")

if not OPENROUTER_API_KEY:
    logger.warning("OPENROUTER_API_KEY is not set. /analyze will return 503 until it is configured.")

client = OpenAI(api_key=OPENROUTER_API_KEY, base_url="https://openrouter.ai/api/v1")

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = HARD_REQUEST_LIMIT_BYTES

# This microservice never touches a database. It only receives a document, asks the model to
# analyze it, and returns structured JSON - the .NET document service owns all persistence.
ANALYSIS_PROMPT = """You are an expert document analyst assisting an insurance company's back-office admin team.
You will be shown one uploaded document (a PDF, photo, scan, or screenshot). The document can be of ANY
category (Aadhaar Card, PAN Card, Passport, Driving License, income proof, salary slip, medical report,
hospital bill, death certificate, FIR, repair estimate, bank statement, insurance document, government
certificate, utility bill, or anything else) and can be written in ANY language (English, Hindi, Marathi,
Gujarati, Tamil, Telugu, Bengali, Kannada, Malayalam, Punjabi, or any other language). Detect the document
type and language yourself - do not assume anything about what the document is before looking at it.

Perform intelligent information extraction, not just summarization. If the document is structured (Aadhaar,
PAN, Passport, Driving License, etc.), extract individual fields separately. If the document is unstructured
(medical reports, letters, legal documents, bills, handwritten notes, etc.), produce a well-organized
analysis with clear sections instead of only a summary.

CONFIDENCE RULES (critical):
- Classify every extracted value as HIGH, MEDIUM, or LOW confidence.
- If the image is blurry, low-resolution, handwritten, damaged, partially visible, or the value is otherwise
  uncertain (OCR uncertainty, ambiguous values), mark it LOW confidence and phrase it as an uncertain guess,
  e.g. "The registration number may be MH12AB1234. Please verify this value manually from the original
  document." or "The date appears to be 18/07/2024 but could not be confirmed. Manual verification is
  recommended."
- NEVER invent or fabricate information. If something cannot be determined confidently, say exactly
  "Unable to determine." or "Manual verification required." instead of guessing silently.
- List every field you are not fully confident about in "fieldsRequiringManualVerification", even if you
  already mentioned the uncertainty inline elsewhere.
- Keep "extractedInformation" and every other text field concise. This is a back-office tool, not a report -
  prefer short, direct sentences over long paragraphs so the full JSON reply stays compact.

Respond with ONLY a single JSON object (no markdown, no code fences, no commentary before or after) that
matches EXACTLY this schema. Every key below must always be present. Use an empty string, empty array, or
"Unable to determine." when a section does not apply to this document - never omit a key.

{
  "documentType": "best-guess document type as a short human-readable label",
  "documentTypeConfidence": "HIGH | MEDIUM | LOW",
  "language": "primary language(s) detected in the document",
  "languageConfidence": "HIGH | MEDIUM | LOW",
  "summary": "2-4 sentence plain-language summary of what this document is and why it matters",
  "extractedInformation": "a well-structured, multi-paragraph or bulleted account of everything meaningful found in the document",
  "structuredFields": [ { "field": "e.g. Aadhaar Number", "value": "...", "confidence": "HIGH | MEDIUM | LOW" } ],
  "entities": [ "notable organizations, issuers, hospitals, companies, government bodies etc. mentioned" ],
  "importantDates": [ { "label": "e.g. Date of Birth / Issue Date / Incident Date", "value": "...", "confidence": "HIGH | MEDIUM | LOW" } ],
  "importantNumbers": [ { "label": "e.g. Policy Number / Vehicle Number / Invoice Amount", "value": "...", "confidence": "HIGH | MEDIUM | LOW" } ],
  "names": [ "person names found in the document, with their role if known e.g. 'Ramesh Kumar (patient)'" ],
  "addresses": [ "postal addresses found in the document" ],
  "ids": [ { "label": "e.g. Aadhaar Number / PAN / Passport Number / License Number", "value": "...", "confidence": "HIGH | MEDIUM | LOW" } ],
  "referenceNumbers": [ { "label": "e.g. Claim Reference / Receipt Number / FIR Number", "value": "...", "confidence": "HIGH | MEDIUM | LOW" } ],
  "financialInformation": [ "amounts, premiums, bills, income figures, bank details etc. found in the document" ],
  "medicalInformation": [ "diagnoses, treatments, medications, hospital stay details etc. if this is a medical document, otherwise empty" ],
  "observations": [ "anything else useful for an insurance administrator reviewing this document, e.g. inconsistencies, missing signatures, expiry warnings" ],
  "fieldsRequiringManualVerification": [ { "field": "...", "value": "...", "reason": "why this needs manual verification" } ],
  "overallConfidence": "HIGH | MEDIUM | LOW"
}
"""


def build_error(message, status_code):
    logger.warning("Returning error %s: %s", status_code, message)
    return jsonify({"error": message}), status_code


def extract_pdf_text(file_bytes):
    """Pull the text out of a PDF's pages (up to MAX_PDF_PAGES) using PyMuPDF's built-in text
    extraction. Returns (text, pages_used, total_pages). The text is capped at
    MAX_PDF_TEXT_CHARS so a very long PDF can't blow past the model's context window.
    """
    try:
        pdf = fitz.open(stream=file_bytes, filetype="pdf")
    except Exception:
        raise ValueError("Could not read the PDF file. It may be corrupted or password protected.")

    try:
        total_pages = pdf.page_count
        if total_pages == 0:
            raise ValueError("The PDF has no pages to analyze.")

        pages_used = min(total_pages, MAX_PDF_PAGES)
        pages_text = [pdf.load_page(i).get_text().strip() for i in range(pages_used)]
    finally:
        pdf.close()

    text = "\n\n".join(page_text for page_text in pages_text if page_text)
    return text[:MAX_PDF_TEXT_CHARS], pages_used, total_pages


def parse_model_json(raw_text):
    """Parse the model's reply as JSON, tolerating markdown code fences some models add
    despite being told not to (e.g. ```json ... ```)."""
    text = raw_text.strip().strip("`")
    if text.lower().startswith("json"):
        text = text[4:].strip()
    return json.loads(text)


@app.get("/health")
def health():
    return jsonify({
        "status": "UP",
        "provider": "OpenRouter",
        "model": MODEL,
        "configured": bool(OPENROUTER_API_KEY),
    })


@app.errorhandler(413)
def handle_too_large(_err):
    return build_error("File is too large. The analysis limit is 10 MB.", 413)


@app.post("/analyze")
def analyze():
    if not OPENROUTER_API_KEY:
        return build_error("OpenRouter API key is not configured on the analysis service.", 503)

    if "file" not in request.files:
        return build_error("No file was provided.", 400)

    uploaded = request.files["file"]
    if not uploaded.filename:
        return build_error("An empty file was provided.", 400)

    file_bytes = uploaded.read()
    if len(file_bytes) == 0:
        return build_error("The uploaded file is empty.", 400)
    if len(file_bytes) > MAX_FILE_SIZE_BYTES:
        return build_error("File exceeds the 10 MB analysis limit.", 400)

    mime_type = (uploaded.mimetype or mimetypes.guess_type(uploaded.filename)[0] or "").lower()
    if mime_type not in ALLOWED_MIME_TYPES:
        return build_error(f"Unsupported file type for analysis: {mime_type or 'unknown'}", 400)

    if mime_type == "application/pdf":
        source_type = "pdf"
        try:
            pdf_text, pages_analyzed, total_pages = extract_pdf_text(file_bytes)
        except ValueError as exc:
            return build_error(str(exc), 400)
        if len(pdf_text) < MIN_PDF_TEXT_CHARS:
            return build_error(
                "This PDF has no readable text, so it can't be analyzed as-is (it's likely a "
                "scanned or photographed document with no text layer). Try uploading a photo or "
                "scan of the document as an image instead.",
                400,
            )
        content = [{"type": "text", "text": f"{ANALYSIS_PROMPT}\n\nHere is the document's text:\n\n{pdf_text}"}]
    else:
        source_type = "image"
        pages_analyzed = total_pages = 1
        encoded_image = base64.b64encode(file_bytes).decode()
        content = [
            {"type": "text", "text": ANALYSIS_PROMPT},
            {"type": "image_url", "image_url": {"url": f"data:{mime_type};base64,{encoded_image}"}},
        ]

    try:
        response = client.chat.completions.create(
            model=MODEL,
            temperature=0.1,
            max_tokens=MAX_OUTPUT_TOKENS,
            response_format={"type": "json_object"},
            messages=[{"role": "user", "content": content}],
            timeout=120,
        )
    except APIConnectionError:
        return build_error("Unable to connect to OpenRouter.", 503)
    except APIStatusError as e:
        return build_error(str(e), e.status_code)
    except Exception as e:
        logger.exception("Unexpected error calling OpenRouter")
        return build_error(f"Unexpected error during analysis: {e}", 502)

    choice = response.choices[0] if response.choices else None
    raw_text = (choice.message.content or "").strip() if choice else ""
    if not raw_text:
        finish_reason = getattr(choice, "finish_reason", "unknown") if choice else "no choices returned"
        return build_error(f"The model returned an empty response (finish_reason: {finish_reason}).", 502)

    try:
        analysis = parse_model_json(raw_text)
    except json.JSONDecodeError:
        logger.error("Model returned non-JSON output: %s", raw_text)
        snippet = raw_text[:300]
        return build_error(f"The model's response could not be parsed as JSON. Response started with: {snippet}", 502)

    return jsonify({
        "model": MODEL,
        "analyzedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "sourceType": source_type,
        "pagesAnalyzed": pages_analyzed,
        "totalPages": total_pages,
        "truncated": total_pages > pages_analyzed,
        "analysis": analysis,
    }), 200


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=PORT)
