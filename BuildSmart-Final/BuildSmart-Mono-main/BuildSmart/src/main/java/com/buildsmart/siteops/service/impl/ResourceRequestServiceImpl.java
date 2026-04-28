package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.exception.ResourceNotFoundException;
import com.buildsmart.siteops.notification.NotificationService;
import com.buildsmart.siteops.util.IdGeneratorUtil;
import com.buildsmart.siteops.util.PaginationUtil;
import com.buildsmart.siteops.dto.ResourceRequestCreateRequest;
import com.buildsmart.siteops.dto.ResourceRequestResponse;
import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.entity.ResourceRequestEntity;
import com.buildsmart.siteops.enums.ResourceRequestStatus;
import com.buildsmart.siteops.enums.ResourceType;
import com.buildsmart.siteops.repository.ResourceRequestRepository;
import com.buildsmart.siteops.repository.SiteLogRepository;
import com.buildsmart.siteops.service.ResourceRequestService;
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
 * Resource Request business logic.
 *
 * Real-world construction scenario this implements:
 * ─────────────────────────────────────────────────
 * Day 1  – Site Engineer starts a daily SiteLog for Block C foundation work.
 *          While logging activities, they realize they need a Tower Crane and
 *          3 masons from next Monday. They submit a ResourceRequest (type=EQUIPMENT
 *          and a second request type=LABOUR).
 *
 * Day 1  – Project Manager receives a notification: "Resource request pending approval."
 *          PM opens Swagger, reviews available resources, picks RESBS003 (Tower Crane #2)
 *          and approves. The system auto-creates an Active Allocation (ALCBS00X) in the
 *          Resource module, updates the crane's availability to Allocated, and notifies
 *          the SE.
 *
 * Day 8  – Work is complete. PM calls releaseRequest → Allocation transitions to Released,
 *          crane availability returns to Available, SE is notified.
 *
 * Status transitions:
 *   PENDING  → APPROVED  (PM approves, picks specific resource)
 *   PENDING  → REJECTED  (PM rejects with reason)
 *   PENDING  → CANCELLED (SE withdraws before PM acts)
 *   APPROVED → RELEASED  (PM releases when work is done)
 */
@Service
@RequiredArgsConstructor
public class ResourceRequestServiceImpl implements ResourceRequestService {

    private final ResourceRequestRepository resourceRequestRepository;
    private final SiteLogRepository         siteLogRepository;
    private final ProjectExistenceValidator projectExistenceValidator;
    private final NotificationService       notificationService;
    private final com.buildsmart.siteops.service.SiteOpsApprovalService approvalService;

    /* ════════════════════════════════════════════════════════════
       CREATE — Site Engineer submits a resource request
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public ResourceRequestResponse createRequest(ResourceRequestCreateRequest request, String requestedBy) {

        // ── requestedBy comes from JWT ──────────────────────────────────────
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("Authenticated user (requestedBy) is required.");
        }

        // ── requirementDescription is required ──────────────────────────────
        if (request.requirementDescription() == null || request.requirementDescription().isBlank()) {
            throw new IllegalArgumentException("requirementDescription is required.");
        }

        // ── requiredFrom is required ────────────────────────────────────────
        if (request.requiredFrom() == null) {
            throw new IllegalArgumentException("requiredFrom date is required.");
        }

        projectExistenceValidator.ensureProjectExists(request.projectId());

        // ── Validate resource type ──────────────────────────────────────────
        ResourceType resourceType = parseResourceType(request.resourceType());

        // ── If logId provided, it must exist ────────────────────────────────
        if (request.logId() != null && !request.logId().isBlank()) {
            if (!siteLogRepository.existsById(request.logId())) {
                throw new ResourceNotFoundException(
                        "Site log not found: " + request.logId()
                        + ". If linking to a log, it must exist first.");
            }
        }

        // ── Date sanity: requiredUntil must be >= requiredFrom ───────────────
        if (request.requiredUntil() != null
                && request.requiredUntil().isBefore(request.requiredFrom())) {
            throw new IllegalArgumentException(
                    "requiredUntil must be on or after requiredFrom (" + request.requiredFrom() + ").");
        }

        // ── Build and save entity ────────────────────────────────────────────
        String lastId = resourceRequestRepository.findTopByOrderByRequestIdDesc()
                .map(ResourceRequestEntity::getRequestId).orElse(null);

        ResourceRequestEntity entity = new ResourceRequestEntity();
        entity.setRequestId(IdGeneratorUtil.nextResourceRequestId(lastId));
        entity.setProjectId(request.projectId());
        entity.setRequestedBy(requestedBy);
        entity.setLogId((request.logId() != null && !request.logId().isBlank()) ? request.logId() : null);
        entity.setResourceType(resourceType.name());
        entity.setRequirementDescription(request.requirementDescription());
        entity.setRequiredFrom(request.requiredFrom());
        entity.setRequiredUntil(request.requiredUntil());
        entity.setStatus(ResourceRequestStatus.PENDING);
        entity.setRequestedAt(LocalDateTime.now());

        ResourceRequestEntity saved = resourceRequestRepository.save(entity);

        // ── Generate approval record → PM gets notified ───────────────────
        var approval = approvalService.createApproval(
                com.buildsmart.siteops.enums.ApprovalReferenceType.RESOURCE_REQUEST,
                saved.getRequestId(),
                saved.getProjectId(),
                requestedBy,
                0
        );
        saved.setApprovalId(approval.approvalId());
        saved = resourceRequestRepository.save(saved);

        // ── Notify PM ────────────────────────────────────────────────────────
        notificationService.createNotification(
                "PM-" + saved.getProjectId(),
                saved.getRequestId(),
                saved.getProjectId(),
                String.format(
                        "📋 Resource Request [%s] raised by %s for project %s. "
                        + "Type: %s. Needed from: %s%s. Description: %s",
                        saved.getRequestId(), saved.getRequestedBy(), saved.getProjectId(),
                        saved.getResourceType(), saved.getRequiredFrom(),
                        saved.getRequiredUntil() != null ? " until " + saved.getRequiredUntil() : " (open-ended)",
                        truncate(saved.getRequirementDescription(), 150))
        );

        return toResponse(saved);
    }

    /* ════════════════════════════════════════════════════════════
       READ
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional(readOnly = true)
    public ResourceRequestResponse getRequestById(String requestId) {
        return toResponse(find(requestId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResourceRequestResponse> getRequestsByProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId is required.");
        }
        projectExistenceValidator.ensureProjectExists(projectId);
        return resourceRequestRepository
                .findByProjectIdOrderByRequestedAtDesc(projectId)
                .stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResourceRequestResponse> getPendingRequestsByProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId is required.");
        }
        projectExistenceValidator.ensureProjectExists(projectId);
        return resourceRequestRepository
                .findByProjectIdAndStatusOrderByRequestedAtAsc(projectId, ResourceRequestStatus.PENDING)
                .stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResourceRequestResponse> getRequestsByEngineer(String requestedBy) {
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required.");
        }
        List<ResourceRequestResponse> results = resourceRequestRepository
                .findByRequestedByOrderByRequestedAtDesc(requestedBy)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No resource requests found for engineer: " + requestedBy);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResourceRequestResponse> getRequestsByLog(String logId) {
        if (logId == null || logId.isBlank()) {
            throw new IllegalArgumentException("logId is required.");
        }
        // Validate the site log actually exists
        if (!siteLogRepository.existsById(logId)) {
            throw new ResourceNotFoundException("Site log not found: " + logId);
        }
        List<ResourceRequestResponse> results = resourceRequestRepository
                .findByLogIdOrderByRequestedAtDesc(logId)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No resource requests found for site log: " + logId);
        }
        return results;
    }


    /* ════════════════════════════════════════════════════════════
       CANCEL — Site Engineer withdraws a pending request
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public ResourceRequestResponse cancelRequest(String requestId, String cancelledBy) {
        ResourceRequestEntity req = find(requestId);

        if (req.getStatus() != ResourceRequestStatus.PENDING) {
            throw new IllegalArgumentException(
                    "Only PENDING requests can be cancelled. Request " + requestId
                    + " is currently " + req.getStatus()
                    + ". If APPROVED, ask your PM to release it.");
        }

        if (cancelledBy == null || cancelledBy.isBlank()) {
            throw new IllegalArgumentException("cancelledBy (Site Engineer user ID) is required.");
        }

        req.setStatus(ResourceRequestStatus.CANCELLED);
        req.setActionedBy(cancelledBy);
        req.setActionedAt(LocalDateTime.now());

        ResourceRequestEntity saved = resourceRequestRepository.save(req);

        notificationService.createNotification(
                "PM-" + saved.getProjectId(),
                saved.getRequestId(),
                saved.getProjectId(),
                String.format(
                        "🚫 Resource request [%s] on project %s has been CANCELLED by %s. No action required.",
                        saved.getRequestId(), saved.getProjectId(), cancelledBy)
        );

        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PaginatedResponse<ResourceRequestResponse> getRequestsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<ResourceRequestEntity> page = resourceRequestRepository.findByProjectId(projectId, pageable);
        
        List<ResourceRequestResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<ResourceRequestResponse>builder()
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
    public PaginatedResponse<ResourceRequestResponse> getPendingRequestsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection) {
        projectExistenceValidator.ensureProjectExists(projectId);
        
        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<ResourceRequestEntity> page = resourceRequestRepository.findByProjectIdAndStatus(
                projectId, ResourceRequestStatus.PENDING, pageable);
        
        List<ResourceRequestResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        
        return PaginatedResponse.<ResourceRequestResponse>builder()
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
    public PaginatedResponse<ResourceRequestResponse> getRequestsByEngineerPaginated(
            String requestedBy, int pageNumber, int pageSize, String sortBy, String sortDirection) {

        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required.");
        }

        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<ResourceRequestEntity> page = resourceRequestRepository.findByRequestedBy(requestedBy, pageable);

        if (page.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No resource requests found for engineer: " + requestedBy);
        }

        List<ResourceRequestResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());

        return PaginatedResponse.<ResourceRequestResponse>builder()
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
    public PaginatedResponse<ResourceRequestResponse> getRequestsByLogPaginated(
            String logId, int pageNumber, int pageSize, String sortBy, String sortDirection) {

        if (logId == null || logId.isBlank()) {
            throw new IllegalArgumentException("logId is required.");
        }
        // Validate the site log actually exists
        if (!siteLogRepository.existsById(logId)) {
            throw new ResourceNotFoundException("Site log not found: " + logId);
        }

        Pageable pageable = PaginationUtil.getPageable(pageNumber, pageSize, sortBy, sortDirection);
        Page<ResourceRequestEntity> page = resourceRequestRepository.findByLogId(logId, pageable);

        if (page.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No resource requests found for site log: " + logId);
        }

        List<ResourceRequestResponse> responses = page.getContent().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());

        return PaginatedResponse.<ResourceRequestResponse>builder()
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
       HELPERS
       ════════════════════════════════════════════════════════════ */

    private ResourceRequestEntity find(String requestId) {
        return resourceRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Resource request not found: " + requestId));
    }

    private ResourceType parseResourceType(String type) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("resourceType is required. Allowed values: LABOUR, EQUIPMENT");
        }
        String normalized = type.trim().toUpperCase();
        // Accept LABOUR / Labor / LABOR / labour / labor  → LABOUR
        if (normalized.equals("LABOUR") || normalized.equals("LABOR")) {
            return ResourceType.LABOUR;
        }
        // Accept EQUIPMENT / Equipment / equipment → EQUIPMENT
        if (normalized.equals("EQUIPMENT")) {
            return ResourceType.EQUIPMENT;
        }
        throw new IllegalArgumentException(
                "Invalid resourceType '" + type + "'. Allowed values: LABOUR, EQUIPMENT");
    }

    private ResourceRequestResponse toResponse(ResourceRequestEntity e) {
        return new ResourceRequestResponse(
                e.getRequestId(),
                e.getProjectId(),
                e.getRequestedBy(),
                e.getLogId(),
                e.getResourceType(),
                e.getResourceId(),
                e.getRequirementDescription(),
                e.getRequiredFrom(),
                e.getRequiredUntil(),
                e.getStatus(),
                e.getRejectionReason(),
                e.getAllocationId(),
                e.getRequestedAt(),
                e.getActionedAt(),
                e.getActionedBy(),
                e.getApprovalId()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}

