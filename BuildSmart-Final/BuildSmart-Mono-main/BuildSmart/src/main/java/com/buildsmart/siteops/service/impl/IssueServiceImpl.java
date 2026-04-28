package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.exception.ResourceNotFoundException;
import com.buildsmart.siteops.notification.NotificationService;
import com.buildsmart.siteops.util.IdGeneratorUtil;
import com.buildsmart.siteops.util.PaginationUtil;
import com.buildsmart.siteops.dto.IssueRequest;
import com.buildsmart.siteops.dto.IssueResponse;
import com.buildsmart.siteops.dto.IssueUpdateRequest;
import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.entity.Issue;
import com.buildsmart.siteops.enums.IssueSeverity;
import com.buildsmart.siteops.enums.IssueStatus;
import com.buildsmart.siteops.repository.IssueRepository;
import com.buildsmart.siteops.repository.SiteLogRepository;
import com.buildsmart.siteops.service.IssueService;
import com.buildsmart.siteops.validator.IssueValidator;
import com.buildsmart.siteops.validator.ProjectExistenceValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Issue business logic.
 *
 * Construction workflow:
 *  1. Site Engineer reports an issue (linked optionally to a SiteLog).
 *  2. CRITICAL severity → immediate notification to Project Manager + auto-status ESCALATED.
 *  3. HIGH severity → notification to PM.
 *  4. PM assigns the issue to a user and tracks resolution.
 *  5. When resolved, site engineer marks it RESOLVED; PM closes it.
 *  6. Issue severity is immutable after creation (audit trail requirement).
 */
@Service
@RequiredArgsConstructor
public class IssueServiceImpl implements IssueService {

    private final IssueRepository    issueRepository;
    private final SiteLogRepository  siteLogRepository;
    private final IssueValidator     issueValidator;
    private final ProjectExistenceValidator projectExistenceValidator;
    private final NotificationService notificationService;
    private final com.buildsmart.siteops.service.SiteOpsApprovalService approvalService;

    /* ════════════════════════════════════════════════════════════
       CREATE
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public IssueResponse createIssue(IssueRequest request, String reportedBy) {

        if (reportedBy == null || reportedBy.isBlank()) {
            throw new IllegalArgumentException("Authenticated user (reportedBy) is required.");
        }

        issueValidator.validate(request);
        projectExistenceValidator.ensureProjectExists(request.projectId());

        // ── If logId provided, it must exist ────────────────────────────────
        if (request.logId() != null && !request.logId().isBlank()) {
            if (!siteLogRepository.existsById(request.logId())) {
                throw new ResourceNotFoundException(
                        "Site log not found: " + request.logId()
                        + ". If linking to a log, it must exist first.");
            }
        }

        // ── Build entity ─────────────────────────────────────────────────────
        String lastId = issueRepository.findTopByOrderByIssueIdDesc()
                .map(Issue::getIssueId).orElse(null);

        // CRITICAL issues are immediately escalated to avoid them sitting OPEN
        IssueStatus initialStatus = (request.severity() == IssueSeverity.CRITICAL)
                ? IssueStatus.ESCALATED
                : IssueStatus.OPEN;

        Issue issue = new Issue();
        issue.setIssueId(IdGeneratorUtil.nextIssueId(lastId));
        issue.setProjectId(request.projectId());
        issue.setLogId(request.logId());
        issue.setDescription(request.description());
        issue.setSeverity(request.severity());
        issue.setReportedBy(reportedBy);
        issue.setReportedAt(LocalDateTime.now());
        issue.setStatus(initialStatus);
        // assignedTo starts as null — PM assigns later via PATCH /api/issues/{issueId}

        Issue saved = issueRepository.save(issue);

        // ── Generate approval record → PM gets notified ───────────────────
        var approval = approvalService.createApproval(
                com.buildsmart.siteops.enums.ApprovalReferenceType.ISSUE,
                saved.getIssueId(),
                saved.getProjectId(),
                reportedBy,
                0
        );
        saved.setApprovalId(approval.approvalId());
        saved = issueRepository.save(saved);

        // ── Notifications based on severity ──────────────────────────────────
        if (saved.getSeverity() == IssueSeverity.CRITICAL) {
            // CRITICAL: immediate stop-work escalation — notify PM urgently
            notificationService.createNotification(
                    "PM-" + saved.getProjectId(),
                    saved.getIssueId(),
                    saved.getProjectId(),
                    String.format(
                            "CRITICAL ISSUE [%s] reported on project %s by %s. "
                            + "STOP-WORK condition may apply. Immediate action required! "
                            + "Description: %s",
                            saved.getIssueId(),
                            saved.getProjectId(),
                            saved.getReportedBy(),
                            truncate(saved.getDescription(), 200))
            );
        } else if (saved.getSeverity() == IssueSeverity.HIGH) {
            // HIGH: notify PM — address within the day
            notificationService.createNotification(
                    "PM-" + saved.getProjectId(),
                    saved.getIssueId(),
                    saved.getProjectId(),
                    String.format(
                            "⚠️ HIGH severity issue [%s] reported on project %s by %s. "
                            + "Please address within 24 hours. Description: %s",
                            saved.getIssueId(),
                            saved.getProjectId(),
                            saved.getReportedBy(),
                            truncate(saved.getDescription(), 200))
            );
        } else {
            // LOW / MEDIUM: notify PM as an FYI
            notificationService.createNotification(
                    "PM-" + saved.getProjectId(),
                    saved.getIssueId(),
                    saved.getProjectId(),
                    String.format(
                            "New %s issue [%s] reported on project %s. Description: %s",
                            saved.getSeverity(),
                            saved.getIssueId(),
                            saved.getProjectId(),
                            truncate(saved.getDescription(), 150))
            );
        }

        return toResponse(saved);
    }

    /* ════════════════════════════════════════════════════════════
       READ
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional(readOnly = true)
    public IssueResponse getIssueById(String issueId) {
        return toResponse(find(issueId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByProject(String projectId) {
        projectExistenceValidator.ensureProjectExists(projectId);
        return issueRepository.findByProjectIdOrderByReportedAtDesc(projectId)
                .stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByProjectAndStatus(String projectId, IssueStatus status) {
        projectExistenceValidator.ensureProjectExists(projectId);
        List<IssueResponse> results = issueRepository.findByProjectIdAndStatus(projectId, status)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No issues found for project " + projectId + " with status: " + status);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByProjectAndSeverity(String projectId, IssueSeverity severity) {
        projectExistenceValidator.ensureProjectExists(projectId);
        List<IssueResponse> results = issueRepository.findByProjectIdAndSeverity(projectId, severity)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No issues found for project " + projectId + " with severity: " + severity);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByProjectAndReporter(String projectId, String reportedBy) {
        projectExistenceValidator.ensureProjectExists(projectId);
        List<IssueResponse> results = issueRepository.findByProjectIdAndReportedBy(projectId, reportedBy)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No issues found for project " + projectId + " reported by user: " + reportedBy);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByLogId(String logId) {
        // Validate logId exists first
        if (!siteLogRepository.existsById(logId)) {
            throw new ResourceNotFoundException("Site log not found: " + logId);
        }
        List<IssueResponse> results = issueRepository.findByLogId(logId)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException("No issues found for site log: " + logId);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<IssueResponse> getIssuesByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<Issue> page = issueRepository.findByProjectId(projectId, pageable);
        
        List<IssueResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<IssueResponse>builder()
                .content(responses)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .isLastPage(page.isLast())
                .sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<IssueResponse> getIssuesByProjectAndStatusPaginated(
            String projectId, IssueStatus status, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<Issue> page = issueRepository.findByProjectIdAndStatus(projectId, status, pageable);

        if (page.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No issues found for project " + projectId + " with status: " + status);
        }
        
        List<IssueResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<IssueResponse>builder()
                .content(responses)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .isLastPage(page.isLast())
                .sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<IssueResponse> getIssuesByProjectAndSeverityPaginated(
            String projectId, IssueSeverity severity, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<Issue> page = issueRepository.findByProjectIdAndSeverity(projectId, severity, pageable);

        if (page.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No issues found for project " + projectId + " with severity: " + severity);
        }
        
        List<IssueResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<IssueResponse>builder()
                .content(responses)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .isLastPage(page.isLast())
                .sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<IssueResponse> getIssuesByProjectAndReporterPaginated(
            String projectId, String reportedBy, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<Issue> page = issueRepository.findByProjectIdAndReportedBy(projectId, reportedBy, pageable);
        
        List<IssueResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<IssueResponse>builder()
                .content(responses)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .isLastPage(page.isLast())
                .sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    /* ════════════════════════════════════════════════════════════
       UPDATE (PM only)
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public IssueResponse updateIssue(String issueId, IssueUpdateRequest request) {
        Issue issue = find(issueId);

        if (request.description() != null && !request.description().isBlank()) {
            issue.setDescription(request.description());
        }
        if (request.status() != null) {
            issue.setStatus(request.status());
            if (request.status() == IssueStatus.RESOLVED || request.status() == IssueStatus.CLOSED) {
                issue.setResolvedAt(LocalDateTime.now());
            }
        }
        if (request.assignedTo() != null) {
            issue.setAssignedTo(request.assignedTo());
            // Auto-progress to IN_PROGRESS when PM assigns someone
            if (issue.getStatus() == IssueStatus.OPEN || issue.getStatus() == IssueStatus.ESCALATED) {
                issue.setStatus(IssueStatus.IN_PROGRESS);
            }
        }
        if (request.resolutionNotes() != null) {
            issue.setResolutionNotes(request.resolutionNotes());
        }

        Issue saved = issueRepository.save(issue);

        // Notify the original reporter about the update
        notificationService.createNotification(
                saved.getReportedBy(),
                saved.getIssueId(),
                saved.getProjectId(),
                String.format("Issue [%s] has been updated. Status: %s.", saved.getIssueId(), saved.getStatus())
        );

        return toResponse(saved);
    }

    /* ════════════════════════════════════════════════════════════
       HELPERS
       ════════════════════════════════════════════════════════════ */

    private Issue find(String issueId) {
        return issueRepository.findById(issueId)
                .orElseThrow(() -> new ResourceNotFoundException("Issue not found: " + issueId));
    }


    private IssueResponse toResponse(Issue i) {
        return new IssueResponse(
                i.getIssueId(),
                i.getProjectId(),
                i.getLogId(),
                i.getDescription(),
                i.getSeverity(),
                i.getReportedBy(),
                i.getReportedAt(),
                i.getStatus(),
                i.getAssignedTo(),
                i.getResolutionNotes(),
                i.getResolvedAt(),
                i.getApprovalId()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
