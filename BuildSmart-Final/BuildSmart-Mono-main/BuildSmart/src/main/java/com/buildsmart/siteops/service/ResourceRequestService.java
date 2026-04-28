package com.buildsmart.siteops.service;

import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.dto.ResourceRequestCreateRequest;
import com.buildsmart.siteops.dto.ResourceRequestResponse;

import java.util.List;

public interface ResourceRequestService {

    /** Site Engineer raises a new request. requestedBy is resolved from JWT. */
    ResourceRequestResponse createRequest(ResourceRequestCreateRequest request, String requestedBy);

    /** Get a single request by ID. */
    ResourceRequestResponse getRequestById(String requestId);

    /** All requests for a project (PM dashboard view). */
    List<ResourceRequestResponse> getRequestsByProject(String projectId);

    /** Pending requests for a project -- what the PM needs to action. */
    List<ResourceRequestResponse> getPendingRequestsByProject(String projectId);

    /** All requests raised by a specific Site Engineer. */
    List<ResourceRequestResponse> getRequestsByEngineer(String requestedBy);

    /** Requests linked to a specific site log. */
    List<ResourceRequestResponse> getRequestsByLog(String logId);

    /**
     * Site Engineer cancels a PENDING request before PM acts.
     * PM uses POST /api/siteops-approvals/{approvalId}/approve or /reject.
     */
    ResourceRequestResponse cancelRequest(String requestId, String cancelledBy);

    // ---- Paginated methods ----

    PaginatedResponse<ResourceRequestResponse> getRequestsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection);

    PaginatedResponse<ResourceRequestResponse> getPendingRequestsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection);

    PaginatedResponse<ResourceRequestResponse> getRequestsByEngineerPaginated(
            String requestedBy, int pageNumber, int pageSize, String sortBy, String sortDirection);

    PaginatedResponse<ResourceRequestResponse> getRequestsByLogPaginated(
            String logId, int pageNumber, int pageSize, String sortBy, String sortDirection);
}
