package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.dto.SiteLogUpdateRequest;
import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.enums.SiteLogReviewStatus;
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
import com.buildsmart.siteops.service.SiteOpsApprovalService;
import com.buildsmart.siteops.validator.ProjectExistenceValidator;
import com.buildsmart.siteops.validator.SiteLogValidator;
import lombok.RequiredArgsConstructor;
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

/**
 * Site Log business logic.
 *
 * Workflow:
 *  1. SE submits a daily log -> approval APRSE00X auto-created -> PM notified.
 *  2. PM calls POST /api/siteops-approvals/{approvalId}/approve or /reject.
 *  3. SE notified of decision.
 *  4. If rejected -> SE calls PATCH /api/sitelogs/{logId}/revise -> new approval, revisionNumber++.
 */
@Service
@RequiredArgsConstructor
public class SiteLogServiceImpl implements SiteLogService {

    private final SiteLogRepository         siteLogRepository;
    private final SiteLogValidator          siteLogValidator;
    private final ProjectExistenceValidator projectExistenceValidator;
    private final NotificationService       notificationService;
    private final SiteOpsApprovalService    approvalService;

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
    public SiteLogResponse createSiteLog(SiteLogRequest request, String submittedBy) {
        if (submittedBy == null || submittedBy.isBlank())
            throw new IllegalArgumentException("Authenticated user (submittedBy) is required.");

        siteLogValidator.validate(request);
        projectExistenceValidator.ensureProjectExists(request.projectId());

        if (siteLogRepository.existsByProjectIdAndLogDate(request.projectId(), request.logDate())) {
            throw new DuplicateResourceException(
                    "A site log already exists for project " + request.projectId()
                    + " on " + request.logDate()
                    + ". Use the revise endpoint to amend a rejected log.");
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

        String lastId = siteLogRepository.findTopByOrderByLogIdDesc()
                .map(SiteLog::getLogId).orElse(null);

        SiteLog log = new SiteLog();
        log.setLogId(IdGeneratorUtil.nextSiteLogId(lastId));
        log.setProjectId(request.projectId());
        log.setLogDate(request.logDate());
        log.setActivities(request.activities());
        log.setIssuesSummary(request.issuesSummary());
        log.setProgressPercent(request.progressPercent());
        log.setSubmittedBy(submittedBy);
        log.setSubmittedAt(LocalDateTime.now());
        log.setPhotoUrl(null);
        log.setRevisionNumber(0);
        log.setRevisionNote(null);

        SiteLog saved = siteLogRepository.save(log);

        // Generate approval record -> PM gets notified with approvalId
        var approval = approvalService.createApproval(
                ApprovalReferenceType.SITE_LOG, saved.getLogId(),
                saved.getProjectId(), submittedBy, 0);
        saved.setApprovalId(approval.approvalId());
        saved = siteLogRepository.save(saved);

        return toResponse(saved);
    }

    /* ============================================================
       REVISE  -- SE corrects a REJECTED log and re-submits
       ============================================================ */

    @Override
    @Transactional
    public SiteLogResponse reviseSiteLog(String logId, SiteLogUpdateRequest request,
                                          String revisionNote, String submittedBy) {
        if (submittedBy == null || submittedBy.isBlank())
            throw new IllegalArgumentException("Authenticated user (submittedBy) is required.");
        if (revisionNote == null || revisionNote.isBlank())
            throw new IllegalArgumentException("revisionNote is required -- explain what you changed.");

        SiteLog log = find(logId);

        if (!submittedBy.equals(log.getSubmittedBy()))
            throw new IllegalArgumentException(
                    "Only the original site engineer who submitted this log can revise it.");
        if (log.getReviewStatus() != SiteLogReviewStatus.REJECTED)
            throw new IllegalStateException(
                    "Only REJECTED site logs can be revised. Current status: " + log.getReviewStatus()
                    + ". PENDING logs are awaiting PM review; APPROVED logs cannot be changed.");

        if (request.activities() != null && !request.activities().isBlank())
            log.setActivities(request.activities());
        if (request.issuesSummary() != null && !request.issuesSummary().isBlank())
            log.setIssuesSummary(request.issuesSummary());
        if (request.progressPercent() != null)
            log.setProgressPercent(request.progressPercent());

        // Reset for fresh PM decision
        log.setReviewStatus(SiteLogReviewStatus.PENDING);
        log.setReviewedBy(null);
        log.setReviewedAt(null);
        log.setReviewerComments(null);
        log.setSubmittedAt(LocalDateTime.now());

        int newRevision = log.getRevisionNumber() + 1;
        log.setRevisionNumber(newRevision);
        log.setRevisionNote(revisionNote);

        SiteLog saved = siteLogRepository.save(log);

        // New approval for the revised submission
        var approval = approvalService.createApproval(
                ApprovalReferenceType.SITE_LOG, saved.getLogId(),
                saved.getProjectId(), submittedBy, newRevision);
        saved.setApprovalId(approval.approvalId());
        saved = siteLogRepository.save(saved);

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
        projectExistenceValidator.ensureProjectExists(projectId);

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
        projectExistenceValidator.ensureProjectExists(projectId);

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
                s.getReviewerComments(), s.getPhotoUrl(),
                s.getApprovalId(), s.getRevisionNumber(), s.getRevisionNote()
        );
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
