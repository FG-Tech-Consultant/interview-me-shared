package com.interviewme.model;

/**
 * Addressable AI prompt slots that a tenant can override.
 *
 * The string form of the enum is what's stored in {@code ai_prompt_override.slot_id}
 * and what the public API exposes. Adding a new slot is additive and never breaks
 * existing rows; renaming a slot value requires a Liquibase data migration.
 *
 * Slots are grouped by subsystem:
 *   - Recruiter-side (existing): JOB_DESCRIPTION, SALARY_EXPLAINER, FIT_CHAT_PERSONA,
 *     AGENT_DISAMBIGUATION, LINKEDIN_POST_DRAFT, COLD_OUTREACH
 *   - Career-assistant / candidate-side (Wave 40): LINKEDIN_PROFILE_SCORER,
 *     CAREER_POSITIONING, CAREER_HEADLINE, CAREER_ABOUT, CAREER_EXPERIENCE_REWRITE,
 *     CAREER_KEYWORDS_ATS, CAREER_FEATURED_CASES, CAREER_BANNER_PROMPTS,
 *     CAREER_CV_BUILDER, CAREER_OUTREACH, CAREER_INTERVIEW_PREP,
 *     CAREER_CONTENT_STRATEGY, CAREER_GUARDIAN
 */
public enum AiPromptSlot {

    // ── Recruiter-side (original Wave 35–38) ──────────────────────────────────

    /** Job description + requirements + benefits + skills generator. */
    JOB_DESCRIPTION,

    /** "Why this salary range" explainer accompanying the salary suggester. */
    SALARY_EXPLAINER,

    /** System prompt that drives the public-facing JobFit chat persona. */
    FIT_CHAT_PERSONA,

    /** Prompt used when the AI must disambiguate or pick an agent name. */
    AGENT_DISAMBIGUATION,

    /** LinkedIn post draft generator (recruiter side). */
    LINKEDIN_POST_DRAFT,

    /** 1:1 cold-outreach message draft (recruiter → candidate). */
    COLD_OUTREACH,

    // ── Career-assistant / candidate-side (Wave 40 / Spec 040) ───────────────

    /**
     * LinkedIn profile scorer — Module 30 (Audit & Scorer).
     * Replaces the hardcoded prompt in LinkedInPromptService.buildScoringPrompt().
     * Scores every section 0-100 and returns a structured JSON envelope.
     */
    LINKEDIN_PROFILE_SCORER,

    /**
     * Positioning & audience analysis — Module 20.
     * Produces Conservative/Balanced/Bold positioning statements, seniority
     * calibration, and authority themes.
     */
    CAREER_POSITIONING,

    /**
     * Headline generator — Module 50.
     * Generates 10-15 headline variants across Conservative/Balanced/Bold/International
     * registers; scores and recommends one.
     */
    CAREER_HEADLINE,

    /**
     * About / Sobre section generator — Module 60.
     * Produces 150-230 word About copy in PT and/or EN, optionally in three
     * variants (Technical, Leadership, Business/Product).
     */
    CAREER_ABOUT,

    /**
     * Experience-to-impact bullet rewriter + seniority calibrator — Module 70 + 160.
     * Converts responsibility bullets into CAR/STAR impact bullets; classifies
     * metrics as personal / company-scale / projected / needs-confirmation.
     */
    CAREER_EXPERIENCE_REWRITE,

    /**
     * Keyword map, skills section, ATS hardening, and boolean recruiter searches — Module 80.
     */
    CAREER_KEYWORDS_ATS,

    /**
     * Featured section curation + case study generator — Module 90.
     */
    CAREER_FEATURED_CASES,

    /**
     * LinkedIn banner / cover image-prompt generator — Module 95.
     * Produces 3 complete, detailed image-generation prompts for a 1584×396 banner.
     */
    CAREER_BANNER_PROMPTS,

    /**
     * CV tailor, ATS hardener, shortener, and translator — Module 100.
     */
    CAREER_CV_BUILDER,

    /**
     * Candidate → recruiter / HM outreach messages and follow-ups — Module 110.
     */
    CAREER_OUTREACH,

    /**
     * Interview prep: question prediction, STAR bank, 90-second narrative, mock round — Module 120.
     */
    CAREER_INTERVIEW_PREP,

    /**
     * Content strategy: pillars, 30 post ideas, 4-week calendar, post transformer — Module 130.
     */
    CAREER_CONTENT_STRATEGY,

    /**
     * Voice & no-fabrication guardian — Module 140 + 160.
     * Cross-cutting gate that runs over all generated candidate text before
     * it reaches the user: checks fabrication, hype words, voice drift, and
     * metric defensibility.
     */
    CAREER_GUARDIAN
}
