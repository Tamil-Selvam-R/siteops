package com.buildsmart.siteops.enums;

/**
 * Resource types accepted by the SiteOps module.
 *
 * Canonical names: LABOUR, EQUIPMENT
 * Accepted aliases (case-insensitive via parseResourceType):
 *   LABOUR    → also matches: Labour, Labor, LABOR, labour, labor
 *   EQUIPMENT → also matches: Equipment, equipment
 */
public enum ResourceType {
    LABOUR,
    EQUIPMENT
}

