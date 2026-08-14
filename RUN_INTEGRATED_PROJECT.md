# Integrated Insurance Management System

This version uses:

- React/Vite frontend: `frontend/Insurance_Management_System_Frontend_V1.0`
- Insurance monolith API: `backend/InsuranceManagementSystem` on port `8081`
- JWT auth microservice: `auth_extracted/spring_boot_auth` on port `9092`
- Payment microservice: `payment/payment-service` on port `8082`
- Document microservice: `document-service/Insurance.DocumentService` on port `8084`
- AI Document Analysis microservice: `ai-document-analysis` (Flask/Python) on port `8085`

Authentication owns users, roles, JWT, refresh tokens, password reset token generation, email verification status, and role/user admin APIs. It uses OpenFeign to create/delete the matching customer record in IMS when customer users are created/deleted.

IMS owns customers, categories, policies, policy features, purchases, claims, payments, notifications, and dashboards, exposed through a standard layered controller → service → repository split (one controller/service per domain — see `backend/InsuranceManagementSystem/src/main/java/com/insurance/controller`). Normal IMS APIs require JWT. The internal sync endpoint used by auth (`/api/internal/customers`) requires `X-Service-Token` and is authorized as `ROLE_SERVICE`.

Notifications used to be a separate microservice; they're now an internal module in the monolith (`NotificationController`/`NotificationService`, backed by the same `notifications` table) — no extra process to run, no network hop between services.

Payment history is mirrored in IMS so the existing frontend buttons stay usable. The separate Spring payment service handles the Razorpay order/signature flow.

The document service now also proxies AI-powered document analysis: when an admin clicks "Analyze with AI" on a document in the review modal, the document service (`document-service`) pulls that file from GridFS, forwards it to the Python AI service (`ai-document-analysis`), and stores the structured result back onto the same document record in MongoDB (`aiAnalysis` / `aiAnalyzedAt`), so re-opening the same document later shows the cached analysis without calling the AI service again. The admin can click the same button again ("Re-analyze with AI") to force a fresh analysis. The AI service itself never talks to MongoDB, the frontend, or any other microservice directly — it only receives a file and returns JSON.

## Database

Create or allow Spring Boot to create these MySQL databases:

- `IMS` for the insurance monolith
- `auth_db` for authentication
- `payment_db` for the payment service
- MongoDB database `insurance_documents` for the document service

The Spring services default to:

- username: `root`
- password: empty

Use environment variables instead of editing secrets into source:

- `JWT_SECRET` must match across auth, IMS, and payment.
- `IMS_INTERNAL_SERVICE_TOKEN` must match auth and IMS.
- `AUTH_DB_USERNAME`, `AUTH_DB_PASSWORD`
- `IMS_DB_USERNAME`, `IMS_DB_PASSWORD`
- `PAYMENT_DB_USERNAME`, `PAYMENT_DB_PASSWORD`
- `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` (no default — the service fails to start without these set)
- `OPENROUTER_API_KEY` (no default — `/analyze` on the AI service returns 503 until this is set)

### Resetting your database (no migration scripts, ever)

This project has no `.sql` migration files to run by hand. `spring.jpa.hibernate.ddl-auto=update`
creates every table from the JPA entities on startup, and `DataInitializer` seeds demo data the
first time each table is empty.

The one thing Hibernate's `update` mode **cannot** do is widen or change a column that already
exists (for example, a `status` column that was created before a new enum value existed). If you
ever see a MySQL error like `Data truncated for column 'status'`, it means your local table
predates a status value the entity now uses. Fix it by dropping the affected database once —
there's no real customer data in a dev setup, only what `DataInitializer` seeds:

```sql
DROP DATABASE IF EXISTS IMS;
```

Then just start the backend again; Hibernate recreates every table from scratch and reseeds demo
data automatically.

## Default Logins

- Admin: `admin@insure.com` / `demo1234`
- Customer: `vrushabh@gmail.com` / `demo1234`

## Run Order

Start MySQL and MongoDB first, then run:

```bash
cd auth_extracted/spring_boot_auth
mvnw.cmd spring-boot:run
```

In a second terminal:

```bash
cd backend/InsuranceManagementSystem
mvnw.cmd spring-boot:run
```

In a third terminal (requires `RAZORPAY_KEY_ID`/`RAZORPAY_KEY_SECRET` to be set):

```bash
cd payment/payment-service
..\..\backend\InsuranceManagementSystem\mvnw.cmd spring-boot:run
```

In a fourth terminal:

```bash
cd document-service/Insurance.DocumentService
dotnet run
```

`dotnet run` now defaults to `http://localhost:8084` and opens straight to Swagger
(`http://localhost:8084/swagger`) — no `--urls` flag needed.

In a fifth terminal (requires `OPENROUTER_API_KEY` to be set — see "AI Document Analysis service" below):

```bash
cd ai-document-analysis
python -m venv venv
venv\Scripts\activate      # on macOS/Linux: source venv/bin/activate
pip install -r requirements.txt
python app.py
```

This defaults to `http://localhost:8085`. Confirm it's running with `curl http://localhost:8085/health`.

In a sixth terminal:

```bash
cd frontend/Insurance_Management_System_Frontend_V1.0
npm install
npm run dev
```

Open `http://localhost:5173`.

The frontend defaults to:

- `VITE_AUTH_API_URL=http://localhost:9092/api/auth`
- `VITE_CORE_API_URL=http://localhost:8081/api`
- `VITE_PAYMENT_API_URL=http://localhost:8082/api/payments`
- `VITE_DOCUMENT_API_URL=http://localhost:8084/api/documents`

The frontend never talks to the AI service directly — it only calls the document service, which
proxies analysis requests to `ai-document-analysis` server-side. This keeps the `OPENROUTER_API_KEY`
out of the browser entirely.

## AI Document Analysis service

`ai-document-analysis` is a small Flask service that sends an uploaded document to a vision model
over OpenRouter and returns structured JSON (document type, extracted fields, confidence levels,
fields needing manual verification, etc.). It never touches a database — the document service is
solely responsible for persisting the result.

- Configure `OPENROUTER_API_KEY` (and optionally `OPENROUTER_MODEL`, default
  `google/gemma-4-26b-a4b-it:free`) in `ai-document-analysis/.env`. Get a key from
  [openrouter.ai](https://openrouter.ai/keys).
- The model this service calls only accepts images, not raw PDF bytes, so PDFs are preprocessed
  locally: each page (up to 8) is rasterized into a PNG image before being sent for analysis. This
  needs no extra setup — `PyMuPDF` in `requirements.txt` handles it.
- The document service calls this service at `AiAnalysis:BaseUrl` in
  `document-service/Insurance.DocumentService/appsettings.json` (default `http://localhost:8085`),
  overridable via the `AiAnalysis__BaseUrl` environment variable / `.env` entry.
- In the admin **Document Verification** page, opening a document's review modal shows an
  "Analyze with AI" button. The first click runs analysis and saves the result to MongoDB on that
  document's record; reopening the same document later shows the cached result immediately, with
  no extra AI call. Clicking the button again ("Re-analyze with AI") forces a fresh analysis.

## Document service: complete setup guide

The document service stores document metadata and the uploaded file bytes in MongoDB (using
GridFS for the file bytes, so there's no practical file-size ceiling). It is required for
policy-document approval and claim uploads.

### 1. Install prerequisites

- Install the [.NET 10 SDK](https://dotnet.microsoft.com/download) (or the SDK version targeted by `Insurance.DocumentService.csproj`). Confirm it with `dotnet --info`.
- Install MongoDB Community Server. During the Windows installer, select **Install MongoDB as a Service** so it starts automatically. MongoDB Compass is optional but useful for viewing records.

### 2. Start and verify MongoDB

If installed as a Windows service, open an elevated PowerShell and run:

```powershell
Get-Service MongoDB
Start-Service MongoDB
```

If you installed MongoDB without a service, start the server from its `bin` directory:

```powershell
mongod --dbpath C:\data\db
```

Create `C:\data\db` first if it does not exist. MongoDB listens on `mongodb://localhost:27017` by default. You do not need to manually create the `insurance_documents` database or any collections: MongoDB creates them on the first upload.

### 3. Viewing documents in MongoDB Compass

Connect Compass to `mongodb://localhost:27017` and open the `insurance_documents` database. You'll see:

- **`document_metadata`** — one row per uploaded document: `referenceType`/`referenceId` (what the
  file belongs to), `documentType`, `originalFileName`, `verificationStatus`, `gridFsId` (the link
  to the actual file bytes), `uploadedAt`, `verifiedBy`/`verifiedAt`/`remarks`.
- **`documents.files`** / **`documents.chunks`** — the GridFS bucket that stores the file bytes
  themselves. Compass shows these as regular collections. To find the file that belongs to a
  `document_metadata` row, match that row's `gridFsId` to a `documents.files._id`.

You generally don't need to open the GridFS collections directly — the app's `/api/documents/{id}/file`
endpoint (used by the "Open uploaded file" links in the admin UI) streams the bytes for you.

### 4. Configure the connection

The development default is already in `document-service/Insurance.DocumentService/appsettings.json`:

```json
"Mongo": {
  "ConnectionString": "mongodb://localhost:27017",
  "Database": "insurance_documents"
}
```

For a different local server, MongoDB Atlas, or credentials, do not commit secrets. Set them for the current PowerShell session before starting the service:

```powershell
$env:Mongo__ConnectionString = "mongodb://localhost:27017"
$env:Mongo__Database = "insurance_documents"
```

For Atlas, use its connection string (URL-encode special characters in the password) and allow your current IP address in Atlas Network Access.

### 5. Restore and run the service

```powershell
cd document-service\Insurance.DocumentService
dotnet restore
dotnet run
```

Open `http://localhost:8084/swagger` to confirm it is running (this now happens automatically when
`dotnet run` opens your browser). The frontend calls it at `http://localhost:8084/api/documents` by
default. If you use another port, set `VITE_DOCUMENT_API_URL` to that API URL before starting Vite.

### 6. Use the document workflow

1. Admin opens **Document Types**, adds the document types needed (each tagged Purchase or Claim).
2. Admin creates or edits a policy and checks which document types are required for purchase and
   which are required to file a claim.
3. Customer opens that policy, uploads only its configured purchase documents through the
   step-by-step purchase wizard, and waits for verification.
4. Admin opens **Document Verification**, opens each file, then verifies or rejects it (with a
   reason on rejection — the customer can then replace just that one document).
5. After every configured purchase document is verified, the customer can continue to payment.
6. When filing a claim, the customer sees only the claim-proof list configured on their policy
   (for example, hospital bill or repair estimate), through a similar step-by-step claim wizard.
7. From that same review modal, the admin can optionally click "Analyze with AI" before deciding —
   see "AI Document Analysis service" above.

The service accepts PDF, JPG, PNG, WEBP, HEIC, MP4, and MOV files up to 10 MB, validated by both
their declared content type and their file signature (magic bytes).
