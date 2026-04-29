package com.buildsmart.siteops.controller;

import com.buildsmart.siteops.enums.NotificationCategory;
import com.buildsmart.siteops.enums.SiteLogReviewStatus;
import com.buildsmart.siteops.notification.NotificationService;
import com.buildsmart.siteops.repository.SiteLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Internal callback endpoint — called by Project Manager service when a site-log
 * or issue approval is approved or rejected.
 *
 * Path: /internal/approval-result
 * Security: /internal/** is permitted without authentication in SiteOps SecurityConfig.
 * This is a service-to-service internal endpoint; not exposed to end users.
 */
@Slf4j
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class PMCallbackController {

    private final SiteLogRepository   siteLogRepository;
    private final NotificationService notificationService;

    /**
     * PM calls this after approving or rejecting a site log.
     *
     * Request body:
     * {
     *   "approvalId":    "APRSE001",      // the approvalId generated when log was submitted
     *   "decision":      "APPROVED",      // or "REJECTED"
     *   "reviewedBy":    "PMUSER001",     // PM's userId
     *   "comments":      "Looks good."    // optional rejection reason / approval notes
     * }
     */
    @PostMapping("/approval-result")
    public ResponseEntity<Map<String, String>> receiveApprovalResult(
            @RequestBody ApprovalResultRequest payload) {

        log.info("Received approval result from PM: approvalId={}, decision={}",
                payload.approvalId(), payload.decision());

        // Find the SiteLog that owns this approvalId
        var siteLogOpt = siteLogRepository.findByApprovalId(payload.approvalId());
        if (siteLogOpt.isEmpty()) {
            log.warn("No site log found for approvalId '{}' — notification skipped.", payload.approvalId());
            return ResponseEntity.ok(Map.of(
                    "status", "ignored",
                    "reason", "No site log found for approvalId: " + payload.approvalId()));
        }

        var siteLog = siteLogOpt.get();

        // Update review status on the SiteLog
        boolean approved = "APPROVED".equalsIgnoreCase(payload.decision());
        siteLog.setReviewStatus(approved ? SiteLogReviewStatus.APPROVED : SiteLogReviewStatus.REJECTED);
        siteLog.setReviewedBy(payload.reviewedBy());
        siteLog.setReviewedAt(LocalDateTime.now());
        siteLog.setReviewerComments(payload.comments());
        siteLogRepository.save(siteLog);

        // Notify the site engineer who submitted the log
        String seUserId  = siteLog.getSubmittedBy();
        String projectId = siteLog.getProjectId();
        String logId     = siteLog.getLogId();

        String message = approved
                ? String.format("✅ Your daily site log [%s] for project %s has been APPROVED by the Project Manager. Keep up the great work!", logId, projectId)
                : String.format("❌ Your daily site log [%s] for project %s has been REJECTED by the Project Manager. Comments: %s", logId, projectId,
                        payload.comments() != null ? payload.comments() : "No comments provided.");

        notificationService.createNotification(
                seUserId,
                logId,
                projectId,
                message,
                NotificationCategory.SITE_LOG,
                payload.approvalId()
        );

        log.info("SE '{}' notified of {} for site log '{}'", seUserId, payload.decision(), logId);

        return ResponseEntity.ok(Map.of(
                "status", "ok",
                "logId", logId,
                "decision", payload.decision(),
                "seNotified", seUserId));
    }

    // ── DTO ──────────────────────────────────────────────────────────────────
    public record ApprovalResultRequest(
            String approvalId,
            String decision,   // "APPROVED" or "REJECTED"
            String reviewedBy,
            String comments
    ) {}
}

