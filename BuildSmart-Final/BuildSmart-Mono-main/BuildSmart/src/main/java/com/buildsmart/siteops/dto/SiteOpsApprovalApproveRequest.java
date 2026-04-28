package com.buildsmart.siteops.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Body sent by PM when approving a SiteOps item.
 * resourceId is required only for RESOURCE_REQUEST approvals.
 */
public record SiteOpsApprovalApproveRequest(

        @NotBlank(message = "actionedBy (PM userId) is required")
        String actionedBy,

        /** Required when approving a RESOURCE_REQUEST – the specific resource assigned. */
        String resourceId,

        String comments
) {}

