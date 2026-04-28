package com.buildsmart.siteops.dto;

import com.buildsmart.siteops.enums.IssueSeverity;
import com.buildsmart.siteops.validator.constraint.WordCount;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record IssueRequest(

        @NotBlank(message = "Project ID is required")
        String projectId,

        /** Optional: links this issue to the SiteLog where it was first observed. */
        String logId,

        @NotBlank(message = "Description is required")
        @WordCount(min = 20, max = 50, message = "Description must be between 20 and 50 words")
        String description,

        @NotNull(message = "Severity is required (LOW, MEDIUM, HIGH, CRITICAL)")
        IssueSeverity severity

        // assignedTo is NOT accepted at creation time.
        // The Project Manager assigns someone later via PATCH /api/issues/{issueId}
) {}
