# Frontend Development Prompt for SiteOps Module

Use this prompt with an AI code generation tool (such as GitHub Copilot, GPT-4, or similar) to generate a complete frontend for the SiteOps backend module described below. The generated frontend should be fully functional and cover all features, pages, and API integrations described.

---

**Prompt:**

I have a backend Java Spring Boot module for a **Site Operations (SiteOps)** system built for a construction management platform called **BuildSmart**. The backend is organized as follows:

- Application name: `siteops-service`
- Main package: `com.buildsmart.siteops`
- Key sub-packages:
  - `controller`: API endpoints for Site Logs, Issues, and Resource Requests.
  - `dto`: Request/response records for all features.
  - `entity`: JPA entities — `SiteLog`, `SiteLogPhotoUpload`, `Issue`, `ResourceRequestEntity`.
  - `enums`: `IssueSeverity`, `IssueStatus`, `ResourceRequestStatus`, `ResourceType`.
  - `service`, `repository`, `security`, `notification`, `validator`: Standard Spring layers.

---

## Enums Reference

```
IssueSeverity:        LOW, MEDIUM, HIGH, CRITICAL
IssueStatus:          OPEN, IN_PROGRESS, RESOLVED, CLOSED, ESCALATED
ResourceRequestStatus: PENDING, APPROVED, REJECTED, RELEASED, CANCELLED
ResourceType:         LABOUR, EQUIPMENT
```

**Enum Meanings:**
- `IssueSeverity.CRITICAL` = Stop-work condition — auto-sets issue status to `ESCALATED` immediately on creation.
- `IssueSeverity.HIGH` = Significant risk — address immediately.
- `IssueStatus.ESCALATED` = Escalated to Project Manager / Safety Officer. Auto-assigned for CRITICAL issues.
- `ResourceRequestStatus.PENDING → APPROVED` = PM approves → auto-creates an allocation.
- `ResourceRequestStatus.APPROVED → RELEASED` = PM marks work done.

---

## All REST API Endpoints

### 📋 Site Log Controller — `/api/sitelogs` (JWT Required)

> **⚠️ Critical 2-Step Flow:** Create the site log first, then upload photo for that specific `logId`.

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | `/api/sitelogs` | **Step 1:** Create site log details first (application/json). |
| POST | `/api/sitelogs/{logId}/photo-upload` | **Step 2:** Upload JPEG photo for that created log (multipart/form-data). |
| GET | `/api/sitelogs/{logId}` | Get a single site log by ID |
| GET | `/api/sitelogs?projectId=...` | Get all site logs for a project |
| GET | `/api/sitelogs?projectId=...&from=YYYY-MM-DD&to=YYYY-MM-DD` | Get logs within a date range |
| GET | `/api/sitelogs/paginated/list?projectId=...` | Get paginated site logs for a project |
| GET | `/api/sitelogs/paginated/date-range?projectId=...&from=...&to=...` | Get paginated logs within a date range |
| GET | `/api/sitelogs/by-date?projectId=...&date=YYYY-MM-DD` | Get log for a specific date |
| GET | `/api/sitelogs/latest/{projectId}` | Get the latest site log for a project |

#### Site Log — Request/Response Payloads:

**POST `/api/sitelogs/{logId}/photo-upload`** — multipart/form-data:
- `photo` (file, JPEG image)
- Header: `Authorization: Bearer <token>`

Response:
```json
{
  "logId": "LOGBS001",
  "projectId": "PROJ001",
  "photoUrl": "3f4a...-site-photo.jpg",
  "uploadedAt": "2026-04-22T10:30:00"
}
```

**POST `/api/sitelogs`** — application/json:
```json
{
  "projectId": "PROJ001",
  "logDate": "2026-04-22",
  "activities": "Completed foundation work on Block A. Workers installed formwork for columns 1-8. Safety briefing was conducted in the morning for all 45 workers on site.",
  "issuesSummary": "Minor delay due to late material delivery. No safety incidents reported.",
  "progressPercent": 35.50
}
```
- `activities`: **20–50 words** (validated)
- `submittedBy` is auto-resolved from the JWT token (do NOT send in request)

Response (`SiteLogResponse`):
```json
{
  "logId": "LOGBS001",
  "projectId": "PROJ001",
  "logDate": "2026-04-22",
  "activities": "...",
  "issuesSummary": "...",
  "progressPercent": 35.50,
  "submittedBy": "SE001",
  "submittedAt": "2026-04-22T09:00:00",
  "reviewedBy": null,
  "reviewedAt": null,
  "reviewerComments": null,
  "photoUrl": "https://..."
}
```

**Paginated Query Params** (for `/paginated/list` and `/paginated/date-range`):
- `pageNumber` (default: 0), `pageSize` (default: 10)
- `sortBy`: `logDate`, `submittedAt`, `progressPercent`, `projectId`, `logId` (default: `logDate`)
- `sortDirection`: `ASC` or `DESC` (default: `DESC`)

Paginated Response shape:
```json
{
  "content": [...],
  "pageNumber": 0,
  "pageSize": 10,
  "totalElements": 45,
  "totalPages": 5,
  "last": false
}
```

---

### 🚨 Issue Controller — `/api/issues` (JWT Required)

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | `/api/issues` | Report a new issue (reportedBy from JWT) |
| GET | `/api/issues/{issueId}` | Get a single issue by ID |
| GET | `/api/issues?projectId=...` | Get all issues for a project |
| GET | `/api/issues?projectId=...&status=OPEN` | Filter by status |
| GET | `/api/issues?projectId=...&severity=HIGH` | Filter by severity |
| GET | `/api/issues?projectId=...&reportedBy=SE001` | Filter by reporter |
| GET | `/api/issues/paginated/list?projectId=...` | Get paginated issues |
| GET | `/api/issues/paginated/by-status?projectId=...&status=...` | Paginated by status |
| GET | `/api/issues/paginated/by-severity?projectId=...&severity=...` | Paginated by severity |
| GET | `/api/issues/paginated/by-reporter?projectId=...&reportedBy=...` | Paginated by reporter |
| GET | `/api/issues/by-log/{logId}` | Get all issues linked to a site log |

#### Issue — Request/Response Payloads:

**POST `/api/issues`** — Body:
```json
{
  "projectId": "PROJ001",
  "logId": "LOGBS001",
  "description": "Scaffolding on Block B level 3 is not secured properly. Several joints are loose and pose a fall risk. Immediate inspection and re-securing is required before workers can continue.",
  "severity": "HIGH"
}
```
- `description`: **20–50 words** (validated)
- `logId`: optional — links issue to a site log
- `assignedTo` is NOT accepted at creation (PM assigns later via update)
- `reportedBy` is auto-resolved from JWT

Response (`IssueResponse`):
```json
{
  "issueId": "ISSUE001",
  "projectId": "PROJ001",
  "logId": "LOGBS001",
  "description": "...",
  "severity": "HIGH",
  "reportedBy": "SE001",
  "reportedAt": "2026-04-22T09:15:00",
  "status": "OPEN",
  "assignedTo": null,
  "resolutionNotes": null,
  "resolvedAt": null
}
```

**Paginated Query Params** (for all `/paginated/` issue endpoints):
- `pageNumber`, `pageSize`, `sortDirection`
- `sortBy`: `reportedAt`, `severity`, `status`, `projectId`, `issueId`, `resolvedAt` (default: `reportedAt`)

---

### 🏗️ Resource Request Controller — `/api/resource-requests` (JWT Required)

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | `/api/resource-requests` | Create a new resource request (SE → PM) |
| GET | `/api/resource-requests/{requestId}` | Get a specific request |
| GET | `/api/resource-requests/project/{projectId}` | Get all requests for a project |
| GET | `/api/resource-requests/paginated/project/{projectId}` | Paginated requests for a project |
| GET | `/api/resource-requests/project/{projectId}/pending` | Get only PENDING requests |
| GET | `/api/resource-requests/paginated/project/{projectId}/pending` | Paginated pending requests |
| GET | `/api/resource-requests/by-engineer/{requestedBy}` | Get requests by a specific engineer |
| GET | `/api/resource-requests/paginated/by-engineer/{requestedBy}` | Paginated by engineer |
| GET | `/api/resource-requests/by-log/{logId}` | Get requests linked to a site log |
| GET | `/api/resource-requests/paginated/by-log/{logId}` | Paginated by log |
| POST | `/api/resource-requests/{requestId}/approve` | PM approves (assigns a resourceId) |
| POST | `/api/resource-requests/{requestId}/reject` | PM rejects (with reason) |
| POST | `/api/resource-requests/{requestId}/release?actionedBy=PM001` | PM releases approved allocation |
| POST | `/api/resource-requests/{requestId}/cancel?cancelledBy=SE001` | SE cancels their own pending request |

#### Resource Request — Request/Response Payloads:

**POST `/api/resource-requests`** — Body:
```json
{
  "projectId": "PROJ001",
  "logId": "LOGBS001",
  "resourceType": "EQUIPMENT",
  "requirementDescription": "Need tower crane for lifting prefab slabs on Block B levels 4 through 6. Required for approximately 15 days starting next week.",
  "requiredFrom": "2026-04-25",
  "requiredUntil": "2026-05-10"
}
```
- `requirementDescription`: **20–50 words** (validated)
- `logId`: optional
- `requiredUntil`: optional
- `requestedBy` auto-resolved from JWT

**POST `/api/resource-requests/{requestId}/approve`** — Body:
```json
{ "actionedBy": "PM001", "resourceId": "RESBS003" }
```

**POST `/api/resource-requests/{requestId}/reject`** — Body:
```json
{ "actionedBy": "PM001", "rejectionReason": "No equipment available in this date range." }
```

Response (`ResourceRequestResponse`):
```json
{
  "requestId": "REQBS001",
  "projectId": "PROJ001",
  "requestedBy": "SE001",
  "logId": "LOGBS001",
  "resourceType": "EQUIPMENT",
  "resourceId": "RESBS003",
  "requirementDescription": "...",
  "requiredFrom": "2026-04-25",
  "requiredUntil": "2026-05-10",
  "status": "PENDING",
  "rejectionReason": null,
  "allocationId": null,
  "requestedAt": "2026-04-22T10:00:00",
  "actionedAt": null,
  "actionedBy": null
}
```

**Paginated Query Params:**
- `pageNumber`, `pageSize`, `sortDirection`
- `sortBy`: `requestedAt`, `requiredFrom`, `requiredUntil`, `status`, `projectId`, `requestId` (default: `requestedAt`)

---


## Requirements for the Frontend

### 1. Pages / Views to Implement

#### Site Engineer Views
- **Dashboard** — Summary cards: total site logs, open issues, pending resource requests
- **Daily Site Log List** — Paginated table of all logs for a project, with date filter
- **Create Site Log Page** — 2-step form:
  1. Submit log details (projectId, logDate, activities, issuesSummary, progressPercent)
  2. Upload photo (JPEG) for returned `logId`
- **Site Log Detail View** — View full log with photo, review status, reviewer comments
- **Issue List Page** — Paginated table with filter by status, severity, reporter
- **Report Issue Page** — Form: projectId, logId (optional), description (20–50 words), severity dropdown
- **Resource Request List Page** — Paginated list with filter by status
- **Create Resource Request Page** — Form: projectId, logId (optional), resourceType (LABOUR/EQUIPMENT), requirementDescription (20–50 words), requiredFrom, requiredUntil

#### Project Manager Views
- **PM Dashboard** — Pending resource requests, open CRITICAL/HIGH issues, latest site logs across projects
- **All Site Logs View** — Read-only view of all site logs for a project (PM cannot review/comment — no backend endpoint available yet)
- **Resource Request Approval Page** — List of PENDING requests; approve (enter resourceId) or reject (enter reason)
- **All Issues View** — Full issue list across project filtered by status/severity (PM can view but cannot assign — no backend endpoint available yet)
- **Release Resource Requests** — Manage APPROVED requests (Release action)

#### Shared Pages
- **Login Page** — Uses IAM service at `http://localhost:8082/api/auth/login`
- **Error Pages** — 401, 403, 404, 500

---

### 2. Authentication Flow

- Authentication is handled by the **IAM service at `http://localhost:8082`** (NOT the SiteOps service).
- After login, store the JWT token and user info (`userId`, `name`, `role`) in localStorage/state.
- Attach `Authorization: Bearer <token>` header to every API call to SiteOps (`http://localhost:8087`).
- The `submittedBy`, `reportedBy`, and `requestedBy` fields are auto-extracted from the JWT on the backend — **do NOT include them in request bodies**.
- Token is validated against the IAM service by the SiteOps backend on each request.

---

### 3. UI/UX Requirements

- **Modern, responsive design** using **Bootstrap 5** for all layout and components.
- **Role-based navigation**: Site Engineers see log/issue/request creation; Project Managers see review/approval actions.
- **2-step site log creation flow**: Show a progress stepper (Step 1: Fill Details → Step 2: Upload Photo). Enable Step 2 only after `logId` is returned from create API.
- **Word count indicator** on `activities` and `description` fields (must be 20–50 words — show live count).
- **Progress bar / circle** for `progressPercent` field (0–100).
- **Severity badges** with color coding:
  - `CRITICAL` → red (🔴)
  - `HIGH` → orange (🟠)
  - `MEDIUM` → yellow (🟡)
  - `LOW` → green (🟢)
- **Status badges** with color coding:
  - Issue: `OPEN` → blue, `IN_PROGRESS` → yellow, `RESOLVED` → teal, `CLOSED` → grey, `ESCALATED` → red
  - Resource Request: `PENDING` → yellow, `APPROVED` → green, `REJECTED` → red, `RELEASED` → grey, `CANCELLED` → grey
  - Site Log reviewed indicator: if `reviewedBy` is `null` → show **"Pending Review"** (yellow badge); if not null → show **"Reviewed"** (green badge)
- **Modals/dialogs** for approve (enter resourceId) and reject (enter rejection reason).
- **Toasts/snackbars** for all API success/error feedback.
- **Loading spinners** during all API calls.
- **Paginated tables** with page size selector and prev/next navigation.
- **Date pickers** for `logDate`, `requiredFrom`, `requiredUntil`, and date-range filters.

---

### 4. State Management

Use **Redux Toolkit** or **React Context API** to manage:
- **Auth state**: `token`, `userId`, `name`, `role`, `isAuthenticated`
- **Site Logs state**: list, pagination, current log, pendingPhotoLogId, loading/error
- **Issues state**: list, pagination, filters, loading/error
- **Resource Requests state**: list, pagination, filters, loading/error

---

### 5. API Service Layer

Create a centralized API service/client (e.g., Axios) with:
- **SiteOps base URL**: `http://localhost:8087`
- **IAM base URL**: `http://localhost:8082` (for login only)
- Auto-attach `Authorization: Bearer <token>` header for authenticated requests
- Global error interceptor — redirect to login on 401, show toast on 4xx/5xx errors

---

### 6. Role-Based Access Control

| Feature | SITE_ENGINEER | PROJECT_MANAGER | ADMIN |
|---------|--------------|-----------------|-------|
| Create site log | ✅ | ❌ | ❌ |
| View site logs | ✅ | ✅ | ✅ |
| Review site log (backend endpoint not yet available) | ❌ | ⏳ | ❌ |
| Report issues | ✅ | ❌ | ❌ |
| View issues | ✅ | ✅ | ✅ |
| Assign issue / update status (backend endpoint not yet available) | ❌ | ⏳ | ❌ |
| Create resource request | ✅ | ❌ | ❌ |
| Approve / Reject resource request | ❌ | ✅ | ❌ |
| Cancel own resource request | ✅ | ❌ | ❌ |
| Release approved resource request | ❌ | ✅ | ❌ |

---

### 7. Key Business Rules to Enforce in UI

- **Site log `activities` and issue `description` must be 20–50 words** — show a live word counter; disable submit if out of range.
- **CRITICAL severity issues are automatically set to `ESCALATED` status** on creation — do NOT show `OPEN` as the initial status for CRITICAL issues in the UI.
- **Progress percent can never decrease**: if the latest log for a project has `progressPercent = 40`, the new log must be ≥ 40. Show an inline validation error if the user enters a lower value.
- **One log per project per day**: The backend enforces this (`DuplicateResourceException`). Show a friendly error: *"A site log already exists for this project on [date]. Please select a different date."*
- **`assignedTo` cannot be set at issue creation** — only PM can assign via update.
- **Resource request `requiredFrom` must be today or a future date** — disable past dates in the date picker.
- **`resourceId` is required on approval** — PM must enter a valid resource ID from the resource module.
- **Only PENDING requests can be approved/rejected**; only APPROVED requests can be released.
- **Only PENDING requests can be cancelled** (by the SE who created them).
- **Upload token expires after 60 minutes** — show expiry time after photo upload and warn the user if it has expired before submitting the log form.

---

### 8. TypeScript Interfaces

```typescript
// Enums
type IssueSeverity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
type IssueStatus = 'OPEN' | 'IN_PROGRESS' | 'RESOLVED' | 'CLOSED' | 'ESCALATED';
type ResourceRequestStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'RELEASED' | 'CANCELLED';
type ResourceType = 'LABOUR' | 'EQUIPMENT';

// Site Log
interface SiteLogResponse {
  logId: string;
  projectId: string;
  logDate: string;           // YYYY-MM-DD
  activities: string;
  issuesSummary: string;
  progressPercent: number;
  submittedBy: string;
  submittedAt: string;       // ISO datetime
  reviewedBy: string | null;
  reviewedAt: string | null;
  reviewerComments: string | null;
  photoUrl: string;
}

interface SiteLogRequest {
  projectId: string;
  logDate: string;
  activities: string;
  issuesSummary: string;
  progressPercent: number;
}

interface SiteLogPhotoUploadResponse {
  logId: string;
  projectId: string;
  photoUrl: string;
  uploadedAt: string;
}

// Issue
interface IssueResponse {
  issueId: string;
  projectId: string;
  logId: string | null;
  description: string;
  severity: IssueSeverity;
  reportedBy: string;
  reportedAt: string;
  status: IssueStatus;
  assignedTo: string | null;
  resolutionNotes: string | null;
  resolvedAt: string | null;
}

// Resource Request
interface ResourceRequestResponse {
  requestId: string;
  projectId: string;
  requestedBy: string;
  logId: string | null;
  resourceType: ResourceType;
  resourceId: string | null;
  requirementDescription: string;
  requiredFrom: string;
  requiredUntil: string | null;
  status: ResourceRequestStatus;
  rejectionReason: string | null;
  allocationId: string | null;
  requestedAt: string;
  actionedAt: string | null;
  actionedBy: string | null;
}


// Pagination
interface PaginatedResponse<T> {
  content: T[];
  pageNumber: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
}
```

---

### 9. Technical Instructions

- Generate all necessary frontend code: routing, API service layer, components, pages, state management.
- **Tech Stack (fixed — do not change):**
  - **React v18** (functional components, hooks)
  - **TypeScript** (strict typing throughout)
  - **Bootstrap 5** (for all layout, components, and styling — use Bootstrap classes, not custom CSS frameworks)
- Use **React Router v6** for routing.
- Use **Axios** for all HTTP calls.
- Structure the project as: `pages/`, `components/`, `services/`, `store/`, `hooks/`, `types/`.
- Use Bootstrap 5 components for: tables (`table table-striped`), modals (`modal`), badges (`badge`), buttons (`btn`), forms (`form-control`), alerts (`alert`), cards (`card`), and spinners (`spinner-border`).
- For the photo upload in site log creation, use `FormData` with `Content-Type: multipart/form-data`.
- For the site log JSON creation, use `Content-Type: application/json`.
- Handle error responses from the backend's `GlobalExceptionHandler` — errors come as standard HTTP status codes with a message body.

