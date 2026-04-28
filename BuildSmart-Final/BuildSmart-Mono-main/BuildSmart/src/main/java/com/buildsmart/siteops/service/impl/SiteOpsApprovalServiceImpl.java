package com.buildsmart.siteops.service.impl;

import com.buildsmart.siteops.client.PMNotificationServiceClient;
import com.buildsmart.siteops.client.dto.NotificationRequest;
import com.buildsmart.siteops.dto.SiteOpsApprovalApproveRequest;
import com.buildsmart.siteops.dto.SiteOpsApprovalResponse;
import com.buildsmart.siteops.entity.Issue;
import com.buildsmart.siteops.entity.ResourceRequestEntity;
import com.buildsmart.siteops.entity.SiteLog;
import com.buildsmart.siteops.entity.SiteOpsApproval;
import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.enums.IssueStatus;
import com.buildsmart.siteops.enums.NotificationCategory;
import com.buildsmart.siteops.enums.ResourceRequestStatus;
import com.buildsmart.siteops.enums.SiteLogReviewStatus;
import com.buildsmart.siteops.enums.SiteOpsApprovalStatus;
import com.buildsmart.siteops.exception.ResourceNotFoundException;
import com.buildsmart.siteops.notification.NotificationService;
import com.buildsmart.siteops.repository.IssueRepository;
import com.buildsmart.siteops.repository.ResourceRequestRepository;
import com.buildsmart.siteops.repository.SiteLogRepository;
import com.buildsmart.siteops.repository.SiteOpsApprovalRepository;
import com.buildsmart.siteops.service.SiteOpsApprovalService;
import com.buildsmart.siteops.util.IdGeneratorUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Handles the full approval lifecycle for SiteOps items.
 *
 * Flow:
 *  SE creates SiteLog/Issue/ResourceRequest
 *    → createApproval() is called internally → APRSE001 generated → PM notified
 *  PM calls POST /api/siteops-approvals/{approvalId}/approve  OR  /reject
 *    → approve() / reject() updates the parent entity + notifies SE
 *  For rejected SiteLog: SE calls PATCH /api/sitelogs/{logId}/revise
 *    → createApproval() called again with revisionNumber+1 → new approvalId
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SiteOpsApprovalServiceImpl implements SiteOpsApprovalService {

    private final SiteOpsApprovalRepository approvalRepository;
    private final SiteLogRepository         siteLogRepository;
    private final IssueRepository           issueRepository;
    private final ResourceRequestRepository resourceRequestRepository;
    private final NotificationService       notificationService;
    private final PMNotificationServiceClient pmNotificationServiceClient;

    /* ════════════════════════════════════════════════════════════
       CREATE (called internally on SE create)
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public SiteOpsApprovalResponse createApproval(ApprovalReferenceType referenceType,
                                                   String referenceId,
                                                   String projectId,
                                                   String requestedBy,
                                                   int revisionNumber) {
        String lastId = approvalRepository.findTopByOrderByApprovalIdDesc()
                .map(SiteOpsApproval::getApprovalId).orElse(null);

        SiteOpsApproval approval = new SiteOpsApproval();
        approval.setApprovalId(IdGeneratorUtil.nextApprovalId(lastId));
        approval.setReferenceType(referenceType);
        approval.setReferenceId(referenceId);
        approval.setProjectId(projectId);
        approval.setRequestedBy(requestedBy);
        approval.setStatus(SiteOpsApprovalStatus.PENDING);
        approval.setCreatedAt(LocalDateTime.now());
        approval.setRevisionNumber(revisionNumber);

        SiteOpsApproval saved = approvalRepository.save(approval);

        // Notify PM about the new pending approval
        String typeLabel = switch (referenceType) {
            case SITE_LOG         -> "Daily Site Log";
            case ISSUE            -> "Issue Report";
            case RESOURCE_REQUEST -> "Resource Request";
        };
        NotificationCategory category = switch (referenceType) {
            case SITE_LOG         -> NotificationCategory.SITE_LOG;
            case ISSUE            -> NotificationCategory.ISSUE;
            case RESOURCE_REQUEST -> NotificationCategory.RESOURCE_REQUEST;
        };
        String revNote = revisionNumber > 0 ? " (Revision #" + revisionNumber + ")" : "";
        String notificationMessage = String.format("[APPROVAL REQUIRED] %s%s submitted by %s for project %s. " +
                              "Approval ID: %s. Please review and approve or reject.",
                              typeLabel, revNote, requestedBy, projectId, saved.getApprovalId());

        // Notify PM in SiteOps database
        notificationService.createNotification(
                "PM-" + projectId,
                saved.getApprovalId(),
                projectId,
                notificationMessage,
                category,
                saved.getApprovalId()
        );

        // ALSO notify PM in PM database via Feign call
        try {
            String typeStr = referenceType.name(); // SITE_LOG, ISSUE, or RESOURCE_REQUEST
            NotificationRequest pmRequest = NotificationRequest.builder()
                    .userId("PM-" + projectId)
                    .approvalId(saved.getApprovalId())
                    .projectId(projectId)
                    .message(notificationMessage)
                    .type(typeStr)
                    .relatedApprovalId(saved.getApprovalId())
                    .build();

            pmNotificationServiceClient.notifyPMFromSiteOps(pmRequest);
            log.info("Notification sent to PM service for approval: {}", saved.getApprovalId());
        } catch (Exception e) {
            log.warn("Failed to notify PM service via Feign for approval: {} (SiteOps notification still created)",
                    saved.getApprovalId(), e);
            // Don't fail the entire operation if PM notification fails
        }

        return toResponse(saved);
    }

    /* ════════════════════════════════════════════════════════════
       APPROVE  — PM approves the item
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public SiteOpsApprovalResponse approve(String approvalId, SiteOpsApprovalApproveRequest request) {
        if (request.actionedBy() == null || request.actionedBy().isBlank()) {
            throw new IllegalArgumentException("actionedBy (PM userId) is required.");
        }

        SiteOpsApproval approval = find(approvalId);
        ensurePending(approval);

        approval.setStatus(SiteOpsApprovalStatus.APPROVED);
        approval.setActionedBy(request.actionedBy());
        approval.setActionedAt(LocalDateTime.now());
        approval.setComments(request.comments());
        if (request.resourceId() != null && !request.resourceId().isBlank()) {
            approval.setAssignedResourceId(request.resourceId());
        }
        approvalRepository.save(approval);

        // Update the parent entity based on reference type
        String seUserId;
        String parentDescription;
        NotificationCategory category;
        switch (approval.getReferenceType()) {
            case SITE_LOG -> {
                SiteLog log = siteLogRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Site log not found: " + approval.getReferenceId()));
                log.setReviewStatus(SiteLogReviewStatus.APPROVED);
                log.setReviewedBy(request.actionedBy());
                log.setReviewedAt(approval.getActionedAt());
                log.setReviewerComments(request.comments());
                siteLogRepository.save(log);
                seUserId = log.getSubmittedBy();
                parentDescription = "Daily Site Log [" + log.getLogId() + "] for " + log.getLogDate();
                category = NotificationCategory.SITE_LOG;
            }
            case ISSUE -> {
                Issue issue = issueRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Issue not found: " + approval.getReferenceId()));
                // Issue acknowledged by PM → status stays OPEN; PM uses PATCH to assign
                seUserId = issue.getReportedBy();
                parentDescription = "Issue [" + issue.getIssueId() + "] - " + issue.getSeverity() + " severity";
                category = NotificationCategory.ISSUE;
            }
            case RESOURCE_REQUEST -> {
                if (request.resourceId() == null || request.resourceId().isBlank()) {
                    throw new IllegalArgumentException(
                            "resourceId is required when approving a RESOURCE_REQUEST.");
                }
                ResourceRequestEntity req = resourceRequestRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Resource request not found: " + approval.getReferenceId()));
                req.setStatus(ResourceRequestStatus.APPROVED);
                req.setResourceId(request.resourceId());
                req.setActionedBy(request.actionedBy());
                req.setActionedAt(approval.getActionedAt());
                resourceRequestRepository.save(req);
                seUserId = req.getRequestedBy();
                parentDescription = "Resource Request [" + req.getRequestId() + "] - " + req.getResourceType();
                category = NotificationCategory.RESOURCE_REQUEST;
            }
            default -> throw new IllegalStateException("Unknown reference type: " + approval.getReferenceType());
        }

        // Notify SE of approval
        notificationService.createNotification(
                seUserId,
                approvalId,
                approval.getProjectId(),
                String.format("✅ APPROVED: %s for project %s has been approved by PM [%s]. Approval ID: %s.%s",
                        parentDescription, approval.getProjectId(), request.actionedBy(), approvalId,
                        request.comments() != null ? " Comments: " + request.comments() : ""),
                category
        );

        return toResponse(approval);
    }

    /* ════════════════════════════════════════════════════════════
       REJECT  — PM rejects the item with mandatory reason
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional
    public SiteOpsApprovalResponse reject(String approvalId, String actionedBy, String reason) {
        if (actionedBy == null || actionedBy.isBlank()) {
            throw new IllegalArgumentException("actionedBy (PM userId) is required.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason is mandatory.");
        }

        SiteOpsApproval approval = find(approvalId);
        ensurePending(approval);

        approval.setStatus(SiteOpsApprovalStatus.REJECTED);
        approval.setActionedBy(actionedBy);
        approval.setActionedAt(LocalDateTime.now());
        approval.setComments(reason);
        approvalRepository.save(approval);

        // Update parent entity
        String seUserId;
        String parentDescription;
        NotificationCategory category;
        switch (approval.getReferenceType()) {
            case SITE_LOG -> {
                SiteLog log = siteLogRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Site log not found: " + approval.getReferenceId()));
                log.setReviewStatus(SiteLogReviewStatus.REJECTED);
                log.setReviewedBy(actionedBy);
                log.setReviewedAt(approval.getActionedAt());
                log.setReviewerComments(reason);
                siteLogRepository.save(log);
                seUserId = log.getSubmittedBy();
                parentDescription = "Daily Site Log [" + log.getLogId() + "] for " + log.getLogDate();
                category = NotificationCategory.SITE_LOG;
            }
            case ISSUE -> {
                Issue issue = issueRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Issue not found: " + approval.getReferenceId()));
                issue.setStatus(IssueStatus.CLOSED);
                issue.setResolutionNotes("Rejected by PM: " + reason);
                issue.setResolvedAt(approval.getActionedAt());
                issueRepository.save(issue);
                seUserId = issue.getReportedBy();
                parentDescription = "Issue [" + issue.getIssueId() + "]";
                category = NotificationCategory.ISSUE;
            }
            case RESOURCE_REQUEST -> {
                ResourceRequestEntity req = resourceRequestRepository.findById(approval.getReferenceId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Resource request not found: " + approval.getReferenceId()));
                req.setStatus(ResourceRequestStatus.REJECTED);
                req.setRejectionReason(reason);
                req.setActionedBy(actionedBy);
                req.setActionedAt(approval.getActionedAt());
                resourceRequestRepository.save(req);
                seUserId = req.getRequestedBy();
                parentDescription = "Resource Request [" + req.getRequestId() + "]";
                category = NotificationCategory.RESOURCE_REQUEST;
            }
            default -> throw new IllegalStateException("Unknown reference type: " + approval.getReferenceType());
        }

        // Notify SE of rejection
        String resubmitHint = approval.getReferenceType() == ApprovalReferenceType.SITE_LOG
                ? " Please correct the site log and use PATCH /api/sitelogs/{logId}/revise to re-submit."
                : "";
        notificationService.createNotification(
                seUserId,
                approvalId,
                approval.getProjectId(),
                String.format("❌ REJECTED: %s for project %s was rejected by PM [%s]. Reason: %s.%s",
                        parentDescription, approval.getProjectId(), actionedBy, reason, resubmitHint),
                category
        );

        return toResponse(approval);
    }

    /* ════════════════════════════════════════════════════════════
       READ
       ════════════════════════════════════════════════════════════ */

    @Override
    @Transactional(readOnly = true)
    public SiteOpsApprovalResponse getById(String approvalId) {
        return toResponse(find(approvalId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SiteOpsApprovalResponse> getByProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId is required.");
        }
        List<SiteOpsApprovalResponse> results = approvalRepository.findByProjectIdOrderByCreatedAtDesc(projectId)
                .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException("No approvals found for project: " + projectId
                    + ". Verify the projectId is correct.");
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SiteOpsApprovalResponse> getPendingByProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId is required.");
        }
        List<SiteOpsApprovalResponse> results =
                approvalRepository.findByProjectIdAndStatusOrderByCreatedAtDesc(projectId, SiteOpsApprovalStatus.PENDING)
                        .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException("No pending approvals found for project: " + projectId);
        }
        return results;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SiteOpsApprovalResponse> getByReferenceId(ApprovalReferenceType type, String referenceId) {
        List<SiteOpsApprovalResponse> results =
                approvalRepository.findByReferenceTypeAndReferenceIdOrderByCreatedAtDesc(type, referenceId)
                        .stream().map(this::toResponse).toList();
        if (results.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No approvals found for referenceType=" + type + " and referenceId=" + referenceId
                    + ". Verify the IDs are correct.");
        }
        return results;
    }

    /* ════════════════════════════════════════════════════════════
       HELPERS
       ════════════════════════════════════════════════════════════ */

    private SiteOpsApproval find(String approvalId) {
        return approvalRepository.findById(approvalId)
                .orElseThrow(() -> new ResourceNotFoundException("Approval not found: " + approvalId));
    }

    private void ensurePending(SiteOpsApproval approval) {
        if (approval.getStatus() != SiteOpsApprovalStatus.PENDING) {
            throw new IllegalStateException(
                    "Approval [" + approval.getApprovalId() + "] has already been actioned (status: "
                    + approval.getStatus() + "). Cannot approve or reject again.");
        }
    }

    private SiteOpsApprovalResponse toResponse(SiteOpsApproval a) {
        return new SiteOpsApprovalResponse(
                a.getApprovalId(), a.getReferenceType(), a.getReferenceId(),
                a.getProjectId(), a.getRequestedBy(), a.getStatus(),
                a.getCreatedAt(), a.getActionedBy(), a.getActionedAt(),
                a.getComments(), a.getAssignedResourceId(), a.getRevisionNumber()
        );
    }
}


