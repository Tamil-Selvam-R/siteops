package com.buildsmart.siteops.entity;

import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.enums.SiteOpsApprovalStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Tracks PM approval/rejection for SiteOps items (SiteLog, Issue, ResourceRequest).
 *
 * Workflow:
 *  1. SE creates SiteLog / Issue / ResourceRequest → a SiteOpsApproval record is auto-created (PENDING).
 *  2. PM is notified with the approvalId.
 *  3. PM calls POST /api/siteops-approvals/{approvalId}/approve  OR  /reject
 *  4. The parent entity is updated accordingly; SE is notified.
 *  5. For SiteLog rejection: SE revises the log → new approval record is created (revisionNumber++).
 *
 * ApprovalId format:  APRSE001, APRSE002, …  (APR = approval, SE = site engineer origin)
 */
@Getter
@Setter
@Entity
@Table(name = "siteops_approvals")
public class SiteOpsApproval {

    @Id
    @Column(name = "approval_id", nullable = false, updatable = false, length = 20)
    private String approvalId;

    /** Which type of entity this approval belongs to. */
    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false, length = 20)
    private ApprovalReferenceType referenceType;

    /** The id of the entity (logId / issueId / requestId). */
    @Column(name = "reference_id", nullable = false, length = 20)
    private String referenceId;

    @Column(name = "project_id", nullable = false, length = 20)
    private String projectId;

    /** IAM userId of the Site Engineer who created the entity. */
    @Column(name = "requested_by", nullable = false, length = 20)
    private String requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 15)
    private SiteOpsApprovalStatus status = SiteOpsApprovalStatus.PENDING;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Populated when PM acts on the approval. */
    @Column(name = "actioned_by", length = 20)
    private String actionedBy;

    @Column(name = "actioned_at")
    private LocalDateTime actionedAt;

    /** PM's comments / rejection reason. */
    @Column(name = "comments", columnDefinition = "TEXT")
    private String comments;

    /**
     * For RESOURCE_REQUEST approvals: the specific resource the PM assigns.
     * Null for SiteLog and Issue approvals.
     */
    @Column(name = "assigned_resource_id", length = 20)
    private String assignedResourceId;

    /**
     * Revision number – incremented each time SE re-submits a rejected SiteLog.
     * Always 0 for Issue and ResourceRequest approvals.
     */
    @Column(name = "revision_number", nullable = false)
    private int revisionNumber = 0;
}

