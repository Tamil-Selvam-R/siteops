package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.client.ProjectManagerClient;
import com.buildsmart.siteops.client.dto.ProjectDto;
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
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class IssueServiceImpl implements IssueService {

    private final IssueRepository     issueRepository;
    private final SiteLogRepository   siteLogRepository;
    private final IssueValidator      issueValidator;
    private final NotificationService notificationService;
    private final ProjectManagerClient projectManagerClient;

    /* ════════════════════════════════════════════════════════════
       CREATE
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public IssueResponse createIssue(IssueRequest request, String reportedBy, String authorization) {

        if (reportedBy == null || reportedBy.isBlank()) {
            throw new IllegalArgumentException("Authenticated user (reportedBy) is required.");
        }

        issueValidator.validate(request);

        // ── Validate project exists in PM + check that today is within project dates ──
        validateProjectForIssue(request.projectId(), authorization);

        // ── logId is required — validate it exists and belongs to the same project ──
        var siteLog = siteLogRepository.findById(request.logId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Site log not found: '" + request.logId() + "'. "
                        + "You can only report an issue against an existing site log."));

        if (!siteLog.getProjectId().equals(request.projectId())) {
            throw new IllegalArgumentException(
                    "Project ID mismatch: site log '" + request.logId()
                    + "' belongs to project '" + siteLog.getProjectId()
                    + "', but you submitted project '" + request.projectId() + "'. "
                    + "The issue projectId must match the site log's project.");
        }

        // ── Build entity ─────────────────────────────────────────────────────
        String lastId = issueRepository.findTopByOrderByIssueIdDesc()
                .map(Issue::getIssueId).orElse(null);

        String lastApprovalId = issueRepository.findTopByApprovalIdNotNullOrderByApprovalIdDesc()
                .map(Issue::getApprovalId).orElse(null);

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
        issue.setApprovalId(IdGeneratorUtil.nextApprovalId(lastApprovalId));

        // ── Optional resource request ─────────────────────────────────────
        if (request.resourceType() != null
                || request.resourceDescription() != null
                || request.resourceFromDate() != null
                || request.resourceToDate() != null) {
            if (request.resourceType() == null)
                throw new IllegalArgumentException("resourceType is required when requesting resources (LABOR or EQUIPMENT).");
            if (request.resourceDescription() == null || request.resourceDescription().isBlank())
                throw new IllegalArgumentException(
                        "resourceDescription is required — describe what you need, e.g. 'Crane for moving ceiling slabs' or '6 labourers for slab flooring'.");
            if (request.resourceFromDate() == null)
                throw new IllegalArgumentException("resourceFromDate is required when requesting resources.");
            if (request.resourceToDate() == null)
                throw new IllegalArgumentException("resourceToDate is required when requesting resources.");
            if (request.resourceToDate().isBefore(request.resourceFromDate()))
                throw new IllegalArgumentException("resourceToDate must be on or after resourceFromDate.");
            issue.setResourceType(request.resourceType());
            issue.setResourceDescription(request.resourceDescription());
            issue.setResourceFromDate(request.resourceFromDate());
            issue.setResourceToDate(request.resourceToDate());
        }

        Issue saved = issueRepository.save(issue);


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

        // ── Also notify PM module via Feign (fire-and-forget) ────────────────
        notifyPMIssueSubmitted(saved, authorization);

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
        return issueRepository.findByProjectIdOrderByReportedAtDesc(projectId)
                .stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueResponse> getIssuesByProjectAndStatus(String projectId, IssueStatus status) {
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
                i.getApprovalId(),
                i.getResourceType(),
                i.getResourceDescription(),
                i.getResourceFromDate(),
                i.getResourceToDate()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    private void notifyPMIssueSubmitted(Issue saved, String authorization) {
        try {
            projectManagerClient.notifyPMIssueSubmitted(
                    new ProjectManagerClient.IssueNotificationPayload(
                            saved.getIssueId(),
                            saved.getProjectId(),
                            saved.getLogId(),
                            saved.getReportedBy(),
                            saved.getSeverity().name(),
                            truncate(saved.getDescription(), 200),
                            saved.getApprovalId()
                    ), authorization);
        } catch (Exception e) {
            log.warn("PM Feign notification for issue '{}' could not be sent: {}",
                    saved.getIssueId(), e.getMessage());
            // Non-blocking — issue is already saved.
        }
    }

    /**
     * Calls PM to validate the project exists and that today's date falls
     * within the project's start–end window.
     */
    private void validateProjectForIssue(String projectId, String authorization) {
        ProjectDto project;
        try {
            project = projectManagerClient.getProject(projectId, authorization);
            // Resilience4j fallback returns null when PM is unreachable
            if (project == null) {
                throw new IllegalStateException(
                        "Unable to reach the Project Manager service to validate project '" + projectId
                        + "'. Please ensure the PM service is running and try again.");
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (FeignException.NotFound e) {
            throw new ResourceNotFoundException(
                    "Project '" + projectId + "' does not exist in the Project Manager system. "
                    + "Make sure the PM has created this project before reporting an issue.");
        } catch (FeignException e) {
            log.warn("Could not reach Project Manager service to validate project '{}': {}", projectId, e.getMessage());
            throw new IllegalStateException(
                    "Unable to reach the Project Manager service to validate project '" + projectId
                    + "'. Please try again in a moment.");
        }
        LocalDate today = LocalDate.now();
        if (today.isBefore(project.startDate())) {
            throw new IllegalArgumentException(
                    "Project '" + projectId + "' has not started yet (start date: " + project.startDate() + "). "
                    + "Issues can only be reported during the project's active period.");
        }
        if (today.isAfter(project.endDate())) {
            throw new IllegalArgumentException(
                    "Project '" + projectId + "' has ended (end date: " + project.endDate() + "). "
                    + "Issues can only be reported during the project's active period.");
        }
    }
}
