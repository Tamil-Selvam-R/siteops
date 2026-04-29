package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.client.ProjectManagerClient;
import com.buildsmart.siteops.client.dto.ProjectDto;
import com.buildsmart.siteops.exception.DuplicateResourceException;
import com.buildsmart.siteops.exception.ResourceNotFoundException;
import com.buildsmart.siteops.notification.NotificationService;
import com.buildsmart.siteops.util.IdGeneratorUtil;
import com.buildsmart.siteops.util.PaginationUtil;
import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.dto.SiteLogPhotoUploadResponse;
import com.buildsmart.siteops.dto.SiteLogRequest;
import com.buildsmart.siteops.dto.SiteLogResponse;
import com.buildsmart.siteops.entity.SiteLog;
import com.buildsmart.siteops.repository.SiteLogRepository;
import com.buildsmart.siteops.service.SiteLogService;
import com.buildsmart.siteops.validator.SiteLogValidator;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SiteLogServiceImpl implements SiteLogService {

    private final SiteLogRepository   siteLogRepository;
    private final SiteLogValidator    siteLogValidator;
    private final NotificationService notificationService;
    private final ProjectManagerClient projectManagerClient;

    @Value("${app.upload.dir:uploads/sitelogs/}")
    private String uploadDir;

    /* ============================================================
       PHOTO UPLOAD
       ============================================================ */

    @Override
    @Transactional
    public SiteLogPhotoUploadResponse uploadSiteLogPhoto(String logId, MultipartFile photo, String uploadedBy) {
        if (logId == null || logId.isBlank())
            throw new IllegalArgumentException("logId is required for photo upload.");
        if (uploadedBy == null || uploadedBy.isBlank())
            throw new IllegalArgumentException("Authenticated user (uploadedBy) is required.");

        SiteLog log = find(logId);
        if (!uploadedBy.equals(log.getSubmittedBy()))
            throw new IllegalArgumentException("Only the site engineer who created the log can upload its photo.");
        if (log.getPhotoUrl() != null && !log.getPhotoUrl().isBlank())
            throw new DuplicateResourceException("Photo already attached for site log: " + logId);

        validatePhoto(photo);
        log.setPhotoUrl(savePhoto(photo));
        SiteLog saved = siteLogRepository.save(log);
        return new SiteLogPhotoUploadResponse(
                saved.getLogId(), saved.getProjectId(), saved.getPhotoUrl(), LocalDateTime.now());
    }

    /* ============================================================
       CREATE
       ============================================================ */

    @Override
    @Transactional
    public SiteLogResponse createSiteLog(SiteLogRequest request, String submittedBy, String authorization) {
        if (submittedBy == null || submittedBy.isBlank())
            throw new IllegalArgumentException("Authenticated user (submittedBy) is required.");

        siteLogValidator.validate(request);

        // request.logDate() is already validated to be today by SiteLogValidator.
        LocalDate logDate = request.logDate();

        // ── Validate project exists in PM + check date boundaries ──────────
        ProjectDto project = fetchProjectOrThrow(request.projectId(), authorization);
        validateLogDateWithinProject(logDate, project);

        if (siteLogRepository.existsByProjectIdAndLogDate(request.projectId(), logDate)) {
            throw new DuplicateResourceException(
                    "A site log already exists for project " + request.projectId()
                    + " on " + logDate + ". Only one site log per project per day is allowed.");
        }

        siteLogRepository.findTopByProjectIdOrderByLogDateDesc(request.projectId())
                .ifPresent(prev -> {
                    if (request.progressPercent().compareTo(prev.getProgressPercent()) < 0) {
                        throw new IllegalArgumentException(
                                "Progress percent (" + request.progressPercent()
                                + "%) cannot be less than the previous log (" + prev.getProgressPercent()
                                + "%). Construction progress is cumulative.");
                    }
                });

        // ── Generate IDs ─────────────────────────────────────────────────
        String lastLogId = siteLogRepository.findTopByOrderByLogIdDesc()
                .map(SiteLog::getLogId).orElse(null);
        String lastApprovalId = siteLogRepository.findTopByApprovalIdNotNullOrderByApprovalIdDesc()
                .map(SiteLog::getApprovalId).orElse(null);

        SiteLog log = new SiteLog();
        log.setLogId(IdGeneratorUtil.nextSiteLogId(lastLogId));
        log.setProjectId(request.projectId());
        log.setLogDate(logDate);
        log.setActivities(request.activities());
        log.setIssuesSummary(request.issuesSummary());
        log.setProgressPercent(request.progressPercent());
        log.setSubmittedBy(submittedBy);
        log.setSubmittedAt(LocalDateTime.now());
        log.setPhotoUrl(null);
        log.setApprovalId(IdGeneratorUtil.nextApprovalId(lastApprovalId));

        SiteLog saved = siteLogRepository.save(log);

        // ── Notify PM via Feign (fire-and-forget; log on failure) ─────────
        notifyPMSiteLogSubmitted(saved, submittedBy, request.activities(), authorization);

        return toResponse(saved);
    }

    /* ============================================================
       READ
       ============================================================ */

    @Override
    @Transactional(readOnly = true)
    public SiteLogResponse getSiteLogById(String logId) {
        return toResponse(find(logId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SiteLogResponse> getSiteLogsByProject(String projectId) {
        if (projectId == null || projectId.isBlank())
            throw new IllegalArgumentException("projectId is required.");
        return siteLogRepository.findByProjectIdOrderByLogDateDesc(projectId)
                .stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SiteLogResponse> getSiteLogsByProjectAndDateRange(
            String projectId, LocalDate from, LocalDate to) {
        if (projectId == null || projectId.isBlank())
            throw new IllegalArgumentException("projectId is required.");
        if (from == null || to == null)
            throw new IllegalArgumentException("Both 'from' and 'to' dates are required.");
        if (to.isBefore(from))
            throw new IllegalArgumentException("'to' date must be on or after 'from' date.");

        List<SiteLogResponse> result = siteLogRepository
                .findByProjectIdAndLogDateBetweenOrderByLogDateDesc(projectId, from, to)
                .stream().map(this::toResponse).toList();

        if (result.isEmpty())
            throw new ResourceNotFoundException(
                    "No site log exists for project " + projectId
                    + " in date range " + from + " to " + to + ".");
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public SiteLogResponse getSiteLogByProjectAndDate(String projectId, LocalDate date) {
        return toResponse(
                siteLogRepository.findByProjectIdAndLogDate(projectId, date)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "No site log found for project " + projectId + " on " + date)));
    }

    @Override
    @Transactional(readOnly = true)
    public SiteLogResponse getLatestSiteLog(String projectId) {
        if (projectId == null || projectId.isBlank())
            throw new IllegalArgumentException("projectId is required.");
        return toResponse(
                siteLogRepository.findTopByProjectIdOrderByLogDateDesc(projectId)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "No site logs found for project: " + projectId)));
    }

    /* ============================================================
       PAGINATED
       ============================================================ */

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<SiteLogResponse> getSiteLogsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection) {

        if (projectId == null || projectId.isBlank())
            throw new IllegalArgumentException("projectId is required.");

        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<SiteLog> page = siteLogRepository.findByProjectId(projectId, pageable);
        if (page.isEmpty())
            throw new ResourceNotFoundException("No site logs found for project: " + projectId);

        return PaginatedResponse.<SiteLogResponse>builder()
                .content(page.getContent().stream().map(this::toResponse).toList())
                .pageNumber(page.getNumber()).pageSize(page.getSize())
                .totalElements(page.getTotalElements()).totalPages(page.getTotalPages())
                .isLastPage(page.isLast()).sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<SiteLogResponse> getSiteLogsByProjectAndDateRangePaginated(
            String projectId, LocalDate from, LocalDate to, int pageNumber, int pageSize,
            String sortBy, String sortDirection) {

        if (projectId == null || projectId.isBlank())
            throw new IllegalArgumentException("projectId is required.");
        if (from == null || to == null)
            throw new IllegalArgumentException("Both 'from' and 'to' dates are required.");
        if (to.isBefore(from))
            throw new IllegalArgumentException("'to' date must be on or after 'from' date.");

        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<SiteLog> page = siteLogRepository.findByProjectIdAndLogDateBetween(projectId, from, to, pageable);
        if (page.isEmpty())
            throw new ResourceNotFoundException(
                    "No site logs found for project " + projectId
                    + " in date range " + from + " to " + to + ".");

        return PaginatedResponse.<SiteLogResponse>builder()
                .content(page.getContent().stream().map(this::toResponse).toList())
                .pageNumber(page.getNumber()).pageSize(page.getSize())
                .totalElements(page.getTotalElements()).totalPages(page.getTotalPages())
                .isLastPage(page.isLast()).sortBy(sortBy)
                .sortDirection(PaginationUtil.normalizeSortDirection(sortDirection))
                .build();
    }

    /* ============================================================
       HELPERS
       ============================================================ */

    private SiteLog find(String logId) {
        return siteLogRepository.findById(logId)
                .orElseThrow(() -> new ResourceNotFoundException("Site log not found: " + logId));
    }

    private SiteLogResponse toResponse(SiteLog s) {
        return new SiteLogResponse(
                s.getLogId(), s.getProjectId(), s.getLogDate(), s.getActivities(),
                s.getIssuesSummary(), s.getProgressPercent(), s.getSubmittedBy(),
                s.getSubmittedAt(), s.getReviewStatus(), s.getReviewedBy(), s.getReviewedAt(),
                s.getReviewerComments(), s.getPhotoUrl(), s.getApprovalId()
        );
    }

    /**
     * Fetch the project from PM service.
     * Uses the caller's Authorization header (Bearer token) forwarded via Feign.
     * The endpoint is the new SiteOps integration endpoint in PM (/notifications/siteops/project/{id})
     * accessible by SITE_ENGINEER role per PM's security config.
     */
    private ProjectDto fetchProjectOrThrow(String projectId, String authorization) {
        try {
            ProjectDto project = projectManagerClient.getProject(projectId, authorization);
            // Resilience4j fallback returns null when PM is unreachable
            if (project == null) {
                throw new IllegalStateException(
                        "Unable to reach the Project Manager service to validate project '" + projectId
                        + "'. Please ensure the PM service is running and try again.");
            }
            return project;
        } catch (IllegalStateException e) {
            throw e;
        } catch (FeignException.NotFound e) {
            throw new ResourceNotFoundException(
                    "Project '" + projectId + "' does not exist in the Project Manager system. "
                    + "Make sure the PM has created this project before submitting a site log.");
        } catch (FeignException e) {
            log.warn("Could not reach Project Manager service to validate project '{}': {}", projectId, e.getMessage());
            throw new IllegalStateException(
                    "Unable to reach the Project Manager service to validate project '" + projectId
                    + "'. Please try again in a moment.");
        }
    }

    private void validateLogDateWithinProject(LocalDate logDate, ProjectDto project) {
        // logDate is already validated to be today by SiteLogValidator.
        // Here we check that today falls within the project's active period.
        if (logDate.isBefore(project.startDate())) {
            throw new IllegalArgumentException(
                    "Project '" + project.projectId() + "' has not started yet. "
                    + "It is scheduled to start on " + project.startDate() + ". "
                    + "You can only create site logs from " + project.startDate() + " onwards.");
        }
        if (logDate.isAfter(project.endDate())) {
            throw new IllegalArgumentException(
                    "Project '" + project.projectId() + "' ended on " + project.endDate() + ". "
                    + "Site logs cannot be created after the project end date.");
        }
    }

    private void notifyPMSiteLogSubmitted(SiteLog saved, String submittedBy, String activities, String authorization) {
        try {
            String shortActivities = activities != null && activities.length() > 100
                    ? activities.substring(0, 100) + "..." : activities;
            projectManagerClient.notifyPMSiteLogSubmitted(
                    new ProjectManagerClient.SiteLogNotificationPayload(
                            saved.getLogId(),
                            saved.getProjectId(),
                            submittedBy,
                            saved.getApprovalId(),
                            shortActivities
                    ), authorization);
        } catch (Exception e) {
            log.warn("PM notification for site log '{}' could not be sent: {}", saved.getLogId(), e.getMessage());
            // Intentionally non-blocking — site log is already saved.
        }
    }

    private String savePhoto(MultipartFile photo) {
        try {
            Files.createDirectories(Paths.get(uploadDir));
            String filename = UUID.randomUUID() + "-" + photo.getOriginalFilename();
            Path filePath = Paths.get(uploadDir, filename);
            Files.copy(photo.getInputStream(), filePath);
            return filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to save photo: " + e.getMessage(), e);
        }
    }

    private void validatePhoto(MultipartFile photo) {
        if (photo == null || photo.isEmpty())
            throw new IllegalArgumentException("Photo proof is required.");
        String contentType = photo.getContentType();
        String fileName = photo.getOriginalFilename() == null ? ""
                : photo.getOriginalFilename().toLowerCase(Locale.ROOT);
        boolean jpegByContentType = contentType != null
                && (contentType.equalsIgnoreCase("image/jpeg") || contentType.equalsIgnoreCase("image/jpg"));
        boolean jpegByExtension = fileName.endsWith(".jpeg") || fileName.endsWith(".jpg");
        if (!jpegByContentType && !jpegByExtension)
            throw new IllegalArgumentException("Only JPEG/JPG photo format is allowed.");
    }
}
