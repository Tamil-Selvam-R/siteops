package com.buildsmart.siteops.service;

import com.buildsmart.siteops.dto.SiteOpsApprovalApproveRequest;
import com.buildsmart.siteops.dto.SiteOpsApprovalResponse;
import com.buildsmart.siteops.enums.ApprovalReferenceType;

import java.util.List;

public interface SiteOpsApprovalService {

    /** Called internally when SE creates a SiteLog / Issue / ResourceRequest. */
    SiteOpsApprovalResponse createApproval(ApprovalReferenceType referenceType,
                                            String referenceId,
                                            String projectId,
                                            String requestedBy,
                                            int revisionNumber);

    /** PM approves the item. */
    SiteOpsApprovalResponse approve(String approvalId, SiteOpsApprovalApproveRequest request);

    /** PM rejects the item with a mandatory reason. */
    SiteOpsApprovalResponse reject(String approvalId, String actionedBy, String reason);

    SiteOpsApprovalResponse getById(String approvalId);

    List<SiteOpsApprovalResponse> getByProject(String projectId);

    List<SiteOpsApprovalResponse> getPendingByProject(String projectId);

    List<SiteOpsApprovalResponse> getByReferenceId(ApprovalReferenceType type, String referenceId);
}

