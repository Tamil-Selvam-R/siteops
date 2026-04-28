package com.buildsmart.siteops.repository;

import com.buildsmart.siteops.entity.SiteOpsApproval;
import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.enums.SiteOpsApprovalStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SiteOpsApprovalRepository extends JpaRepository<SiteOpsApproval, String> {

    Optional<SiteOpsApproval> findTopByOrderByApprovalIdDesc();

    List<SiteOpsApproval> findByProjectIdOrderByCreatedAtDesc(String projectId);

    List<SiteOpsApproval> findByProjectIdAndStatusOrderByCreatedAtDesc(String projectId, SiteOpsApprovalStatus status);

    List<SiteOpsApproval> findByReferenceTypeAndReferenceIdOrderByCreatedAtDesc(
            ApprovalReferenceType referenceType, String referenceId);

    /** Latest active approval for a specific entity (e.g., the current pending approval of a site log). */
    Optional<SiteOpsApproval> findTopByReferenceTypeAndReferenceIdOrderByCreatedAtDesc(
            ApprovalReferenceType referenceType, String referenceId);
}

