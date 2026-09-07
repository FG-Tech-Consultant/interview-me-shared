package com.interviewme.dto.hiringmanager;

/**
 * Wave 33 / Spec 030 — Embedded HM preview on JobPosting responses.
 *
 * <p>Carries only fields the public job page needs to render the
 * "Hiring manager" card + read-more link. Slug feeds the
 * {@code /m/{companySlug}/{slug}} route.
 */
public record HiringManagerPreview(
    Long id,
    String slug,
    String name,
    String photoUrl,
    String role
) {}
