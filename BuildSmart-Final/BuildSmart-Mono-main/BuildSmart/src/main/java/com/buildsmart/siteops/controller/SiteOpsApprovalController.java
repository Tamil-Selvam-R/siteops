package com.buildsmart.siteops.controller;

import com.buildsmart.siteops.dto.SiteOpsApprovalApproveRequest;
import com.buildsmart.siteops.dto.SiteOpsApprovalResponse;
import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.service.SiteOpsApprovalService;
import com.buildsmart.siteops.validator.ProjectExistenceValidator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * PM-facing endpoints for approving or rejecting SiteOps items.
 *
 * Typical PM workflow:
 *  1. PM checks their notifications:
 *       GET /api/notifications/PM-{projectId}
 *       → sees "[APPROVAL REQUIRED] Daily Site Log ... Approval ID: APRSE001"
 *  2. PM views pending approvals for a project:
 *       GET /api/siteops-approvals/project/{projectId}/pending
 *  3. PM approves:
 *       POST /api/siteops-approvals/APRSE001/approve
 *     OR rejects:
 *       POST /api/siteops-approvals/APRSE001/reject?actionedBy=PMID&reason=...
 *  4. SE gets notified automatically.
 */
@RestController
@RequestMapping("/api/siteops-approvals")
@RequiredArgsConstructor
public class SiteOpsApprovalController {

    private final SiteOpsApprovalService approvalService;
    private final ProjectExistenceValidator projectExistenceValidator;

    /** Get a single approval record by approvalId. */
    @GetMapping("/{approvalId}")
    public ResponseEntity<SiteOpsApprovalResponse> getById(@PathVariable String approvalId) {
        return ResponseEntity.ok(approvalService.getById(approvalId));
    }

    /** All approvals for a project (all statuses). */
    @GetMapping("/project/{projectId}")
    public ResponseEntity<List<SiteOpsApprovalResponse>> byProject(@PathVariable String projectId) {
        projectExistenceValidator.ensureProjectExists(projectId);
        return ResponseEntity.ok(approvalService.getByProject(projectId));
    }

    /** Only PENDING approvals for a project – PM dashboard view. */
    @GetMapping("/project/{projectId}/pending")
    public ResponseEntity<List<SiteOpsApprovalResponse>> pendingByProject(@PathVariable String projectId) {
        projectExistenceValidator.ensureProjectExists(projectId);
        return ResponseEntity.ok(approvalService.getPendingByProject(projectId));
    }

    /** All approvals for a specific entity (e.g. all approval history of a SiteLog). */
    @GetMapping("/by-reference")
    public ResponseEntity<List<SiteOpsApprovalResponse>> byReference(
            @RequestParam ApprovalReferenceType referenceType,
            @RequestParam String referenceId) {
        return ResponseEntity.ok(approvalService.getByReferenceId(referenceType, referenceId));
    }

    /**
     * PM approves a SiteLog, Issue or ResourceRequest.
     *
     * Supports two calling styles:
     *   A) JSON body  (Swagger / Postman):
     *      POST /api/siteops-approvals/{approvalId}/approve
     *      Body: { "actionedBy": "PM001", "resourceId": "RESBS001", "comments": "..." }
     *
     *   B) Query params  (PM module Feign client SiteOpsServiceClient):
     *      POST /api/siteops-approvals/{approvalId}/approve
     *           ?actionedBy=PM001&resourceId=RESBS001&comments=...
     *
     * For RESOURCE_REQUEST: resourceId is mandatory.
     */
    @PostMapping("/{approvalId}/approve")
    public ResponseEntity<SiteOpsApprovalResponse> approve(
            @PathVariable String approvalId,
            @RequestBody(required = false) SiteOpsApprovalApproveRequest body,
            @RequestParam(required = false) String actionedBy,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String comments) {

        // Merge: body takes priority; fall back to query params
        SiteOpsApprovalApproveRequest request = new SiteOpsApprovalApproveRequest(
                body != null && body.actionedBy() != null ? body.actionedBy() : actionedBy,
                body != null && body.resourceId() != null ? body.resourceId() : resourceId,
                body != null && body.comments()   != null ? body.comments()   : comments
        );
        return ResponseEntity.ok(approvalService.approve(approvalId, request));
    }

    /**
     * PM rejects a SiteLog, Issue or ResourceRequest.
     * Rejection reason is mandatory.
     * For SiteLog: SE will be guided to revise and re-submit.
     */
    @PostMapping("/{approvalId}/reject")
    public ResponseEntity<SiteOpsApprovalResponse> reject(
            @PathVariable String approvalId,
            @RequestParam String actionedBy,
            @RequestParam String reason) {
        return ResponseEntity.ok(approvalService.reject(approvalId, actionedBy, reason));
    }
}

