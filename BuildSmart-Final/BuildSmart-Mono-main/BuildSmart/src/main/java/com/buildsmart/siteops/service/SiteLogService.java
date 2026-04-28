package com.buildsmart.siteops.service;

import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.dto.SiteLogRequest;
import com.buildsmart.siteops.dto.SiteLogPhotoUploadResponse;
import com.buildsmart.siteops.dto.SiteLogResponse;
import com.buildsmart.siteops.dto.SiteLogUpdateRequest;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

public interface SiteLogService {

    SiteLogPhotoUploadResponse uploadSiteLogPhoto(String logId, MultipartFile photo, String uploadedBy);

    SiteLogResponse createSiteLog(SiteLogRequest request, String submittedBy);

    SiteLogResponse getSiteLogById(String logId);

    List<SiteLogResponse> getSiteLogsByProject(String projectId);

    List<SiteLogResponse> getSiteLogsByProjectAndDateRange(String projectId, LocalDate from, LocalDate to);

    SiteLogResponse getSiteLogByProjectAndDate(String projectId, LocalDate date);

    SiteLogResponse getLatestSiteLog(String projectId);

    /**
     * SE revises a REJECTED site log and re-submits it for PM approval.
     * A new approval record (APRSE00X) is generated and PM is notified again.
     * revisionNumber is incremented; revisionNote explains the changes made.
     */
    SiteLogResponse reviseSiteLog(String logId, SiteLogUpdateRequest request,
                                   String revisionNote, String submittedBy);

    // Paginated methods
    PaginatedResponse<SiteLogResponse> getSiteLogsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection);

    PaginatedResponse<SiteLogResponse> getSiteLogsByProjectAndDateRangePaginated(
            String projectId, LocalDate from, LocalDate to, int pageNumber, int pageSize, String sortBy, String sortDirection);
}


