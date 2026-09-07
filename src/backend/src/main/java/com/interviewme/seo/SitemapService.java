package com.interviewme.seo;

import com.interviewme.model.Company;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Wave 30 — sitemap.xml generator.
 *
 * <p>Regenerated nightly @ 03:00 UTC and cached in memory for the
 * controller to serve. Includes all PUBLIC ACTIVE jobs at canonical
 * /jobs/{companySlug}/{jobSlug} URLs and all active companies at
 * /companies/{slug}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SitemapService {

    private static final String BASE_URL = "https://apps.fhgomes.com/interviewme-app";
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;

    private final AtomicReference<String> cached = new AtomicReference<>("");

    @PostConstruct
    public void init() {
        regenerate();
    }

    @Scheduled(cron = "0 0 3 * * *", zone = "UTC")
    public void scheduledRegen() {
        regenerate();
    }

    @Transactional(readOnly = true)
    public void regenerate() {
        try {
            cached.set(buildSitemap());
            log.info("sitemap_regen size={}", cached.get().length());
        } catch (Exception ex) {
            log.warn("sitemap_regen_failed: {}", ex.getMessage());
        }
    }

    public String getSitemap() {
        return cached.get();
    }

    private String buildSitemap() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");

        // Pre-load company slug map for joining without N+1.
        Map<Long, String> companySlugById = new HashMap<>();
        for (Company c : companyRepository.findAll()) {
            if (c.getSlug() != null && Boolean.TRUE.equals(c.getActive())) {
                companySlugById.put(c.getId(), c.getSlug());
                appendUrl(sb, BASE_URL + "/companies/" + c.getSlug(), c.getUpdatedAt());
            }
        }

        for (JobPosting job : jobPostingRepository
                .findByStatusAndDeletedAtIsNullOrderByUpdatedAtDesc(JobPostingStatus.ACTIVE)) {
            String companySlug = companySlugById.get(job.getCompanyId());
            if (companySlug == null) continue;
            String url = BASE_URL + "/jobs/" + companySlug + "/" + job.getSlug();
            appendUrl(sb, url, job.getUpdatedAt());
        }

        sb.append("</urlset>\n");
        return sb.toString();
    }

    private void appendUrl(StringBuilder sb, String loc, OffsetDateTime lastmod) {
        sb.append("  <url>\n");
        sb.append("    <loc>").append(escape(loc)).append("</loc>\n");
        if (lastmod != null) {
            sb.append("    <lastmod>").append(lastmod.format(ISO)).append("</lastmod>\n");
        }
        sb.append("  </url>\n");
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
